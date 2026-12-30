package de.filamenttracker

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import de.filamenttracker.data.ShopClient
import de.filamenttracker.data.ShopVariant
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@Suppress("DEPRECATION")
class WifiNetworkPolicyTest {
    private lateinit var context: Application
    private lateinit var connectivity: ConnectivityManager
    private lateinit var settings: NetworkSettings
    private lateinit var policy: WifiNetworkPolicy
    private val base = OkHttpClient()

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("network-settings", Context.MODE_PRIVATE).edit().clear().commit()
        connectivity = context.getSystemService(ConnectivityManager::class.java)
        settings = NetworkSettings(context)
        policy = WifiNetworkPolicy(context, settings)
    }

    private fun connect(type: Int, vararg transports: Int, unmetered: Boolean = false): Network {
        val shadow = shadowOf(connectivity)
        shadow.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED, type, 0, true, true
        ))
        val network = checkNotNull(connectivity.activeNetwork)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        val caps = shadowOf(capabilities)
        transports.forEach { caps.addTransportType(it) }
        caps.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (unmetered) caps.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadow.setNetworkCapabilities(network, capabilities)
        return network
    }

    @Test fun `setting survives a new settings instance and disabling restores mobile access`() {
        connect(ConnectivityManager.TYPE_MOBILE, NetworkCapabilities.TRANSPORT_CELLULAR)
        assertFalse(settings.wifiOnly.value)
        assertSame(base, policy.clientForRequest(base))
        settings.setWifiOnly(true)
        assertTrue(NetworkSettings(context).wifiOnly.value)
        assertThrows(WifiRequiredException::class.java) { ShopClient(clientForRequest = policy::clientForRequest).load("pla-palette") }
        settings.setWifiOnly(false)
        assertFalse(NetworkSettings(context).wifiOnly.value)
        assertSame(base, policy.clientForRequest(base))
    }

    @Test fun `unmetered mobile and VPN cannot bypass wifi restriction`() {
        settings.setWifiOnly(true)
        connect(ConnectivityManager.TYPE_MOBILE, NetworkCapabilities.TRANSPORT_CELLULAR, unmetered = true)
        assertThrows(WifiRequiredException::class.java) { policy.clientForRequest(base) }
        connect(ConnectivityManager.TYPE_WIFI, NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN)
        assertThrows(WifiRequiredException::class.java) { policy.clientForRequest(base) }
        shadowOf(connectivity).setActiveNetworkInfo(null)
        assertThrows(WifiRequiredException::class.java) { policy.clientForRequest(base) }
    }

    @Test fun `metered wifi is allowed with isolated sockets DNS and connection pool`() {
        settings.setWifiOnly(true)
        val wifi = connect(ConnectivityManager.TYPE_WIFI, NetworkCapabilities.TRANSPORT_WIFI)
        val bound = policy.clientForRequest(base)
        assertSame(wifi.socketFactory, bound.socketFactory)
        assertNotSame(base.dns, bound.dns)
        assertNotSame(base.connectionPool, bound.connectionPool)
        connect(ConnectivityManager.TYPE_MOBILE, NetworkCapabilities.TRANSPORT_CELLULAR)
        assertSame(wifi.socketFactory, bound.socketFactory)
        assertThrows(WifiRequiredException::class.java) { policy.clientForRequest(base) }
    }

    @Test
    @Config(sdk = [26])
    fun `Android 8 also rejects mobile before any shop request`() {
        settings.setWifiOnly(true)
        connect(ConnectivityManager.TYPE_MOBILE, NetworkCapabilities.TRANSPORT_CELLULAR)
        assertThrows(WifiRequiredException::class.java) { ShopClient(clientForRequest = policy::clientForRequest).load("pla-palette") }
    }

    @Test
    @Config(application = TrackerApplication::class)
    fun `background worker waits without recording a failed or sold-out sample`() {
        val app = context as TrackerApplication
        app.networkSettings.setWifiOnly(true)
        connect(ConnectivityManager.TYPE_MOBILE, NetworkCapabilities.TRANSPORT_CELLULAR)
        val variant = ShopVariant("123", "pla-palette", "PLA Palette", "Cyan", true, 20)
        app.store.select(listOf(variant), setOf(variant.id))
        val worker = TestListenableWorkerBuilder<StockWorker>(app).build()
        assertEquals(ListenableWorker.Result.retry(), runBlocking { worker.doWork() })
        assertTrue(app.store.watches.value.single().samples.isEmpty())
    }
}
