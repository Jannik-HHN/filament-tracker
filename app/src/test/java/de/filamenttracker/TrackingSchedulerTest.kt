package de.filamenttracker

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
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
}
