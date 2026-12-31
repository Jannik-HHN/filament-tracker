package de.respool

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import aws.smithy.kotlin.runtime.auth.awscredentials.Credentials
import de.respool.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class CloudTest {
    @Test fun signedBodyAndAccessHeader() = runBlocking {
        val request = sign("https://example.lambda-url.eu-central-1.on.aws/v1/me/sync",
            "POST", "{}".toByteArray(), "test", "eu-central-1", Credentials("dummy", "secret", "session"))
        assertTrue(request.header("Authorization")!!.contains(ACCESS_HEADER))
        assertEquals("session", request.header("X-Amz-Security-Token"))
        assertEquals(64, request.header("X-Amz-Content-Sha256")!!.length)
    }

    @Test fun syncProgressAndAccountIsolation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.deleteDatabase("respool.db")
        val t = 20_000 * DAY_MS
        ReSpoolStore(app).use { store ->
            store.select(listOf(ShopVariant("1", "pla", "PLA", "Red", true, 1)), setOf("1"))
            store.record("1", Sample(t - 1, true, 5))
            val selection = Selection(1, mapOf("1" to Subscription("pla", "1", "PLA", "Red", true, t)))
            store.mirror(selection, emptySet())
            val page = SyncPage(t + INTERVAL_MS, 1, t, t - DAY_MS, t, true,
                listOf(Observation(t, t, mapOf("1" to 0), null)))
            store.applyPage(listOf("1"), page)
            assertEquals(0L, store.watches.value.single().through)
            store.applyPage(listOf("1"), page.copy(before = null))
            assertEquals(0, store.watches.value.single().samples.single().quantity)
            store.showHistory("1", true)
            val watch = store.watches.value.single()
            assertEquals(t, watch.through)
            assertEquals(listOf(5, 0), watch.samples.map { it.quantity })
            assertFalse(store.mayNotify("1", "pla", t - 10))
            store.mirror(selection, setOf("pla"))
            assertFalse(store.mayNotify("1", "pla", t + 10))
            store.clearAccount()
            assertTrue(store.watches.value.isEmpty())
        }
    }

    @Test
    @Config(application = ReSpoolApplication::class)
    fun onlyFreshMatchingRestocksAreDisplayedOnce() {
        val app = ApplicationProvider.getApplicationContext<ReSpoolApplication>()
        val prefs = app.getSharedPreferences("cloud", 0)
        prefs.edit().putString("account", "user").putBoolean("server", true)
            .putString("binding", "phone").commit()
        val tracking = CloudTracking(app, WifiNetworkPolicy(app, NetworkSettings(app)))
        app.store.mirror(Selection(1, mapOf("1" to Subscription("pla", "1", "PLA", "Red", true, 0))), emptySet())
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        val now = System.currentTimeMillis() - 60_000
        val message = mapOf("event" to "pla:1:$now", "binding" to "phone", "id" to "1", "slug" to "pla",
            "label" to "Red", "product" to "PLA", "time" to now.toString())
        tracking.receive(message + ("binding" to "another"), now)
        tracking.receive(message, now + INTERVAL_MS)
        assertEquals(0, manager.size())
        tracking.receive(message, now + 60_000)
        assertEquals(1, manager.size())
        val notification = manager.getNotification("1", 1)
        assertEquals(0L, notification.timeoutAfter)
        assertEquals(now, notification.`when`)
        assertEquals("PLA", notification.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals(0, notification.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE)
        StockNotifications(app).cancel("1")
        tracking.receive(message, now + 60_001)
        assertEquals(0, manager.size())
        tracking.mute("1")
        tracking.receive(message + ("event" to "new"), now)
        assertEquals(0, manager.size())
        prefs.edit().clear().commit()
        app.store.clearAccount()
    }

    @Test fun versionTwoUpgradeKeepsPausesColorsAndHistory() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.deleteDatabase("respool.db")
        app.openOrCreateDatabase("respool.db", 0, null).use { db ->
            db.execSQL("""CREATE TABLE watches(id TEXT PRIMARY KEY, slug TEXT, product TEXT, label TEXT,
                enabled INTEGER, previous INTEGER, pending INTEGER, swatch TEXT)""")
            db.execSQL("""CREATE TABLE samples(id INTEGER PRIMARY KEY AUTOINCREMENT, watch_id TEXT,
                time INTEGER, available INTEGER, quantity INTEGER, error TEXT)""")
            db.execSQL("INSERT INTO watches VALUES ('1','pla','PLA','Red',0,1,0,'ff0000')")
            db.execSQL("INSERT INTO samples VALUES(1,'1',100,1,3,NULL)")
            db.version = 2
        }
        ReSpoolStore(app).use { store ->
            store.reload()
            val watch = store.watches.value.single()
            assertFalse(watch.enabled)
            assertEquals(3, watch.latest!!.quantity)
            assertEquals(0xff0000, watch.swatch!!.colors.single())
            assertNull(watch.through)
        }
    }
}
