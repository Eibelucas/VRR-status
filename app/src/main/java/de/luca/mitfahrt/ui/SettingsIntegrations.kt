package de.luca.mitfahrt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.luca.mitfahrt.MitfahrtApplication
import de.luca.mitfahrt.R
import de.luca.mitfahrt.analytics.OptInAnalytics
import de.luca.mitfahrt.data.CustomSourceProfilesStore
import de.luca.mitfahrt.tracking.HomeAssistantWebhook
import org.json.JSONObject

/** Settings UI for opt-in analytics, the local Home Assistant webhook, custom source
 *  profiles and the app language (Roadmap 4 D). All of it is off/local by default. */

@Composable
private fun IntegrationToggle(title: String, description: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Switch(checked = checked, onCheckedChange = null)
    }
    Text(description, color = Soft, fontSize = 13.sp, lineHeight = 19.sp)
}

@Composable
internal fun EndpointEditor(key: String, saved: String, save: (String) -> Unit) {
    val webhook = key == "ha_webhook_url"
    val label = stringResource(if (webhook) R.string.integrations_hook_url else R.string.integrations_endpoint)
    val button = stringResource(if (webhook) R.string.integrations_save_hook else R.string.integrations_save_endpoint)
    var draft by remember(key, saved) { mutableStateOf(saved) }
    var visible by remember(key, saved) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { visible = false }
    val target = draft.trim()
    val warning = remember(webhook, target) {
        val valid = if (webhook) HomeAssistantWebhook.isValidWebhookUrl(target) else OptInAnalytics.isValidEndpoint(target)
        when {
            target.isEmpty() -> null
            !valid -> R.string.integrations_invalid
            target.startsWith("http://", true) && !android.security.NetworkSecurityPolicy.getInstance()
                .isCleartextTrafficPermitted(java.net.URI(target).host) -> R.string.integrations_http
            else -> null
        }
    }
    OutlinedTextField(
        value = draft, onValueChange = { draft = it; if (it.isEmpty()) visible = false }, modifier = Modifier.fillMaxWidth(),
        singleLine = true, label = { Text(label) }, isError = warning != null,
        // A webhook path can be a private token. Never expose a stored path in the settings overview.
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            if (draft.isNotEmpty()) IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    stringResource(if (visible) R.string.integrations_hide else R.string.integrations_show))
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        supportingText = {
            if (warning != null) Text(stringResource(warning))
            else if (target.isNotEmpty() && saved == target) Text(stringResource(R.string.integrations_saved))
        }
    )
    OutlinedButton(shape = ControlShape, onClick = { save(target) },
        enabled = target != saved && warning == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (target.isEmpty() && saved.isNotEmpty()) stringResource(R.string.integrations_remove) else button)
    }
}

@Composable
internal fun PrivacyAnalyticsCard() {
    val store = rememberAppSettingsStore()
    val settings by store.state.collectAsStateWithLifecycle()
    var generation by remember { mutableIntStateOf(0) }
    val analytics = remember(store, generation) {
        OptInAnalytics(
            enabled = { store.state.value.bool("analytics_opt_in", false) },
            endpoint = { store.state.value.string("analytics_endpoint") }
        )
    }
    fun setOptIn(on: Boolean) {
        if (!on) analytics.revoke()
        store.set("analytics_opt_in", on.toString())
        if (on) generation++
    }
    val enabled = settings.bool("analytics_opt_in", false)
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntegrationToggle(stringResource(R.string.integrations_analytics),
                stringResource(R.string.integrations_analytics_info), enabled, ::setOptIn)
            Text(stringResource(R.string.integrations_analytics_counts), color = Soft, fontSize = 13.sp, lineHeight = 19.sp)
            Text(stringResource(R.string.integrations_analytics_privacy), color = Paper, fontSize = 13.sp, lineHeight = 19.sp)
            EndpointEditor("analytics_endpoint", settings.string("analytics_endpoint")) {
                store.set("analytics_endpoint", it)
            }
            if (enabled) TextButton(onClick = { setOptIn(false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.integrations_revoke))
            }
        }
    }
}

@Composable
internal fun HomeAssistantCard() {
    val store = rememberAppSettingsStore()
    val settings by store.state.collectAsStateWithLifecycle()
    val enabled = settings.bool("ha_webhook_enabled", false)
    val events = HomeAssistantWebhook.parseEvents(settings.string("ha_webhook_events"))
    val target = settings.string("ha_webhook_url")
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntegrationToggle(stringResource(R.string.integrations_webhook),
                stringResource(R.string.integrations_webhook_info), enabled) {
                store.set("ha_webhook_enabled", it.toString())
            }
            EndpointEditor("ha_webhook_url", target) { store.set("ha_webhook_url", it) }
            Text(stringResource(R.string.integrations_events), fontWeight = FontWeight.Medium,
                modifier = Modifier.semantics { heading() })
            if (enabled && (target.isBlank() || events.isEmpty())) {
                Text(stringResource(if (target.isBlank()) R.string.integrations_missing_url else R.string.integrations_empty_events),
                    fontSize = 13.sp, lineHeight = 19.sp, color = Soft)
            }
            listOf(
                HomeAssistantWebhook.EVENT_RIDE_STARTED to R.string.integrations_started,
                HomeAssistantWebhook.EVENT_EXIT_APPROACHING to R.string.integrations_approach,
                HomeAssistantWebhook.EVENT_RIDE_ENDED to R.string.integrations_ended
            ).forEach { (event, label) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = event in events, role = Role.Checkbox) { checked ->
                        val next = if (checked) events + event else events - event
                        store.set("ha_webhook_events", next.joinToString(","))
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked = event in events, onCheckedChange = null)
                    Text(stringResource(label), modifier = Modifier.weight(1f))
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
    var pendingMeta by remember { mutableStateOf(emptyList<Pair<Int, String>>()) }
    var error by remember { mutableStateOf<Int?>(null) }
    fun refresh() { profiles = profilesStore.all(); settingsStore.refresh() }
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.source_custom_heading), modifier = Modifier.semantics { heading() },
                fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(stringResource(R.string.source_custom_text), color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
            if (profiles.isEmpty()) Text(stringResource(R.string.source_custom_empty), color = Soft, fontSize = 13.sp)
            profiles.forEach { stored ->
                val name = stored.profile.displayName
                val toggle = stringResource(R.string.source_custom_switch, name)
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .toggleable(value = stored.enabled, role = Role.Switch) { on ->
                        profilesStore.setEnabled(stored.profile.id, on)
                        refresh()
                    }.semantics { contentDescription = toggle },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(name, fontWeight = FontWeight.Medium)
                        Text(stored.profile.sources.joinToString(", ") { it.displayName }, color = Soft, fontSize = 12.sp)
                    }
                    Switch(checked = stored.enabled, onCheckedChange = null)
                }
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (stored.enabled && stored.serverBaseUrl.isNotBlank()) {
                        TextButton(onClick = { select(stored.profile.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.source_custom_use))
                        }
                    }
                    val delete = stringResource(R.string.source_custom_delete, name)
                    TextButton(onClick = { profilesStore.delete(stored.profile.id); refresh() },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = delete }) {
                        Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
                        Text(stringResource(R.string.source_custom_remove), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            OutlinedTextField(value = draft, onValueChange = { draft = it.take(64_000); error = null },
                modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                label = { Text(stringResource(R.string.source_custom_label)) },
                isError = error != null,
                supportingText = { Text(stringResource(error ?: R.string.source_custom_help)) })
            OutlinedButton(shape = ControlShape, enabled = draft.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp), onClick = {
                runCatching {
                    val root = JSONObject(draft)
                    val preview = CustomSourceProfilesStore.preview(root)
                    val entry = root.optJSONArray("profiles")?.getJSONObject(0) ?: root
                    val profileObj = entry.optJSONObject("profile") ?: entry
                    pendingUrl = preview.serverBaseUrl
                    pending = preview.profile
                    pendingMeta = listOfNotNull(
                        root.optString("attribution").ifBlank { null }?.let { R.string.source_custom_origin to it },
                        root.optString("license").ifBlank { null }?.let { R.string.source_custom_license to it },
                        profileObj.optString("attribution").ifBlank { null }?.let { R.string.source_custom_origin to it },
                        profileObj.optString("license").ifBlank { null }?.let { R.string.source_custom_license to it },
                        pendingUrl.ifBlank { null }?.let { R.string.source_custom_destination to it }
                    ).distinct()
                }.onFailure { error = R.string.source_custom_invalid }
            }) { Text(stringResource(R.string.source_custom_review)) }
        }
    }
    pending?.let { profile ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(stringResource(R.string.source_custom_dialog)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(profile.displayName, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.source_custom_id, profile.id), color = Soft, fontSize = 13.sp)
                    profile.sources.forEach { source ->
                        Text("• ${source.displayName} (${source.id})", fontSize = 13.sp)
                        Text(stringResource(R.string.source_custom_features, source.capabilities.joinToString(", ") { it.name }, source.connectionMode.name),
                            color = Soft, fontSize = 12.sp)
                        if (source.notes.isNotBlank()) Text(stringResource(R.string.source_custom_notice, source.notes), color = Soft, fontSize = 12.sp)
                    }
                    pendingMeta.forEach { (label, value) ->
                        Text(stringResource(label, value), color = Soft, fontSize = 12.sp)
                    }
                    Text(stringResource(R.string.source_custom_consent),
                        color = Soft, fontSize = 12.sp)
                }
            },
            confirmButton = { Button(shape = ControlShape, onClick = {
                runCatching {
                    profilesStore.upsert(profile, serverBaseUrl = pendingUrl)
                    if (pendingUrl.isNotBlank()) select(profile.id)
                    refresh()
                    draft = ""
                    error = null
                }.onFailure { error = R.string.source_custom_save_failed }
                pending = null
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.source_custom_enable)) } },
            dismissButton = { TextButton(onClick = { pending = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.gtfs_cancel)) } })
    }
}

@Composable
internal fun AppLanguageCard() {
    val store = rememberAppSettingsStore()
    val settings by store.state.collectAsStateWithLifecycle()
    val current = settings.string("app_language", "system")
    AppCard(Modifier.fillMaxWidth(), shape = Shape, colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.settings_language), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(stringResource(R.string.language_help), color = Soft, fontSize = 13.sp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("system" to stringResource(R.string.settings_language_system), "de" to "Deutsch", "en" to "English").forEach { (key, label) ->
                    FilterChip(selected = current == key, onClick = {
                        store.set("app_language", key)
                    }, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }
}
