package de.luca.mitfahrt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.luca.mitfahrt.MitfahrtApplication
import de.luca.mitfahrt.analytics.OptInAnalytics
import de.luca.mitfahrt.data.AppLocale
import de.luca.mitfahrt.data.CustomSourceProfilesStore
import de.luca.mitfahrt.tracking.HomeAssistantWebhook
import org.json.JSONObject

/** Settings UI for opt-in analytics, the local Home Assistant webhook, custom source
 *  profiles and the app language (Roadmap 4 D). All of it is off/local by default. */

@Composable
internal fun PrivacyAnalyticsCard() {
    val store = rememberAppSettingsStore()
    val settings by store.state.collectAsStateWithLifecycle()
    var generation by remember { mutableIntStateOf(0) }
    // Fresh gadfly-free instance reads the live store; revoking wipes its queue immediately.
    val analytics = remember(store, generation) {
        OptInAnalytics(
            enabled = { store.state.value.bool("analytics_opt_in", false) },
            endpoint = { store.state.value.string("analytics_endpoint") }
        )
    }
    var endpoint by remember(settings.string("analytics_endpoint")) { mutableStateOf(settings.string("analytics_endpoint")) }
    val enabled = settings.bool("analytics_opt_in", false)
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Freiwillige Nutzungsanalyse", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text("Standardmäßig aus. Es werden nur diese vier groben Zähler verwendet:", color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
                }
                Switch(checked = enabled, onCheckedChange = { on ->
                    if (!on) analytics.revoke()
                    store.set("analytics_opt_in", on.toString())
                    if (on) generation++ // fresh instance after a revoke in this process
                })
            }
            Text("• App-Version (nur die Versionsnummer)\n" +
                "• Grobe Fehlerkategorie (z. B. „Zeitüberschreitung“, ohne Inhalt)\n" +
                "• Ladezeit-Bereich (z. B. „unter 1 Sekunde“)\n" +
                "• Handy/Uhr-Abgleich (nur: stimmt überein oder nicht)",
                color = Soft, fontSize = 13.sp, lineHeight = 19.sp)
            Text("Keine Koordinaten, keine Haltestellen, keine Routen, keine Geräte-IDs, keine Monetarisierung. Ohne eigenen Endpunkt bleibt alles auf diesem Gerät.",
                color = Paper, fontSize = 13.sp, lineHeight = 19.sp)
            OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Eigener Endpunkt (optional, nur HTTPS oder lokal)") },
                isError = endpoint.isNotBlank() && !OptInAnalytics.isValidEndpoint(endpoint.trim()))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(shape = ControlShape, onClick = { store.set("analytics_endpoint", endpoint.trim()) },
                    enabled = endpoint.trim() == settings.string("analytics_endpoint") || OptInAnalytics.isValidEndpoint(endpoint.trim()),
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Endpunkt speichern") }
                if (enabled) TextButton(onClick = { analytics.revoke(); store.set("analytics_opt_in", "false"); generation++ },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Sofort löschen & ausschalten") }
            }
        }
    }
}

@Composable
internal fun HomeAssistantCard() {
    val store = rememberAppSettingsStore()
    val settings by store.state.collectAsStateWithLifecycle()
    var url by remember(settings.string("ha_webhook_url")) { mutableStateOf(settings.string("ha_webhook_url")) }
    val enabled = settings.bool("ha_webhook_enabled", false)
    val events = settings.csv("ha_webhook_events").toSet()
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Home Assistant (lokaler Webhook)", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text("Standardmäßig aus. Gesendet werden nur Ereignisname, Linie und Zeitpunkt an dein eigenes Zuhause (lokales Netzwerk oder HTTPS). Keine Hintergrund-Ortung, keine Standorte.",
                        color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
                }
                Switch(checked = enabled, onCheckedChange = { store.set("ha_webhook_enabled", it.toString()) })
            }
            OutlinedTextField(value = url, onValueChange = { url = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Webhook-Adresse (HTTPS oder lokal/LAN)") },
                isError = url.isNotBlank() && !HomeAssistantWebhook.isValidWebhookUrl(url.trim()))
            OutlinedButton(shape = ControlShape, onClick = { store.set("ha_webhook_url", url.trim()) },
                enabled = url.trim() == settings.string("ha_webhook_url") || HomeAssistantWebhook.isValidWebhookUrl(url.trim()),
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Webhook-Adresse speichern") }
            Text("Ereignisse", fontWeight = FontWeight.Medium)
            listOf(
                HomeAssistantWebhook.EVENT_RIDE_STARTED to "Fahrt begonnen",
                HomeAssistantWebhook.EVENT_EXIT_APPROACHING to "Ausstieg steht bevor",
                HomeAssistantWebhook.EVENT_RIDE_ENDED to "Fahrt beendet"
            ).forEach { (event, label) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = event in events, onCheckedChange = { checked ->
                        val next = if (checked) events + event else events - event
                        store.set("ha_webhook_events", next.joinToString(","))
                    })
                    Text(label)
                }
            }
        }
    }
}

@Composable
internal fun CustomSourcesCard() {
    val context = LocalContext.current
    val app = context.applicationContext as? MitfahrtApplication
    val profilesStore = remember(context) { app?.customSourceProfiles ?: CustomSourceProfilesStore(context) }
    val settingsStore = rememberAppSettingsStore()
    var pendingUrl by remember { mutableStateOf("") }
    fun select(id: String) = settingsStore.set(de.luca.mitfahrt.shared.transit.TransitSources.SETTING_REGION_ID, "custom:$id")
    var profiles by remember { mutableStateOf(profilesStore.all()) }
    var draft by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<de.luca.mitfahrt.shared.transit.DeclarativeSourceProfile?>(null) }
    var pendingMeta by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun refresh() { profiles = profilesStore.all(); settingsStore.refresh() }
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Eigene & Community-Quellen", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text("Deklarative Profile (ohne ausführbaren Code). Vor dem Aktivieren siehst du Ziel, Fähigkeiten und Herkunft und kannst abbrechen.",
                color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
            if (profiles.isEmpty()) Text("Noch keine eigenen Quellen installiert.", color = Soft, fontSize = 13.sp)
            profiles.forEach { stored ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stored.profile.displayName, fontWeight = FontWeight.Medium)
                        Text(stored.profile.sources.joinToString(", ") { it.displayName }, color = Soft, fontSize = 12.sp)
                    }
                    if (stored.enabled && stored.serverBaseUrl.isNotBlank()) {
                        TextButton(onClick = { select(stored.profile.id) }) { Text("Nutzen") }
                    }
                    Switch(checked = stored.enabled, onCheckedChange = { on ->
                        profilesStore.setEnabled(stored.profile.id, on); refresh()
                    })
                    TextButton(onClick = { profilesStore.delete(stored.profile.id); refresh() },
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        androidx.compose.material3.Icon(Icons.Outlined.Delete, "Quelle löschen", tint = MaterialTheme.colorScheme.error)
                        Text("Löschen", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            OutlinedTextField(value = draft, onValueChange = { draft = it.take(64_000); error = null },
                modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                label = { Text("Profil-JSON einfügen") },
                supportingText = { Text(error ?: "Erst Vorschau prüfen, dann aktivieren.") })
            OutlinedButton(shape = ControlShape, enabled = draft.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp), onClick = {
                runCatching {
                    val root = JSONObject(draft)
                    val preview = CustomSourceProfilesStore.preview(root)
                    val entry = root.optJSONArray("profiles")?.getJSONObject(0) ?: root
                    val profileObj = entry.optJSONObject("profile") ?: entry
                    pendingUrl = preview.serverBaseUrl
                    pending = preview.profile
                    pendingMeta = listOfNotNull(
                        root.optString("attribution").ifBlank { null }?.let { "Herkunft: $it" },
                        root.optString("license").ifBlank { null }?.let { "Lizenz: $it" },
                        profileObj.optString("attribution").ifBlank { null }?.let { "Herkunft: $it" },
                        profileObj.optString("license").ifBlank { null }?.let { "Lizenz: $it" },
                        pendingUrl.ifBlank { null }?.let { "Ziel: $it" }
                    ).joinToString("\n")
                }.onFailure { error = "Kein gültiges Profil-JSON: ${it.message}" }
            }) { Text("Vorschau prüfen") }
        }
    }
    pending?.let { profile ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Quelle vor dem Aktivieren prüfen") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(profile.displayName, fontWeight = FontWeight.SemiBold)
                    Text("Kennung: ${profile.id}", color = Soft, fontSize = 13.sp)
                    profile.sources.forEach { source ->
                        Text("• ${source.displayName} (${source.id})", fontSize = 13.sp)
                        Text("  Fähigkeiten: ${source.capabilities.joinToString(", ") { it.name }} · ${source.connectionMode.name}",
                            color = Soft, fontSize = 12.sp)
                        if (source.notes.isNotBlank()) Text("  Hinweis/Lizenz: ${source.notes}", color = Soft, fontSize = 12.sp)
                    }
                    if (pendingMeta.isNotBlank()) Text(pendingMeta, color = Soft, fontSize = 12.sp)
                    Text("Erst mit „Aktivieren“ wird die Quelle verwendet. Deaktivieren und Löschen geht jederzeit hier.",
                        color = Soft, fontSize = 12.sp)
                }
            },
            confirmButton = { Button(shape = ControlShape, onClick = {
                profilesStore.upsert(profile, serverBaseUrl = pendingUrl)
                if (pendingUrl.isNotBlank()) select(profile.id)
                refresh(); pending = null; draft = ""
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Aktivieren") } },
            dismissButton = { TextButton(onClick = { pending = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") } })
    }
}

@Composable
internal fun AppLanguageCard() {
    val context = LocalContext.current
    val store = rememberAppSettingsStore()
    val settings by store.state.collectAsStateWithLifecycle()
    val current = settings.string("app_language", "system")
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("App-Sprache", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text("Unabhängig von der Betriebsregion. Wirkt sofort.", color = Soft, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "System", "de" to "Deutsch", "en" to "English").forEach { (key, label) ->
                    FilterChip(selected = current == key, onClick = {
                        store.set("app_language", key)
                        AppLocale.apply(context, key)
                    }, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }
}
