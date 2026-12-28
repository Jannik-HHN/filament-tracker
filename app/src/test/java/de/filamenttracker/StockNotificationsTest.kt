package de.filamenttracker

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import de.filamenttracker.data.Sample
import de.filamenttracker.data.Watch
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class StockNotificationsTest {
    private lateinit var app: Application
    private lateinit var notifications: StockNotifications
    private val watch = Watch("123", "test-pla", "Test PLA", "Cyan / Spule", true,
        listOf(Sample(System.currentTimeMillis(), true, 20)))

    @Before fun setup() {
        app = ApplicationProvider.getApplicationContext()
        notifications = StockNotifications(app)
        notifications.createChannel()
    }

    @Test fun `Android 13 permission is required and notification opens exact variant`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(notifications.enabled())
        assertFalse(notifications.post(watch))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(notifications.post(watch))
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        val notification = manager.getNotification(watch.id, 1)
        assertNotNull(notification)
        assertEquals(watch.shopUrl, shadowOf(notification.contentIntent).savedIntent.data.toString())
        notifications.cancel(watch.id)
        assertEquals(0, manager.size())
    }
}
