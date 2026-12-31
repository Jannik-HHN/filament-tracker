package de.respool.server

import com.google.auth.oauth2.GoogleCredentials
import com.google.gson.JsonParser
import de.respool.data.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.services.ssm.SsmClient
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Outbox(
    val slug: String, val slot: Long, val at: Long, val ids: List<String>,
    val sent: Set<String> = emptySet(), val attempt: Int = 0, val next: Long = 0,
    val account: String? = null, val generations: Map<String, String>? = null,
)
data class Alert(val target: Registration, val watch: Subscription, val event: String, val at: Long)
sealed interface Delivery {
    data object Ok : Delivery
    data object Invalid : Delivery
    data object Failed : Delivery
    data class Retry(val wait: Long) : Delivery
}
data class DispatchResult(var delivered: Int = 0, var discarded: Int = 0, var errors: Int = 0, var pending: Int = 0)

class Dispatcher(
    private val db: Database,
    private val send: (Alert) -> Delivery,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun run(remaining: () -> Int): DispatchResult {
        val result = DispatchResult()
        for (row in db.list("OUT")) {
            if (remaining() < 12_000) break
            try {
                deliver(row, result, remaining)
            } catch (_: Conflict) {
                // A concurrent sender owns the lease or a device binding just changed.
            }
        }
        return result
    }

    private fun deliver(initial: Row, result: DispatchResult, remaining: () -> Int) {
        var job = initial.read<Outbox>()
        val expiry = job.at + INTERVAL_MS
        if (now() >= expiry) {
            db.commit(remove(initial))
            result.discarded++
            return
        }
        if (job.next > now()) return
        var row = initial
        fun save(updated: Outbox) {
            val w = put(row.key, row, updated, expiry)
            db.commit(w)
            row = Row(w.key, w.expected + 1, w.data!!)
            job = updated
        }
        save(job.copy(next = now() + 55_000))
        var retry = false
        var retryAfter = 0L
        val recipients = job.account?.let { listOfNotNull(db.get(userKey(it))) } ?: db.list("USERS")
        for (user in recipients) {
            val sub = user.key.sk
            val snapshot = user.read<Selection>()
            val ids = if (job.account == null) job.ids.filter { snapshot.watches[it]?.enabled == true } else job.ids
            if (ids.isEmpty()) continue
            for (deviceRow in db.list("DEV#$sub")) {
                for (id in ids) {
                    if (remaining() < 12_000) return
                    val key = "$sub/${deviceRow.key.sk}/$id"
                    if (key in job.sent) continue
                    val device = db.get(deviceRow.key)?.read<Device>() ?: continue
                    if (!device.registration.enabled || device.since > job.at) continue
                    val selection = db.get(user.key)?.read<Selection>() ?: continue
                    val watch = if (job.account != null) {
                        val group = selection.groups[id] ?: continue
                        if (!group.enabled || group.generation != job.generations?.get(id)) continue
                        val active = db.configs().filter { it.enabled }.map { it.slug }.toSet()
                        val heads = mutableMapOf<String, Head>()
                        if (group.availability { member ->
                            val slug = selection.watches.getValue(member).slug
                            val head = heads.getOrPut(slug) { db.get(headKey(slug))?.read<Head>() ?: Head() }
                            slug in active && head.slot == job.slot && member in head.present &&
                                head.confirmed[member]?.let { it != 0 } == true
                        } != true) continue
                        // Android resolves the private group name locally from the matching generation.
                        Subscription(slug = "group", id = id, product = "", label = "", enabled = true, since = job.at)
                    } else {
                        val subWatch = selection.watches[id] ?: continue
                        if (!subWatch.enabled || subWatch.since > job.at || subWatch.slug != job.slug) continue
                        if (db.configs().none { it.slug == job.slug && it.enabled }) continue
                        val head = db.get(headKey(job.slug))?.read<Head>() ?: continue
                        if (head.changes[id] != job.slot) continue
                        if (id !in head.present) {
                            retry = true
                            continue
                        }
                        subWatch
                    }
                    if (now() >= expiry) continue
                    val prefix = job.generations?.get(id) ?: job.slug
                    val message = Alert(device.registration, watch, "$prefix:$id:${job.slot}", job.at)
                    val status = try { send(message) } catch (_: IOException) { Delivery.Retry(0) }
                    when (status) {
                        Delivery.Ok -> result.delivered++
                        Delivery.Failed -> result.errors++
                        Delivery.Invalid -> {
                            val current = db.get(deviceRow.key)
                            if (current != null && current.read<Device>() == device) {
                                val binding = db.get(ownerKey(device.registration.fid))
                                if (binding?.read<Owner>() == Owner(sub, deviceRow.key.sk))
                                    db.commit(remove(current), remove(binding))
                            }
                            result.discarded++
                        }
                        is Delivery.Retry -> {
                            retry = true
                            retryAfter = maxOf(retryAfter, now() + status.wait)
                            continue
                        }
                    }
                    save(job.copy(sent = job.sent + key))
                }
            }
        }
        val minutes = listOf(1, 2, 5).getOrNull(job.attempt)
        val next = maxOf(retryAfter, now() + (minutes ?: 0) * 60_000L)
        if (retry && minutes != null && next < expiry) {
            save(job.copy(attempt = job.attempt + 1, next = next))
            result.pending++
        } else {
            if (retry) result.discarded++
            db.commit(remove(row))
        }
    }
}

class Fcm {
    private val http = OkHttpClient.Builder().callTimeout(6, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build()
    private val credentials by lazy {
        val config = System.getenv("GOOGLE_APPLICATION_CREDENTIALS")
        val creds = if (!config.isNullOrBlank()) GoogleCredentials.getApplicationDefault() else {
            val key = SsmClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build().use { ssm ->
                ssm.getParameter { it.name(env("FCM_PARAMETER")).withDecryption(true) }.parameter().value()
            }
            com.google.auth.oauth2.ServiceAccountCredentials.fromStream(key.byteInputStream())
        }
        creds.createScoped(listOf("https://www.googleapis.com/auth/firebase.messaging"))
    }

    fun send(alert: Alert): Delivery {
        credentials.refreshIfExpired()
        val seconds = (alert.at + INTERVAL_MS - System.currentTimeMillis()) / 1000
        if (seconds <= 0) return Delivery.Failed
        val message = mapOf(
            "fid" to alert.target.fid,
            "android" to mapOf("priority" to "HIGH", "ttl" to "${seconds}s"),
            "data" to mapOf("binding" to alert.target.binding, "event" to alert.event,
                "time" to alert.at.toString(), "id" to alert.watch.id, "slug" to alert.watch.slug,
                "product" to alert.watch.product.take(120), "label" to alert.watch.label.take(180))
        )
        val url = "https://fcm.googleapis.com/v1/projects/${env("FIREBASE_PROJECT")}/messages:send"
        val body = json.toJson(mapOf("message" to message)).toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${credentials.accessToken.tokenValue}")
            .post(body).build()
        return http.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> Delivery.Ok
                response.code == 429 || response.code >= 500 ->
                    Delivery.Retry(retryDelay(response.header("Retry-After"), System.currentTimeMillis()))
                response.code == 404 && runCatching {
                    JsonParser.parseString(response.body!!.string()).asJsonObject.getAsJsonObject("error")
                        .getAsJsonArray("details").any { it.asJsonObject.get("errorCode")?.asString == "UNREGISTERED" }
                }.getOrDefault(false) -> Delivery.Invalid
                else -> Delivery.Failed
            }
        }
    }
}
