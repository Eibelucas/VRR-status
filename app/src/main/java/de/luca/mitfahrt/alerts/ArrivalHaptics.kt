package de.luca.mitfahrt.alerts

import android.content.Context
import android.media.AudioAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import de.luca.mitfahrt.MitfahrtApplication
import de.luca.mitfahrt.data.AppSettings
import de.luca.mitfahrt.data.AppSettingsStore
import de.luca.mitfahrt.data.RuntimeAlertOptions
import java.time.Instant

/** A single short notification pulse; system vibration/DND settings remain authoritative. */
object ArrivalHaptics {
    private val seenLock = Any()

    private fun settings(context: Context): AppSettings {
        val shared = (context.applicationContext as? MitfahrtApplication)?.settingsStore
        if (shared != null) return shared.current()
        val store = AppSettingsStore(context)
        return try { store.current() } finally { store.close() }
    }

    /** Ordered FIFO dedup: oldest ids fall out first (never an unordered set). */
    private fun markSeen(context: Context, id: String): Boolean = synchronized(seenLock) {
        val prefs = context.getSharedPreferences("arrival_haptics", Context.MODE_PRIVATE)
        val legacy = prefs.getStringSet("seen", emptySet()).orEmpty()
        val fifo = (prefs.getString("seen_fifo", null)?.split('\n')?.filter { it.isNotBlank() }
            ?: legacy.toList()).distinct()
        if (id in fifo) return@synchronized false
        prefs.edit()
            .putString("seen_fifo", (fifo.takeLast(99) + id).joinToString("\n"))
            .remove("seen")
            .apply()
        true
    }

    fun pulse(context: Context, id: String, kind: String = "arrival") {
        val settings = settings(context)
        if (!RuntimeAlertOptions.from(settings).allowed(kind, Instant.now())) return
        val waveform = waveform(settings.string("vibration_$kind", if (kind == "exit") "long" else "double")) ?: return
        if (!markSeen(context, id)) return
        trigger(context, waveform)
    }

    /** Does not read or change journey-alert history. A true result means the API accepted the request. */
    fun testPulse(context: Context): Boolean = runCatching {
        if (!context.getSystemService(Vibrator::class.java).hasVibrator()) return@runCatching false
        trigger(context)
    }.getOrDefault(false)

    /** Distinct 3-2-1 tactile pulse before exit (3 short pulses = 3 stops, 2 short pulses = 2 stops). */
    fun pulseCountdown(context: Context, id: String, stopsRemaining: Int) {
        val pattern = when (stopsRemaining) {
            3 -> "countdown_3"
            2 -> "countdown_2"
            else -> return
        }
        val settings = settings(context)
        if (!settings.bool("exit_countdown_haptics", true)) return
        if (settings.string("vibration_exit", "double") == "off") return
        if (!RuntimeAlertOptions.from(settings).allowed("exit", Instant.now())) return
        val waveform = waveform(pattern) ?: return
        if (!markSeen(context, id)) return
        trigger(context, waveform)
    }

    internal fun waveform(name: String): LongArray? = when (name) {
        "off" -> null
        "short" -> longArrayOf(0, 160)
        "long" -> longArrayOf(0, 650)
        "triple" -> longArrayOf(0, 180, 100, 180, 100, 180)
        "countdown_3" -> longArrayOf(0, 90, 90, 90, 90, 90)
        "countdown_2" -> longArrayOf(0, 90, 90, 90)
        else -> longArrayOf(0, 250, 120, 250)
    }

    private fun trigger(context: Context, waveform: LongArray = longArrayOf(0, 250, 120, 250)): Boolean = runCatching {
            val vibrator = context.getSystemService(Vibrator::class.java)
            vibrator.vibrate(VibrationEffect.createWaveform(waveform, -1),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build())
            true
    }.getOrDefault(false)
}
