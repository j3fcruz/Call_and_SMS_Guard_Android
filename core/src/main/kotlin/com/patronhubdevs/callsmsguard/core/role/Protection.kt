package com.patronhubdevs.callsmsguard.core.role

enum class Capability { CALL_SCREENING, SMS }

enum class RoleState { UNAVAILABLE, NOT_HELD, HELD }

enum class ProtectionStatus {
    ACTIVE,
    DISABLED_BY_USER,
    ROLE_REQUIRED,
    UNSUPPORTED,
}

data class CapabilityStatus(
    val capability: Capability,
    val status: ProtectionStatus,
    val headline: String,
    val detail: String,
) {
    val isActive: Boolean get() = status == ProtectionStatus.ACTIVE
}

/** Abstracts Android's RoleManager so status logic is testable on the JVM. */
interface RoleGateway {
    fun state(capability: Capability): RoleState
}

enum class RoleTransition { NONE, GRANTED, REVOKED }

/**
 * Turns role state + the user's switch into an honest status. Protection is only reported ACTIVE
 * when the Android role is actually held; without the role the capability is reported as
 * inactive, never as "protecting in the background".
 */
object ProtectionStatusEvaluator {

    fun evaluate(capability: Capability, userEnabled: Boolean, role: RoleState): CapabilityStatus {
        val name = if (capability == Capability.CALL_SCREENING) "Call protection" else "SMS protection"
        return when {
            role == RoleState.UNAVAILABLE -> CapabilityStatus(
                capability, ProtectionStatus.UNSUPPORTED, "$name unavailable",
                if (capability == Capability.CALL_SCREENING) {
                    "Android only lets apps screen calls through the call-screening role, which this device does not offer (Android 10 or newer is required)."
                } else {
                    "This device does not offer the SMS role, so this app cannot act as the default SMS app. Manual scanning is still available."
                },
            )
            role == RoleState.NOT_HELD -> CapabilityStatus(
                capability, ProtectionStatus.ROLE_REQUIRED, "$name is not active",
                if (capability == Capability.CALL_SCREENING) {
                    "Set this app as your call-screening app to block calls. Until then no calls are screened."
                } else {
                    "Set this app as your default SMS app to filter incoming messages. Until then no messages are intercepted; you can still scan text manually."
                },
            )
            !userEnabled -> CapabilityStatus(
                capability, ProtectionStatus.DISABLED_BY_USER, "$name is turned off",
                "The Android role is granted, but you turned this protection off in settings.",
            )
            else -> CapabilityStatus(
                capability, ProtectionStatus.ACTIVE, "$name is active",
                if (capability == Capability.CALL_SCREENING) "Incoming calls are checked against your rules on this device." else "Incoming messages are checked on this device before they reach your inbox.",
            )
        }
    }

    /** Compares the previously recorded role state with the current one. */
    fun transition(previous: RoleState?, current: RoleState): RoleTransition = when {
        previous == null -> RoleTransition.NONE
        previous == RoleState.HELD && current != RoleState.HELD -> RoleTransition.REVOKED
        previous != RoleState.HELD && current == RoleState.HELD -> RoleTransition.GRANTED
        else -> RoleTransition.NONE
    }
}
