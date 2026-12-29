package app.stationalarm.map

import java.time.Instant
import java.time.ZoneId

/** Map and search always come from the same provider. Google does not allow its results on other maps. */
enum class Provider { GOOGLE, OSM }

/** What [ProviderSwitch] remembers after the app is closed. */
interface ProviderMemory {
    /** The user chose OpenStreetMap by hand. */
    var prefersOsm: Boolean

    /** Google's daily limit is used up until this time, in milliseconds since 1970. */
    var googleLimitUntilMs: Long
}

/** Google first. OpenStreetMap when Google does not work. */
class ProviderSwitch(
    val hasGoogleKey: Boolean,
    private val memory: ProviderMemory,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** Google failed since the app was opened. The next start tries it again. */
    private var googleFailed = false

    val current: Provider
        get() = when {
            !hasGoogleKey || memory.prefersOsm || googleFailed -> Provider.OSM
            nowMs() < memory.googleLimitUntilMs -> Provider.OSM
            else -> Provider.GOOGLE
        }

    fun onGoogleFailed(limitReached: Boolean) {
        if (limitReached) memory.googleLimitUntilMs = nextLimitReset() else googleFailed = true
    }

    /** The user's own choice. Choosing Google also tries it again after a failure. */
    fun choose(provider: Provider) {
        memory.prefersOsm = provider == Provider.OSM
        if (provider == Provider.GOOGLE) {
            googleFailed = false
            memory.googleLimitUntilMs = 0
        }
    }

    /** Google starts a new day at midnight in California. */
    private fun nextLimitReset(): Long {
        val california = ZoneId.of("America/Los_Angeles")
        val today = Instant.ofEpochMilli(nowMs()).atZone(california).toLocalDate()
        return today.plusDays(1).atStartOfDay(california).toInstant().toEpochMilli()
    }
}
