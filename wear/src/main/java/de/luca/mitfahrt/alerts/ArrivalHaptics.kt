package de.luca.mitfahrt.alerts

import android.content.Context
import android.media.AudioAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import java.time.Instant
import java.time.ZoneId
import java.time.LocalTime

/** A single short notification pulse; system vibration/DND settings remain authoritative. */
object ArrivalHaptics {
    private val seenLock = Any()

    /** Ordered FIFO dedup: newest ids survive, oldest fall out first (never an unordered set). */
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

    fun pulse(context: Context, id: String) {
        if (!markSeen(context, id)) return
        val config = context.getSharedPreferences("watch_ride", Context.MODE_PRIVATE)
        if (config.getString("alert_target", "both") in setOf("phone", "off")) return
        if (config.getString("quiet_enabled", "false") == "true") {
            fun minute(value: String?) = value?.toIntOrNull()?.coerceIn(0, 1439) ?: runCatching {
                LocalTime.parse(value).let { it.hour * 60 + it.minute }
            }.getOrDefault(0)
            val local = Instant.now().atZone(ZoneId.of("Europe/Berlin")); val now = local.hour * 60 + local.minute
            val start = minute(config.getString("quiet_start", "22:00")); val end = minute(config.getString("quiet_end", "07:00"))
            val quiet = if (start == end) true else if (start < end) now in start until end else now >= start || now < end
            val critical = (id.startsWith("cancelled/") || id.startsWith("delay/")) && config.getString("quiet_critical", "false") == "true"
            if (quiet && !critical) return
        }
        if (id.startsWith("exit_countdown/")) {
            if (config.getString("vibration_exit", "double") == "off") return
            val remaining = id.substringAfterLast('/').toIntOrNull()
            val wavePattern = when (remaining) {
                3 -> "countdown_3"
                2 -> "countdown_2"
                else -> return
            }
            trigger(context, wavePattern)
            return
        }
        val kind = when {
            id.startsWith("exit/") -> "exit"
            id.startsWith("walking/") -> "walking"
            id.startsWith("delay/") -> "delay"
            id.startsWith("cancelled/") -> "cancelled"
            else -> "arrival"
        }
        trigger(context, config.getString("vibration_$kind", "double") ?: "double")
    }

    /** Does not read or change journey-alert history. A true result means the API accepted the request. */
    fun testPulse(context: Context): Boolean = runCatching {
        if (!context.getSystemService(Vibrator::class.java).hasVibrator()) return@runCatching false
        trigger(context)
    }.getOrDefault(false)

    private fun trigger(context: Context, pattern: String = "double"): Boolean = runCatching {
            if (pattern == "off") return@runCatching false
            val vibrator = context.getSystemService(Vibrator::class.java)
            val wave = when (pattern) {
                "short" -> longArrayOf(0, 180)
                "long" -> longArrayOf(0, 600)
                "countdown_3" -> longArrayOf(0, 90, 90, 90, 90, 90)
                "countdown_2" -> longArrayOf(0, 90, 90, 90)
                else -> longArrayOf(0, 250, 120, 250)
            }
            vibrator.vibrate(VibrationEffect.createWaveform(wave, -1),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build())
            true
    }.getOrDefault(false)
}
