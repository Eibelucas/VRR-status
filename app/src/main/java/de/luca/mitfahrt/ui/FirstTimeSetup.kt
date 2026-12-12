package de.luca.mitfahrt.ui

import de.luca.mitfahrt.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun FirstTimeSetup(locationAllowed: Boolean, notificationsAllowed: Boolean,
    onLocation: () -> Unit, onNotifications: () -> Unit, onFinish: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = step > 0) { step-- }
    MitfahrtTheme {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Mitfahrt", fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Lime, modifier = Modifier.weight(1f))
                    Text("${step + 1} / 3", color = Soft, fontSize = 13.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                    Spacer(Modifier.height(32.dp))
                    Box(Modifier.size(80.dp).clip(RoundedCornerShape(26.dp)).background(Lime), contentAlignment = Alignment.Center) {
                        Icon(when (step) { 0 -> Icons.Outlined.DirectionsBus; 1 -> Icons.Outlined.NearMe; else -> Icons.Outlined.NotificationsActive },
                            null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(38.dp))
                    }
                    Spacer(Modifier.height(28.dp))
                    Text(when (step) { 0 -> stringResource(R.string.intro_ride); 1 -> stringResource(R.string.intro_nearby); else -> stringResource(R.string.intro_locked) },
                        fontSize = 33.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
                    Spacer(Modifier.height(20.dp))
                    if (step == 0) {
                        SetupFeature(stringResource(R.string.intro_countdown), Icons.Outlined.Schedule)
                        SetupFeature(stringResource(R.string.intro_reports), Icons.Outlined.Description)
                        SetupFeature(stringResource(R.string.intro_watch), Icons.Outlined.Watch)
                    } else Text(if (step == 1) stringResource(R.string.intro_location)
                        else stringResource(R.string.intro_notification), color = Soft, fontSize = 16.sp, lineHeight = 24.sp)
                    if (step == 1 && locationAllowed) {
                        Spacer(Modifier.height(16.dp)); Text(stringResource(R.string.intro_location_ok), color = Lime, fontSize = 14.sp)
                    }
                    if (step == 2) {
                        Spacer(Modifier.height(16.dp))
                        Text(if (notificationsAllowed) stringResource(R.string.intro_notify_ok) else stringResource(R.string.intro_later),
                            color = if (notificationsAllowed) Lime else Soft, fontSize = 14.sp)
                        if (Build.MANUFACTURER.equals("samsung", true) && Build.VERSION.SDK_INT >= 36) {
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.intro_bar), color = Soft, fontSize = 13.sp, lineHeight = 20.sp)
                        }
                    }
                    Spacer(Modifier.height(32.dp))
                }
                Button(shape = ControlShape, onClick = {
                    when {
                        step == 0 -> step++
                        step == 1 && !locationAllowed -> onLocation()
                        step == 1 -> step++
                        !notificationsAllowed -> onNotifications()
                        else -> onFinish()
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(when { step == 0 -> stringResource(R.string.intro_continue); step == 1 -> if (locationAllowed) stringResource(R.string.intro_continue) else stringResource(R.string.intro_allow_location)
                        else -> if (notificationsAllowed) stringResource(R.string.intro_start) else stringResource(R.string.intro_allow_notifications) })
                }
                TextButton(onClick = { if (step == 1) step++ else onFinish() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    // On the location step the secondary action always continues to the next step
                    // (never silently finishes the whole introduction), wording matches the action.
                    Text(if (step == 1 && !locationAllowed) stringResource(R.string.intro_no_location) else if (step == 1) stringResource(R.string.intro_unchanged) else if (step == 2) stringResource(R.string.intro_open) else stringResource(R.string.intro_skip), color = Soft)
                }
            }
        }
    }
}

@Composable
private fun SetupFeature(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Lime, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp)); Text(text, fontSize = 15.sp, lineHeight = 22.sp, color = Paper)
    }
}
