package de.filamenttracker

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import de.filamenttracker.data.Sample
import de.filamenttracker.data.ShopClient
import de.filamenttracker.data.TrackerStore
import de.filamenttracker.data.Watch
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

class TrackerApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
    val store by lazy { TrackerStore(this) }
    val shop by lazy { ShopClient() }
    val engine by lazy { TrackingEngine(store, shop, StockNotifications(this)) }

    override fun onCreate() {
        super.onCreate()
        StockNotifications(this).createChannel()
        TrackingScheduler.periodic(this)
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

    fun post(watch: Watch): Boolean {
        if (!enabled()) {
            Log.w("FilamentTracker", "Benachrichtigungen sind deaktiviert; Meldung bleibt ausstehend.")
            return false
        }
        val intent = PendingIntent.getActivity(context, 0,
            Intent(Intent.ACTION_VIEW, Uri.parse(watch.shopUrl)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_filament)
            .setContentTitle(context.getString(R.string.notification_title, watch.product))
            .setContentText(context.getString(R.string.notification_body, watch.label))
            .setStyle(NotificationCompat.BigTextStyle()
                .bigText(context.getString(R.string.notification_body, watch.label)))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        return try {
            manager.notify(watch.id, 1, notification)
            true
        } catch (e: SecurityException) {
            Log.w("FilamentTracker", "Benachrichtigungsrecht wurde entzogen.", e)
            false
        }
    }

    fun cancel(id: String) = manager.cancel(id, 1)

    companion object {
        const val CHANNEL = "restock"
    }
}

class TrackingEngine(
    private val store: TrackerStore,
    private val shop: ShopClient,
    private val notifications: StockNotifications,
) {
    private val mutex = Mutex()
    private val mutableChecking = MutableStateFlow(false)
    val checking = mutableChecking.asStateFlow()

    suspend fun check() = mutex.withLock {
        withContext(Dispatchers.IO) {
            mutableChecking.value = true
            try {
                store.reload()
                val groups = store.watches.value.filter { it.enabled }.groupBy { it.slug }
                for ((slug, watches) in groups) {
                    currentCoroutineContext().ensureActive()
                    try {
                        val variants = shop.load(slug).associateBy { it.id }
                        currentCoroutineContext().ensureActive()
                        val now = System.currentTimeMillis()
                        watches.forEach { watch ->
                            val variant = variants[watch.id]
                            if (variant == null) {
                                store.record(watch.id, Sample(now, null, null,
                                    "Variante fehlt im Shop. Nicht als ausverkauft gewertet."))
                            } else {
                                store.record(watch.id, Sample(now, variant.available, variant.quantity))
                                if (!variant.available) notifications.cancel(watch.id)
                                store.deliverPending(watch.id, notifications::post)
                            }
                        }
                    } catch (e: IOException) {
                        Log.w("FilamentTracker", "Pruefung fuer $slug fehlgeschlagen.", e)
                        watches.forEach {
                            store.record(it.id, Sample(System.currentTimeMillis(), null, null,
                                e.localizedMessage ?: "Netzwerkfehler beim Abrufen."))
                        }
                    }
                }
            } finally {
                mutableChecking.value = false
            }
        }
    }
}

object TrackingScheduler {
    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun periodic(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "stock-periodic", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<StockWorker>(20, TimeUnit.MINUTES)
                .setInitialDelay(20, TimeUnit.MINUTES)
                .setConstraints(constraints).build()
        )
    }

    fun now(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "stock-manual", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<StockWorker>().setConstraints(constraints).build()
        )
    }
}

class StockWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        (applicationContext as TrackerApplication).engine.check()
        // Individual fetch errors are stored as gaps and retried at the next scheduled check.
        return Result.success()
    }
}
