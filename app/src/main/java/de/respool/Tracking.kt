package de.respool

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.respool.data.TrackingGroup
import de.respool.data.Sample
import de.respool.data.ShopClient
import de.respool.data.ShopRequestCancelledException
import de.respool.data.ShopVariant
import de.respool.data.Swatch
import de.respool.data.SwatchLoader
import de.respool.data.ReSpoolStore
import de.respool.data.Watch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

class ReSpoolApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
    val store by lazy { ReSpoolStore(this) }
    val networkSettings by lazy { NetworkSettings(this) }
    val scheduleSettings by lazy { ScheduleSettings(this) }
    private val networkPolicy by lazy { WifiNetworkPolicy(this, networkSettings) }
    val cloud by lazy { CloudTracking(this, networkPolicy) }
    val shop by lazy { ShopClient(clientForRequest = networkPolicy::clientForRequest) }
    val swatches by lazy { SwatchLoader(shop) }
    val themeSettings by lazy { ThemeSettings(this) }
    val engine by lazy { TrackingEngine(store, shop, StockNotifications(this), swatches::load) }

    override fun onCreate() {
        super.onCreate()
        StockNotifications(this).createChannel()
    }

    // Settings and watches are written before this runs, so the last caller always applies the newest state.
    // Performs a small database read; call off the main thread.
    @Synchronized
    fun schedulePeriodic() {
        if (cloud.serverMode) return
        val active = try {
            store.hasEnabledWatches()
        } catch (e: SQLiteException) {
            Log.e("ReSpool", "Aktive Filamente konnten nicht gelesen werden; Prüfung bleibt geplant.", e)
            true
        }
        if (active) {
            TrackingScheduler.periodic(this, networkSettings.wifiOnly.value, scheduleSettings.intervalMinutes.value)
        } else {
            TrackingScheduler.cancelPeriodic(this)
        }
    }
}

class ScheduleSettings(context: Context) {
    private val preferences = context.getSharedPreferences("schedule-settings", Context.MODE_PRIVATE)
    private val mutableInterval = MutableStateFlow(
        preferences.getInt(KEY, DEFAULT_MINUTES).takeIf { it in OPTIONS } ?: DEFAULT_MINUTES
    )
    val intervalMinutes = mutableInterval.asStateFlow()

    @Synchronized
    fun setIntervalMinutes(minutes: Int) {
        require(minutes in OPTIONS) { "Nicht unterstütztes Prüfintervall: $minutes" }
        if (!preferences.edit().putInt(KEY, minutes).commit()) {
            throw IOException("Das Prüfintervall konnte nicht gespeichert werden.")
        }
        mutableInterval.value = minutes
    }

    companion object {
        private const val KEY = "interval-minutes"
        const val DEFAULT_MINUTES = 20
        val OPTIONS = listOf(20, 30, 60, 120)
    }
}

class StockNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_DEFAULT
        ))
    }

    fun enabled(): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED) &&
            manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun post(watch: Watch) = post(watch, null)

    fun post(watch: Watch, observedAt: Long?): Boolean =
        display(watch.id, watch.product, watch.label, watch.shopUrl, observedAt)

    fun postGroup(group: TrackingGroup, observedAt: Long? = null): Boolean =
        display(group.id, group.name, "Alle ${group.members.size} Filamente verfügbar", null, observedAt)

    private fun display(id: String, product: String, label: String, url: String?, observedAt: Long?): Boolean {
        if (!enabled()) {
            Log.w("ReSpool", "Benachrichtigungen sind deaktiviert; Meldung bleibt ausstehend.")
            return false
        }
        val intent = PendingIntent.getActivity(context, 0,
            if (url != null) Intent(Intent.ACTION_VIEW, Uri.parse(url))
            else Intent(context, MainActivity::class.java).setAction("de.respool.GROUPS"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = if (url == null) label
        else if (observedAt == null) context.getString(R.string.notification_body, label) else {
            val time = java.time.Instant.ofEpochMilli(observedAt).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            "$label · um $time als verfügbar erkannt"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (observedAt == null && url != null) context.getString(R.string.notification_title, product)
                else product)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle()
                .bigText(body))
            // CloudTracking rejects expired and duplicate events before posting.
            // Keep the timestamped observation visible until dismissed or superseded.
            .apply { observedAt?.let { setWhen(it) } }
            .setContentIntent(intent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(observedAt == null)
            .build()
        return try {
            manager.notify(id, 1, notification)
            true
        } catch (e: SecurityException) {
            Log.w("ReSpool", "Benachrichtigungsrecht wurde entzogen.", e)
            false
        }
    }

    fun cancel(id: String) = manager.cancel(id, 1)

    companion object {
        const val CHANNEL = "restock"
    }
}

class TrackingEngine(
    private val store: ReSpoolStore,
    private val shop: ShopClient,
    private val notifications: StockNotifications,
    private val loadSwatch: (String) -> Swatch? = { null },
) {
    private val mutex = Mutex()
    // Avoids re-downloading undecodable images on every check; retried after the next process start.
    private val failedSwatches = mutableSetOf<String>()
    private val mutableChecking = MutableStateFlow(false)
    val checking = mutableChecking.asStateFlow()

    /** Returns false when no watch is enabled, so callers can stop periodic wake-ups. */
    suspend fun check(): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            mutableChecking.value = true
            try {
                store.reload()
                val started = store.groups.value.filter { it.enabled }
                val members = started.flatMap { it.members }.toSet()
                val measured = mutableMapOf<String, Sample>()
                val groups = store.watches.value.filter { it.enabled || it.id in members }.groupBy { it.slug }
                val now = System.currentTimeMillis()
                for ((slug, watches) in groups) {
                    currentCoroutineContext().ensureActive()
                    var variants = emptyMap<String, ShopVariant>()
                    val samples = try {
                        variants = shop.load(slug).associateBy { it.id }
                        currentCoroutineContext().ensureActive()
                        watches.associate { watch ->
                            val variant = variants[watch.id]
                            watch.id to (variant?.let { Sample(now, it.available, it.quantity) }
                                ?: Sample(now, null, null, "Variante fehlt im Shop. Nicht als ausverkauft gewertet."))
                        }
                    } catch (e: WifiRequiredException) {
                        throw e
                    } catch (e: ShopRequestCancelledException) {
                        throw e
                    } catch (e: IOException) {
                        Log.w("ReSpool", "Prüfung für $slug fehlgeschlagen.", e)
                        watches.associate {
                            it.id to Sample(now, null, null, e.localizedMessage ?: "Netzwerkfehler beim Abrufen.")
                        }
                    }
                    // One transaction and one reload per product family instead of per variant.
                    measured.putAll(samples)
                    store.recordAll(samples)
                    samples.forEach { (id, sample) ->
                        when (sample.available) {
                            false -> notifications.cancel(id)
                            true -> store.deliverPending(id, notifications::post)
                            null -> Unit
                        }
                    }
                    fillMissingSwatches(watches, variants)
                }
                store.evaluateGroups(started, measured, { notifications.postGroup(it) }, notifications::cancel)
                groups.isNotEmpty()
            } finally {
                mutableChecking.value = false
            }
        }
    }

    /** One-time color lookup for watches added before swatches existed. */
    private suspend fun fillMissingSwatches(watches: List<Watch>, variants: Map<String, ShopVariant>) {
        val urls = watches.filter { it.swatch == null }
            .mapNotNull { watch -> variants[watch.id]?.colorUrl?.let { watch.id to it } }
            .filter { (_, url) -> url !in failedSwatches }
        if (urls.isEmpty()) return
        val loaded = mutableMapOf<String, Swatch?>()
        for ((_, url) in urls) {
            currentCoroutineContext().ensureActive()
            if (url !in loaded) loaded[url] = loadSwatch(url).also { if (it == null) failedSwatches += url }
        }
        store.setSwatches(urls.mapNotNull { (id, url) -> loaded[url]?.let { id to it } }.toMap())
    }
}

object TrackingScheduler {
    private fun constraints(wifiOnly: Boolean): Constraints {
        val builder = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED)
        if (wifiOnly && Build.VERSION.SDK_INT >= 28) {
            builder.setRequiredNetworkRequest(
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(),
                NetworkType.CONNECTED
            )
        }
        return builder.build()
    }

    fun periodic(
        context: Context,
        wifiOnly: Boolean = false,
        intervalMinutes: Int = ScheduleSettings.DEFAULT_MINUTES,
    ) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "stock-periodic", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<StockWorker>(intervalMinutes.toLong(), TimeUnit.MINUTES)
                .setInitialDelay(intervalMinutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(constraints(wifiOnly)).build()
        )
    }

    fun cancelPeriodic(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork("stock-periodic")
    }

    fun now(context: Context, wifiOnly: Boolean = false, replace: Boolean = false) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "stock-manual", if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<StockWorker>().setConstraints(constraints(wifiOnly)).build()
        )
    }
}

class StockWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        return try {
            val app = applicationContext as ReSpoolApplication
            if (app.cloud.serverMode) return Result.success()
            // Nothing to track: stop waking the device until a watch is enabled again.
            if (!app.engine.check()) app.schedulePeriodic()
            // Individual fetch errors are stored as gaps and retried at the next scheduled check.
            Result.success()
        } catch (e: WifiRequiredException) {
            Log.i("ReSpool", "Prüfung wartet auf WLAN.", e)
            Result.retry()
        } catch (e: ShopRequestCancelledException) {
            Log.i("ReSpool", "Prüfung wird mit neuer Netzwerkeinstellung wiederholt.", e)
            Result.retry()
        }
    }
}
