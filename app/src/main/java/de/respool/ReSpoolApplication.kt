package de.respool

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Configuration
import de.respool.data.ReSpoolStore
import de.respool.data.SwatchLoader
import de.respool.data.TrackingGroup
import de.respool.data.Watch

open class ReSpoolApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
    val store by lazy { ReSpoolStore(this) }
    val networkSettings by lazy { NetworkSettings(this) }
    private val networkPolicy by lazy { WifiNetworkPolicy(this, networkSettings) }
    val cloud by lazy { CloudTracking(this, createClient()) }
    val swatches by lazy { SwatchLoader(networkPolicy) }
    val themeSettings by lazy { ThemeSettings(this) }

    protected open fun createClient(): CloudApi = CloudClient(this, CloudConfig.read(this), networkPolicy)

    override fun onCreate() {
        super.onCreate()
        StockNotifications(this).createChannel()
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

    fun post(watch: Watch, observedAt: Long): Boolean =
        display(watch.id, watch.product, watch.label, watch.shopUrl, observedAt)

    fun postGroup(group: TrackingGroup, observedAt: Long): Boolean =
        display(group.id, group.name, "Alle ${group.members.size} Filamente verfügbar", null, observedAt)

    private fun display(id: String, product: String, label: String, url: String?, observedAt: Long): Boolean {
        if (!enabled()) return false
        val intent = PendingIntent.getActivity(context, 0,
            if (url != null) Intent(Intent.ACTION_VIEW, Uri.parse(url))
            else Intent(context, MainActivity::class.java).setAction("de.respool.GROUPS"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = if (url == null) label else {
            val time = java.time.Instant.ofEpochMilli(observedAt).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            "$label · um $time als verfügbar erkannt"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(product)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setWhen(observedAt)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(id, 1, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancel(id: String) = manager.cancel(id, 1)

    companion object {
        const val CHANNEL = "restock"
    }
}
