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

    @Test fun collapsedStockoutUsesConsecutiveChecksAcrossSyncPages() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.deleteDatabase("respool.db")
        val t = 20_000 * DAY_MS
        ReSpoolStore(app).use { store ->
            store.mirror(Selection(1, mapOf("1" to Subscription("pla", "1", "PLA", "Red", true, t))), emptySet())
            fun check(index: Int, quantity: Int = 0, error: String? = null): Observation {
                val slot = t + index * INTERVAL_MS
                return Observation(slot, slot + 100, mapOf("1" to quantity), error)
            }
            fun sync(vararg rows: Observation): Watch {
                val end = t + 10 * INTERVAL_MS
                store.applyPage(listOf("1"), SyncPage(end, 1, end, null, end, true, rows.toList()))
                return store.watches.value.single().also { assertEquals(1, it.samples.size) }
            }
            assertEquals(check(2).time, sync(check(2), check(3)).soldOutSince)
            assertEquals(check(1).time, sync(check(0, 5), check(1)).soldOutSince)
            assertEquals(check(5).time, sync(check(5)).soldOutSince)
            assertEquals(check(7).time, sync(check(6, error = "Timeout"), check(7)).soldOutSince)
            assertNull(sync(check(8, 2)).soldOutSince)
            assertEquals(check(9).time, sync(check(9), check(10)).soldOutSince)
            store.showHistory("1", true)
            assertEquals(check(9).time, store.watches.value.single().soldOutSince)
        }
    }

    @Test fun syncProgressAndAccountIsolation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.deleteDatabase("respool.db")
        val t = 20_000 * DAY_MS
        ReSpoolStore(app).use { store ->
            val selection = Selection(1, mapOf("1" to Subscription("pla", "1", "PLA", "Red", true, t)))
            store.mirror(selection, emptySet())
            val page = SyncPage(t + INTERVAL_MS, 1, t, t - DAY_MS, t, true,
                listOf(Observation(t - INTERVAL_MS, t - INTERVAL_MS, mapOf("1" to 5), null),
                    Observation(t, t, mapOf("1" to 0), null)))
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
        prefs.edit().putString("account", "user")
            .putString("binding", "phone").commit()
        val tracking = CloudTracking(app, TestApi())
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
        val group = TrackingGroup("test-group", "Einkauf", setOf("1", "2"), generation = "current")
        val watches = group.members.associateWith { Subscription("pla", it, "PLA", it, false, 0) }
        app.store.mirror(Selection(2, watches, groups = mapOf(group.id to group)), emptySet())
        val push = message + mapOf("id" to group.id, "slug" to "group", "event" to "current:test-group:$now")
        tracking.receive(push + ("event" to "old:test-group:$now"), now)
        assertEquals(0, manager.size())
        tracking.receive(push, now)
        assertEquals("Einkauf", manager.getNotification(group.id, 1).extras.getString(android.app.Notification.EXTRA_TITLE))
        StockNotifications(app).cancel(group.id)
        tracking.receive(push, now)
        assertEquals(0, manager.size())
        prefs.edit().clear().commit()
        app.store.clearAccount()
        assertTrue(app.store.readGroups().isEmpty())
    }

    @Test fun coldStartRejectsSupersededGroupAlerts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.deleteDatabase("respool.db")
        val group = TrackingGroup("test-group", "Set", setOf("1", "2"), generation = "current")
        val watches = group.members.associateWith { Subscription("pla", it, "PLA", it, false, 0) }
        val selection = Selection(1, watches, groups = mapOf(group.id to group))
        val t = 20_000 * DAY_MS
        ReSpoolStore(app).use { store ->
            store.mirror(selection, emptySet())
            store.applyPage(listOf("1"), SyncPage(t, 1, t, null, t, true,
                listOf(Observation(t, t, mapOf("1" to 0), null))))
        }
        ReSpoolStore(app).use { store ->
            assertTrue(store.watches.value.isEmpty())
            assertNull(store.notificationGroup(group.id, group.generation, t))
            assertEquals(group, store.notificationGroup(group.id, group.generation, t + INTERVAL_MS))
            store.mirror(selection, setOf("pla"))
            assertNull(store.notificationGroup(group.id, group.generation, t + INTERVAL_MS))
        }
    }

    @Test
    @Config(application = TestApplication::class)
    fun loginUsesOnlyAccountSelectionAndLogoutClearsCache() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestApplication>()
        val server = app.server
        val existing = server.variants.first().subscription()
        val cached = server.variants.last().subscription()
        app.store.mirror(Selection(1, mapOf(cached.id to cached)), emptySet())
        server.account = Selection(2, mapOf(existing.id to existing))
        app.cloud.sync()
        assertEquals(0, server.catalogRequests)
        try {
            app.cloud.update(listOf(Change(existing.slug, existing.id, true)))
            fail("Signed-out users cannot edit the account")
        } catch (e: CloudFailure) {
            assertEquals(401, e.status)
        }
        app.cloud.login(android.content.Intent())
        assertEquals(0, server.modifications)
        assertEquals(existing.id, app.store.watches.value.single().id)
        server.offline = true
        try {
            app.cloud.update(listOf(Change(existing.slug, existing.id, null)))
            fail("Offline changes must not be stored as server data")
        } catch (_: java.io.IOException) {}
        assertEquals(existing.id, app.store.watches.value.single().id)
        server.offline = false
        app.cloud.logout()
        assertTrue(server.unregistered)
        assertFalse(app.cloud.signedIn.value)
        assertTrue(app.store.watches.value.isEmpty())
        assertEquals(existing, server.account.watches[existing.id])
    }
}
