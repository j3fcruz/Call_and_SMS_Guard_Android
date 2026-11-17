package com.patronhubdevs.callsmsguard.core.threat

/** Counters kept on-device about earlier messages from one sender. Nothing is shared. */
data class SenderStats(
    val total: Int = 0,
    val quarantined: Int = 0,
    val releasedByUser: Int = 0,
    val markedSpam: Int = 0,
)

enum class ReputationLevel { UNKNOWN, FAMILIAR, NEUTRAL, POOR }

data class SenderReputation(val level: ReputationLevel, val adjustment: Int, val explanation: String)

/** Sender reputation derived only from this device's own history with the sender. */
object SenderReputationCalculator {
    fun compute(stats: SenderStats): SenderReputation = when {
        stats.total <= 0 ->
            SenderReputation(ReputationLevel.UNKNOWN, 0, "No earlier messages from this sender are stored on this device.")
        stats.markedSpam >= 1 ->
            SenderReputation(ReputationLevel.POOR, 20, "You marked ${stats.markedSpam} earlier message(s) from this sender as spam.")
        stats.releasedByUser >= 2 ->
            SenderReputation(ReputationLevel.FAMILIAR, -15, "You released ${stats.releasedByUser} earlier message(s) from this sender as not suspicious.")
        stats.quarantined >= 3 && stats.releasedByUser == 0 ->
            SenderReputation(ReputationLevel.POOR, 15, "${stats.quarantined} earlier messages from this sender were quarantined and none were released.")
        else ->
            SenderReputation(ReputationLevel.NEUTRAL, 0, "${stats.total} earlier message(s) from this sender; no strong signal either way.")
    }
}
