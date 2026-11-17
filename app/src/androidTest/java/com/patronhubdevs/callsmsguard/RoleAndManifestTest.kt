package com.patronhubdevs.callsmsguard

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.platform.RoleController
import com.patronhubdevs.callsmsguard.telephony.GuardCallScreeningService
import com.patronhubdevs.callsmsguard.telephony.RespondViaMessageService
import com.patronhubdevs.callsmsguard.telephony.SmsDeliverReceiver
import com.patronhubdevs.callsmsguard.telephony.SmsSendStatusReceiver
import com.patronhubdevs.callsmsguard.telephony.WapPushReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** REAL device/emulator test of role queries and of what the installed manifest actually declares. */
@RunWith(AndroidJUnit4::class)
class RoleAndManifestTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val pm = ctx.packageManager
    private val roles = RoleController(ctx)

    @Test fun freshInstallHoldsNeitherRole() {
        for (cap in Capability.entries) assertTrue(roles.state(cap) != RoleState.HELD)
    }

    @Test fun requestIntentExistsWhenRoleIsRequestable() {
        for (cap in Capability.entries) {
            if (roles.state(cap) == RoleState.NOT_HELD) assertNotNull(roles.requestIntent(cap))
        }
    }

    @Test fun callScreeningServiceIsProtectedByTheSystemPermission() {
        val info = pm.getServiceInfo(ComponentName(ctx, GuardCallScreeningService::class.java), 0)
        assertEquals("android.permission.BIND_SCREENING_SERVICE", info.permission)
        val resolved = pm.queryIntentServices(Intent("android.telecom.CallScreeningService").setPackage(ctx.packageName), 0)
        assertEquals(1, resolved.size)
    }

    @Test fun smsRoleComponentsAreDeclaredWithSystemOnlyPermissions() {
        assumeTrue("full edition only", BuildConfig.SMS_ROLE)
        val deliver = pm.getReceiverInfo(ComponentName(ctx, SmsDeliverReceiver::class.java), 0)
        assertEquals("android.permission.BROADCAST_SMS", deliver.permission)
        val wap = pm.getReceiverInfo(ComponentName(ctx, WapPushReceiver::class.java), 0)
        assertEquals("android.permission.BROADCAST_WAP_PUSH", wap.permission)
        val respond = pm.getServiceInfo(ComponentName(ctx, RespondViaMessageService::class.java), 0)
        assertEquals("android.permission.SEND_RESPOND_VIA_MESSAGE", respond.permission)
        assertFalse(pm.getReceiverInfo(ComponentName(ctx, SmsSendStatusReceiver::class.java), 0).exported)

        assertEquals(1, pm.queryBroadcastReceivers(Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).setPackage(ctx.packageName), 0).size)
        assertTrue(pm.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:12345")).setPackage(ctx.packageName), 0).isNotEmpty())
    }

    private fun requested(): Set<String> =
        pm.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()

    @Test fun neverRequestsNetworkCallLogPhoneStateOrOverlayPermissions() {
        val perms = requested()
        for (forbidden in listOf(
            "android.permission.INTERNET", "android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG",
            "android.permission.READ_PHONE_STATE", "android.permission.READ_PHONE_NUMBERS", "android.permission.WRITE_SMS",
            "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
        )) assertFalse("$forbidden must not be requested", forbidden in perms)
        // WorkManager may merge ACCESS_NETWORK_STATE, WAKE_LOCK and RECEIVE_BOOT_COMPLETED; they grant no data access.
    }

    @Test fun liteEditionDeclaresNoSmsSurfaceAtAll() {
        assumeTrue("lite edition only", !BuildConfig.SMS_ROLE)
        val perms = requested()
        for (p in listOf("READ_SMS", "RECEIVE_SMS", "SEND_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH", "POST_NOTIFICATIONS")) {
            assertFalse("android.permission.$p must be absent in lite", "android.permission.$p" in perms)
        }
        try {
            pm.getReceiverInfo(ComponentName(ctx, SmsDeliverReceiver::class.java), 0)
            fail("SmsDeliverReceiver must not be declared in lite")
        } catch (expected: PackageManager.NameNotFoundException) { }
        assertEquals(RoleState.UNAVAILABLE, roles.state(Capability.SMS))
    }

    @Test fun noForegroundServiceAndNoUnneededBackgroundComponents() {
        try {
            pm.getServiceInfo(ComponentName(ctx, "androidx.work.impl.foreground.SystemForegroundService"), 0)
            fail("WorkManager's foreground service must be removed")
        } catch (expected: PackageManager.NameNotFoundException) { }
        val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS)
        val own = "com.patronhubdevs.callsmsguard"
        val services = info.services.orEmpty().map { it.name }.filter { it.startsWith(own) }.toSet()
        val receivers = info.receivers.orEmpty().count { it.name.startsWith(own) }
        if (BuildConfig.SMS_ROLE) {
            assertEquals(setOf("$own.telephony.GuardCallScreeningService", "$own.telephony.RespondViaMessageService"), services)
            assertEquals(5, receivers) // SmsDeliver, WapPush, SmsSendStatus, MmsDownload, MmsSend
        } else {
            assertEquals(setOf("$own.telephony.GuardCallScreeningService"), services)
            assertEquals(0, receivers)
        }
    }
}
