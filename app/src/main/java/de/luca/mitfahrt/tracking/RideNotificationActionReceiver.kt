package de.luca.mitfahrt.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.luca.mitfahrt.MitfahrtApplication

/**
 * Routes notification action buttons without starting a stopped service:
 * taps on stale notifications are handled (or safely ignored) instead of
 * throwing BackgroundServiceStartNotAllowedException.
 */
class RideNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.getStringExtra(EXTRA_ACTION) ?: return
        runCatching {
            val app = context.applicationContext as? MitfahrtApplication ?: return@runCatching
            when (action) {
                RideService.START_NEXT_LEG -> RideService.correct(context, action, intent.getStringExtra(RideService.EXTRA_HANDOFF))
                RideService.STOP -> RideService.stop(context)
                RideService.TOGGLE_NOTIFICATION_MAP_MODE -> {
                    if (app.store.state.value.running) RideService.correct(context, action)
                    else RideNotifications(context).toggleMapMode()
                }
                else -> RideService.correct(context, action)
            }
        }
    }

    companion object {
        const val ACTION = "de.luca.mitfahrt.RIDE_NOTIFICATION_ACTION"
        const val EXTRA_ACTION = "ride_action"
    }
}
