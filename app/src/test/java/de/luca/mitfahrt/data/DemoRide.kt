package de.luca.mitfahrt.data

import java.time.Instant

/** Fixed reference journey for alert, map and history tests. */
object DemoRide {
    fun create(now: Instant = Instant.now()): Ride {
        val names = listOf("Start", "Halt 1", "Halt 2", "Halt 3", "Halt 4", "Halt 5", "Ziel")
        val offsets = listOf(-2, 2, 3, 5, 7, 9, 12)
        val stops = names.mapIndexed { index, name ->
            val time = now.plusSeconds(offsets[index] * 60L)
            RideStop("demo:$index", name, null, time, time)
        }
        return Ride(Departure("demo", "006", "Ziel", "demo:0", names[0], "demo",
            stops.first().planned!!, null, "6"), stops, 0, now, demo = true)
    }
}
