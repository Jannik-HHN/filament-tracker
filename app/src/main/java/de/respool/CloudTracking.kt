package de.respool

import android.content.Context
import android.content.Intent
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import de.respool.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID

class CloudTracking(private val app: ReSpoolApplication, policy: WifiNetworkPolicy) {
    private val prefs = app.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    val client = CloudConfig.read(app)?.let { CloudClient(app, it, policy) }
    val signedIn = MutableStateFlow(prefs.contains("account"))
    val serverMode get() = prefs.getBoolean("server", false)
    val families = MutableStateFlow<List<Family>>(emptyList())
    val lastSync = MutableStateFlow(prefs.getLong("sync", 0L))
    val pushReady = MutableStateFlow(false)
    val checking = MutableStateFlow(false)
    val inAppAlerts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val pendingPauses = MutableStateFlow(muted())
    private val notifications = StockNotifications(app)
    private val mutex = Mutex()
    private val api get() = checkNotNull(client)
    private val installation get() = prefs.getString("installation", null)!!
    private val binding get() = prefs.getString("binding", null)!!
    private var revision = -1L
    private fun setMuted(ids: Set<String>) {
        prefs.edit().putStringSet("muted", ids).apply()
        pendingPauses.value = ids
    }

    private fun muted() = prefs.getStringSet("muted", emptySet()).orEmpty().toSet()

    suspend fun login(data: Intent) = mutex.withLock {
        val sub = api.exchange(data, prefs.getString("account", null))
        app.store.reload()
        val catalog = api.catalog().families
        var remote = api.selection()
        if (!serverMode) {
            val missing = app.store.watches.value.filter { it.id !in remote.watches }
            for (batch in missing.chunked(40)) {
                val changes = batch.map { Change(it.slug, it.id, it.enabled, LegacyLabel(it.product, it.label)) }
                remote = api.modify(Changes(remote.revision, UUID.randomUUID().toString(), changes))
            }
            for (group in app.store.groups.value) {
                if (group.id !in remote.groups) {
                    remote = api.modify(Changes(remote.revision, UUID.randomUUID().toString(),
                        groupEdit = GroupEdit(group.id, group)))
                    if (group.id !in remote.groups) throw IOException("Bitte zuerst den Server aktualisieren.")
                }
            }
        }
        val device = prefs.getString("installation", null) ?: UUID.randomUUID().toString()
        val session = prefs.getString("binding", null) ?: UUID.randomUUID().toString()
        prefs.getString("fid", null)?.let {
            api.request("PUT", "/me/devices/$device", Registration(it, session, false))
        }
        check(prefs.edit().putString("account", sub).putString("binding", session)
            .putString("installation", device).putBoolean("server", true).commit())
        stopLocalChecks()
        signedIn.value = true
        families.value = catalog
        apply(remote)
        if (FirebaseApp.getApps(app).isNotEmpty()) {
            val messaging = FirebaseMessaging.getInstance()
            messaging.isAutoInitEnabled = true
            messaging.register()
        }
        refreshDevice()
    }

    private fun stopLocalChecks() {
        val work = WorkManager.getInstance(app)
        listOf("stock-periodic", "stock-manual").forEach { work.cancelUniqueWork(it).result.get() }
        app.store.watches.value.forEach { notifications.cancel(it.id) }
    }

    suspend fun logout() = mutex.withLock {
        // Keep the active session if deregistration fails. Never reuse that target for another account.
        api.request("DELETE", "/me/devices/$installation")
        if (FirebaseApp.getApps(app).isNotEmpty()) FirebaseMessaging.getInstance().isAutoInitEnabled = false
        app.store.watches.value.forEach { notifications.cancel(it.id) }
        app.store.readGroups().forEach { notifications.cancel(it.id) }
        app.store.clearAccount()
        api.clear()
        check(prefs.edit().clear().putBoolean("server", true).commit())
        revision = -1L
        families.value = emptyList()
        pendingPauses.value = emptySet()
        pushReady.value = false
        lastSync.value = 0L
        signedIn.value = false
    }

    fun registered(fid: String) {
        if (!serverMode || !signedIn.value) return
        prefs.edit().putString("fid", fid).apply()
        WorkManager.getInstance(app).enqueueUniqueWork("push-registration", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RegistrationWorker>().build())
    }

    suspend fun register() = mutex.withLock { if (signedIn.value) refreshDevice() }

    private suspend fun refreshDevice() {
        val fid = prefs.getString("fid", null) ?: return
        val enabled = notifications.enabled()
        api.request("PUT", "/me/devices/$installation", Registration(fid, binding, enabled))
        pushReady.value = enabled
    }

    private fun apply(selection: Selection) {
        val active = families.value.filter { it.enabled }.map { it.slug }.toSet()
        val disabled = selection.watches.values.map { it.slug }.toSet() - active
        app.store.watches.value.filter { selection.watches[it.id]?.enabled != true || it.slug in disabled }
            .forEach { notifications.cancel(it.id) }
        app.store.readGroups().filter { it != selection.groups[it.id] || !it.enabled }
            .forEach { notifications.cancel(it.id) }
        app.store.mirror(selection, disabled)
        revision = selection.revision
    }

    fun mute(id: String) {
        setMuted(muted() + id)
        notifications.cancel(id)
    }

    private suspend fun mutate(changes: List<Change>, edit: GroupEdit? = null): Selection {
        if (revision < 0) revision = api.selection().revision
        val selection = api.modify(Changes(revision, UUID.randomUUID().toString(), changes, edit))
        apply(selection)
        setMuted(muted() - changes.map { it.id }.toSet())
        return selection
    }

    suspend fun update(changes: List<Change>, edit: GroupEdit? = null) = mutex.withLock {
        if (changes.isNotEmpty() || edit != null) {
            val result = mutate(changes, edit)
            if (edit?.group != null && edit.id !in result.groups)
                throw IOException("Bitte zuerst den Server aktualisieren.")
        }
    }

    suspend fun load(slug: String): List<ShopVariant> = mutex.withLock { api.load(slug).variants }
    suspend fun suggest(slug: String) = mutex.withLock { api.request("POST", "/family-requests", Proposal(slug)) }

    suspend fun sync() = mutex.withLock {
        if (!signedIn.value) return@withLock
        checking.value = true
        try {
            families.value = api.catalog().families
            val remote = api.selection()
            apply(remote)
            val pending = muted()
            val pauses = remote.watches.values.filter { it.id in pending && it.enabled }
            if (pauses.isNotEmpty()) mutate(pauses.map { Change(it.slug, it.id, false) })
            setMuted(muted() - pending)
            // Bring all charts up to date before paging back through older history.
            val queue = ArrayDeque(app.store.watches.value.groupBy { it.slug }.map { (slug, watches) ->
                SyncRequest(slug, revision, watches.minOf { it.through ?: 0L }) to watches.map { it.id }
            })
            while (queue.isNotEmpty()) {
                val (request, ids) = queue.removeFirst()
                val page = api.page(request)
                app.store.applyPage(ids, page)
                page.before?.let { queue.addLast(request.copy(through = page.through, before = it) to ids) }
            }
            app.store.watches.value.filter { it.latest?.available == false || !it.adminEnabled }
                .forEach { notifications.cancel(it.id) }
            val byId = app.store.watches.value.associateBy { it.id }
            app.store.groups.value.filter { group ->
                group.members.any { byId[it]?.let { w -> !w.adminEnabled || w.latest?.available == false } != false }
            }.forEach { notifications.cancel(it.id) }
            lastSync.value = System.currentTimeMillis()
            prefs.edit().putLong("sync", lastSync.value).apply()
            refreshDevice()
            val colors = remote.watches.values.filter { sub ->
                sub.colorUrl != null && app.store.watches.value.any { it.id == sub.id && it.swatch == null }
            }.mapNotNull { sub -> sub.colorUrl?.let { app.swatches.load(it) }?.let { sub.id to it } }.toMap()
            if (colors.isNotEmpty()) app.store.setSwatches(colors)
        } finally {
            checking.value = false
        }
    }

    @Synchronized
    fun receive(data: Map<String, String>, now: Long = System.currentTimeMillis()) {
        val id = data["id"] ?: return
        val event = data["event"] ?: return
        val slug = data["slug"] ?: return
        val at = data["time"]?.toLongOrNull() ?: return
        val currentBinding = prefs.getString("binding", null) ?: return
        if (!signedIn.value || currentBinding != data["binding"] || now - at !in -30_000 until INTERVAL_MS ||
            id in muted()) return
        val sent = prefs.getStringSet("events", emptySet()).orEmpty()
        if (event in sent) return
        fun visible(message: String) = inAppAlerts.subscriptionCount.value > 0 && inAppAlerts.tryEmit(message)
        val delivered = if (slug == "group" && '-' in id) {
            val group = app.store.readGroups().singleOrNull { it.id == id && it.enabled } ?: return
            val slot = event.substringAfterLast(':').toLongOrNull() ?: return
            if (event != "${group.generation}:$id:$slot" || app.store.watches.value.any {
                    it.id in group.members && (!it.adminEnabled ||
                        (it.latest?.slot ?: 0) >= slot && it.latest?.available == false)
                }) return
            visible("${group.name} · Alle ${group.members.size} Filamente verfügbar.") || notifications.postGroup(group, at)
        } else {
            if (!id.matches(Regex("[0-9]+")) || !slug.matches(Regex("[a-z0-9]+(-[a-z0-9]+)*")) ||
                !app.store.mayNotify(id, slug, at)) return
            val watch = Watch(id, slug, data["product"] ?: return, data["label"] ?: return, true, emptyList())
            visible("${watch.product} · ${watch.label} ist wieder verfügbar.") || notifications.post(watch, at)
        }
        if (delivered) {
            val recent = sent.filter { (it.substringAfterLast(':').toLongOrNull() ?: 0) > now - DAY_MS }
            prefs.edit().putStringSet("events", recent.toSet() + event).apply()
        }
    }
}

// FID registration replaces the legacy onNewToken callback.
@android.annotation.SuppressLint("MissingFirebaseInstanceTokenRefresh")
class RestockService : FirebaseMessagingService() {
    override fun onRegistered(installationId: String) = (application as ReSpoolApplication).cloud.registered(installationId)
    override fun onMessageReceived(message: RemoteMessage) = (application as ReSpoolApplication).cloud.receive(message.data)
}

class RegistrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        (applicationContext as ReSpoolApplication).cloud.register()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        if (runAttemptCount < 5) Result.retry() else Result.failure()
    }
}
