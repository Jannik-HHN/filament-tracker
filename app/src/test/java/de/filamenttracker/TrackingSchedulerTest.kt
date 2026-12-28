package de.filamenttracker

import android.app.Application
import android.content.Context
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.NetworkType
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import de.filamenttracker.data.ShopVariant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class TrackingSchedulerTest {
    @Test fun `reopening app keeps a single twenty minute periodic job`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        try {
            TrackingScheduler.periodic(context)
            TrackingScheduler.periodic(context)
            val jobs = WorkManager.getInstance(context).getWorkInfosForUniqueWork("stock-periodic").get()
            assertEquals(1, jobs.size)
            assertEquals(TimeUnit.MINUTES.toMillis(20), jobs.single().periodicityInfo?.repeatIntervalMillis)
            assertEquals(TimeUnit.MINUTES.toMillis(20), jobs.single().initialDelayMillis)
        } finally {
            WorkManagerTestInitHelper.closeWorkDatabase()
        }

    }

    @Test fun `changing the interval updates the existing periodic job`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        try {
            val manager = WorkManager.getInstance(context)
            TrackingScheduler.periodic(context)
            val initial = manager.getWorkInfosForUniqueWork("stock-periodic").get().single()
            TrackingScheduler.periodic(context, wifiOnly = true, intervalMinutes = 60)
            val updated = manager.getWorkInfosForUniqueWork("stock-periodic").get().single()
            assertEquals(initial.id, updated.id)
            assertEquals(TimeUnit.MINUTES.toMillis(60), updated.periodicityInfo?.repeatIntervalMillis)
            assertTrue(updated.constraints.requiredNetworkRequest!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        } finally {
            WorkManagerTestInitHelper.closeWorkDatabase()
        }
    }

    @Test fun `interval setting persists and unknown stored values fall back to twenty minutes`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val preferences = context.getSharedPreferences("schedule-settings", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        assertEquals(20, ScheduleSettings(context).intervalMinutes.value)
        ScheduleSettings(context).setIntervalMinutes(120)
        assertEquals(120, ScheduleSettings(context).intervalMinutes.value)
        assertThrows(IllegalArgumentException::class.java) { ScheduleSettings(context).setIntervalMinutes(5) }
        preferences.edit().putInt("interval-minutes", 7).commit()
        assertEquals(20, ScheduleSettings(context).intervalMinutes.value)
    }

    @Test
    @Config(application = TrackerApplication::class)
    fun `periodic work stops without enabled watches and resumes when one is enabled`() {
        val app = ApplicationProvider.getApplicationContext<TrackerApplication>()
        WorkManagerTestInitHelper.initializeTestWorkManager(app,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        try {
            val manager = WorkManager.getInstance(app)
            fun periodic() = manager.getWorkInfosForUniqueWork("stock-periodic").get().filter { !it.state.isFinished }
            TrackingScheduler.periodic(app)
            val worker = TestListenableWorkerBuilder<StockWorker>(app).build()
            assertEquals(ListenableWorker.Result.success(), runBlocking { worker.doWork() })
            assertTrue(periodic().isEmpty())

            val variant = ShopVariant("123", "test-pla", "Test PLA", "Cyan", true, 20)
            app.store.select(listOf(variant), setOf(variant.id))
            app.schedulePeriodic()
            assertEquals(1, periodic().size)

            app.store.setEnabled(variant.id, false)
            app.schedulePeriodic()
            assertTrue(periodic().isEmpty())
        } finally {
            WorkManagerTestInitHelper.closeWorkDatabase()
        }
    }

    @Test fun `changing network mode updates periodic work and replaces queued manual work`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        try {
            val manager = WorkManager.getInstance(context)
            TrackingScheduler.periodic(context)
            val initial = manager.getWorkInfosForUniqueWork("stock-periodic").get().single()
            TrackingScheduler.now(context)
            TrackingScheduler.periodic(context, wifiOnly = true)
            TrackingScheduler.now(context, wifiOnly = true, replace = true)
            val periodic = manager.getWorkInfosForUniqueWork("stock-periodic").get().single()
            val manual = manager.getWorkInfosForUniqueWork("stock-manual").get().filter { !it.state.isFinished }.single()
            assertEquals(initial.id, periodic.id)
            assertEquals(TimeUnit.MINUTES.toMillis(20), periodic.periodicityInfo?.repeatIntervalMillis)
            for (job in listOf(periodic, manual)) {
                assertTrue(job.constraints.requiredNetworkRequest!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            }
            TrackingScheduler.periodic(context, wifiOnly = false)
            TrackingScheduler.now(context, wifiOnly = false, replace = true)
            val restored = listOf(
                manager.getWorkInfosForUniqueWork("stock-periodic").get().single(),
                manager.getWorkInfosForUniqueWork("stock-manual").get().filter { !it.state.isFinished }.single()
            )
            restored.forEach {
                assertNull(it.constraints.requiredNetworkRequest)
                assertEquals(NetworkType.CONNECTED, it.constraints.requiredNetworkType)
            }
        } finally {
            WorkManagerTestInitHelper.closeWorkDatabase()
        }
    }
}
