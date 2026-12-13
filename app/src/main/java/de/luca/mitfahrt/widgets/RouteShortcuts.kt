package de.luca.mitfahrt.widgets

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import de.luca.mitfahrt.R
import de.luca.mitfahrt.data.RoutePlan

internal object RouteShortcuts {
    fun supported(context: Context): Boolean =
        context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true

    private fun targetIntent(context: Context, route: RoutePlan): Intent =
        WidgetIntents.mainActivity(context, WidgetAction.Open(WidgetKind.ROUTE, route.id, "departures"))
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.Builder().scheme("mitfahrt").authority("route").appendPath(route.id).build())

    private fun shortcutInfo(context: Context, route: RoutePlan): ShortcutInfo =
        ShortcutInfo.Builder(context, "route-${route.id}")
            .setShortLabel(route.name)
            .setIcon(Icon.createWithResource(context, R.drawable.ic_launcher))
            .setIntent(targetIntent(context, route))
            .build()

    fun pin(context: Context, route: RoutePlan): Boolean = runCatching {
        val manager = context.getSystemService(ShortcutManager::class.java)
        if (!manager.isRequestPinShortcutSupported) return false
        manager.requestPinShortcut(shortcutInfo(context, route), null)
    }.getOrDefault(false)

    /** Updates pinned launcher shortcuts after renames and drops those of deleted routes. */
    fun refreshPinned(context: Context, routes: List<RoutePlan>) {
        runCatching {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return
            val pinned = manager.pinnedShortcuts.filter { it.id.startsWith("route-") }
            if (pinned.isEmpty()) return
            val byId = routes.associateBy { "route-${it.id}" }
            val updates = pinned.mapNotNull { shortcut -> byId[shortcut.id]?.let { route -> shortcutInfo(context, route) } }
            if (updates.isNotEmpty()) manager.updateShortcuts(updates)
            val staleIds = pinned.map { it.id }.filter { it !in byId }
            if (staleIds.isNotEmpty())
                manager.disableShortcuts(staleIds, context.getString(R.string.mitfahrt_widget_label))
        }
    }

    fun removePinned(context: Context, routeId: String) {
        runCatching {
            context.getSystemService(ShortcutManager::class.java)
                ?.disableShortcuts(listOf("route-$routeId"), context.getString(R.string.mitfahrt_widget_label))
        }
    }
}
