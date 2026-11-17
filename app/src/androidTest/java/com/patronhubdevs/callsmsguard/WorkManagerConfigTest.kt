package com.patronhubdevs.callsmsguard

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/** REAL WorkManager test (device/emulator only): exactly one periodic maintenance job is scheduled. */
@RunWith(AndroidJUnit4::class)
class WorkManagerConfigTest {
    @Test fun exactlyOnePeriodicMaintenanceJobIsScheduled() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val infos = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("maintenance").get()
        assertEquals(1, infos.size)
        assertNotEquals(WorkInfo.State.CANCELLED, infos[0].state)
        assertEquals(0, WorkManager.getInstance(ctx).getWorkInfosByTag("nonexistent").get().size)
    }
}
