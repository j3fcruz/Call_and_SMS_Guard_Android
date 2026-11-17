package com.patronhubdevs.callsmsguard.platform

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import com.patronhubdevs.callsmsguard.BuildConfig
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.RoleGateway
import com.patronhubdevs.callsmsguard.core.role.RoleState

/**
 * Reads and requests the two Android roles this app can hold. Role state is always read live from
 * the platform; nothing is cached, so revocation is noticed the next time anything asks.
 */
class RoleController(private val context: Context) : RoleGateway {

    override fun state(capability: Capability): RoleState = try {
        when (capability) {
            Capability.CALL_SCREENING -> callScreeningState()
            Capability.SMS -> smsState()
        }
    } catch (e: Exception) {
        RoleState.UNAVAILABLE
    }

    private fun callScreeningState(): RoleState {
        // The call-screening role (and therefore third-party call screening) exists from Android 10.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return RoleState.UNAVAILABLE
        return roleState(RoleManager.ROLE_CALL_SCREENING)
    }

    private fun smsState(): RoleState {
        // The lite edition has no SMS components or permissions, so it can never hold the role.
        if (!BuildConfig.SMS_ROLE) return RoleState.UNAVAILABLE
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return RoleState.UNAVAILABLE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            roleState(RoleManager.ROLE_SMS)
        } else {
            if (Telephony.Sms.getDefaultSmsPackage(context) == context.packageName) RoleState.HELD else RoleState.NOT_HELD
        }
    }

    private fun roleState(role: String): RoleState {
        val manager = context.getSystemService(RoleManager::class.java) ?: return RoleState.UNAVAILABLE
        return when {
            !manager.isRoleAvailable(role) -> RoleState.UNAVAILABLE
            manager.isRoleHeld(role) -> RoleState.HELD
            else -> RoleState.NOT_HELD
        }
    }

    /** Package of the current default SMS app (full edition only), or null. */
    fun defaultSmsPackage(): String? {
        if (!BuildConfig.SMS_ROLE) return null
        return try { Telephony.Sms.getDefaultSmsPackage(context) } catch (e: Exception) { null }
    }

    /** Readable name of the current default SMS app; falls back to the package name. */
    @Suppress("DEPRECATION")
    fun defaultSmsLabel(): String? {
        val pkg = defaultSmsPackage() ?: return null
        return try {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    /** The system dialog intent to request the role, or null if it cannot be requested here. */
    fun requestIntent(capability: Capability): Intent? = try {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                val manager = context.getSystemService(RoleManager::class.java)
                val role = if (capability == Capability.SMS) RoleManager.ROLE_SMS else RoleManager.ROLE_CALL_SCREENING
                if (manager != null && manager.isRoleAvailable(role)) manager.createRequestRoleIntent(role) else null
            }
            capability == Capability.SMS ->
                Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
            else -> null
        }
    } catch (e: Exception) {
        null
    }
}
