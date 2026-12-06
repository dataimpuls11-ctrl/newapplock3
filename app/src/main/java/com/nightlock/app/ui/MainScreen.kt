@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nightlock.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nightlock.app.core.DeviceOwnerGuard
import com.nightlock.app.core.LockLogic
import com.nightlock.app.core.PermState
import com.nightlock.app.core.Perms
import com.nightlock.app.core.homePackages
import com.nightlock.app.core.queryActivitiesCompat
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.LockState
import java.util.Calendar

private class AppItem(val pkg: String, val label: String, val icon: Drawable)

private val DAY_ORDER = listOf(
    Calendar.MONDAY to "Mon", Calendar.TUESDAY to "Tue", Calendar.WEDNESDAY to "Wed",
    Calendar.THURSDAY to "Thu", Calendar.FRIDAY to "Fri", Calendar.SATURDAY to "Sat",
    Calendar.SUNDAY to "Sun",
)

@Composable
fun MainScreen(
    state: LockState,
    now: Long,
    perms: PermState,
    onStartLock: (Long) -> Boolean,
    activity: Activity,
) {
    val ctx = LocalContext.current
    val locked = state.isLocked(now)
    var showApps by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf(false) }
    var pickEnd by remember { mutableStateOf(false) }
    var daysText by remember { mutableStateOf("7") }
    var confirm by remember { mutableStateOf<Long?>(null) }

    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()

    Scaffold(topBar = { TopAppBar(title = { Text("NightLock", fontWeight = FontWeight.Bold) }) }) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ---------- Status
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(16.dp)) {
                        if (locked) {
                            Text("LOCK ACTIVE", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(
                                LockLogic.formatRemaining(state.lockEndMs - now),
                                fontSize = 34.sp, fontWeight = FontWeight.Bold
                            )
                            Text("remaining of your lock period")
                            Spacer(Modifier.height(6.dp))
                            Text(
                                LockLogic.statusLine(state, now),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Settings are frozen: you can only add apps/days or extend the lock.",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        } else {
                            Text("No lock running", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("Choose apps, days and night hours, then start a lock below.")
                        }
                    }
                }
            }

            // ---------- Permissions
            item {
                SectionTitle("1 · Permissions")
                PermRow("Accessibility (instant blocking)", perms.accessibility, "Enable") {
                    activity.startActivity(Perms.accessibilityIntent())
                }
                PermRow("Display over other apps", perms.overlay, "Allow") {
                    activity.startActivity(Perms.overlayIntent(ctx))
                }
                PermRow("Device admin (anti-uninstall)", perms.admin, "Activate") {
                    activity.startActivity(Perms.adminIntent(ctx))
                }
                PermRow("Battery: don't restrict (recommended)", null, "Open") {
                    activity.startActivity(Perms.batteryIntent())
                }
                if (DeviceOwnerGuard.isDeviceOwner(ctx)) {
                    Text(
                        "Device Owner mode is on: uninstall, Safe Mode and ADB are blocked by the system during a lock.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // ---------- Apps
            item {
                SectionTitle("2 · Apps to block")
                Card {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${state.targets.size} app(s) selected", fontWeight = FontWeight.SemiBold)
                            if (locked) Text("Locked: you can add apps but not remove them.", fontSize = 12.sp)
                        }
                        Button(onClick = { showApps = true }) { Text(if (state.targets.isEmpty()) "Choose" else "Edit") }
                    }
                }
            }

            // ---------- Schedule
            item {
                SectionTitle("3 · Night window")
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { if (locked) toast("Night hours are frozen during a lock") else pickStart = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("From ${LockLogic.minutesToText(state.startMin)}") }
                            OutlinedButton(
                                onClick = { if (locked) toast("Night hours are frozen during a lock") else pickEnd = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("To ${LockLogic.minutesToText(state.endMin)}") }
                        }
                        if (LockLogic.crossesMidnight(state)) {
                            Text("Crosses midnight: a Friday window runs Fri night into Saturday morning.", fontSize = 12.sp)
                        }
                        Text("Active on (the day the window starts):", fontSize = 13.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DAY_ORDER.forEach { (d, name) ->
                                val on = d in state.days
                                FilterChip(
                                    selected = on,
                                    onClick = {
                                        if (!LockRepository.setDay(d, !on)) toast("Can't remove days during a lock")
                                    },
                                    label = { Text(name) }
                                )
                            }
                        }
                    }
                }
            }

            // ---------- Duration
            item {
                SectionTitle("4 · Lock duration")
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = daysText,
                            onValueChange = { v -> daysText = v.filter { it.isDigit() }.take(5) },
                            label = { Text("Number of lock days (any number)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 3, 7, 14, 30, 60, 90, 365).forEach { n ->
                                FilterChip(selected = daysText == n.toString(), onClick = { daysText = n.toString() }, label = { Text("$n d") })
                            }
                        }
                        if (locked) Text("If this is longer than the time left, the lock is extended. A shorter value never shortens it.", fontSize = 12.sp)

                        val ready = perms.accessibility && perms.admin
                        Button(
                            onClick = {
                                val n = daysText.toLongOrNull() ?: 0L
                                when {
                                    n <= 0 -> toast("Enter at least 1 day")
                                    state.targets.isEmpty() -> toast("Choose at least one app")
                                    state.days.isEmpty() -> toast("Choose at least one day")
                                    !perms.accessibility -> toast("Enable Accessibility first")
                                    !perms.admin -> toast("Activate Device admin first")
                                    else -> confirm = n
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp)
                        ) { Text(if (locked) "Extend lock" else "Start lock") }
                        if (!ready) Text("Enable Accessibility and Device admin above to start.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            item {
                Text(
                    "Honest limits: Safe Mode, ADB, a factory reset or a hardware key combo can still remove protection on a normal (non-Device-Owner) setup. See README.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                )
            }
        }
    }

    if (pickStart) TimeDialog("Night starts", state.startMin, { pickStart = false }) {
        LockRepository.setWindow(it, state.endMin); pickStart = false
    }
    if (pickEnd) TimeDialog("Night ends", state.endMin, { pickEnd = false }) {
        LockRepository.setWindow(state.startMin, it); pickEnd = false
    }

    confirm?.let { n ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (locked) "Extend lock?" else "Start lock?") },
            text = {
                Text(
                    "${state.targets.size} app(s) will be blocked from ${LockLogic.minutesToText(state.startMin)} to " +
                            "${LockLogic.minutesToText(state.endMin)} for $n day(s). " +
                            "You will NOT be able to cancel it or shorten it."
                )
            },
            confirmButton = {
                TextButton(onClick = { onStartLock(n); confirm = null }) { Text("Lock it in") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }
        )
    }

    if (showApps) AppPicker(
        selected = state.targets,
        onToggle = { pkg, on -> if (!LockRepository.setTarget(pkg, on)) toast("Can't remove apps during a lock") },
        onClose = { showApps = false }
    )
}

@Composable
private fun SectionTitle(t: String) {
    Text(t, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun PermRow(title: String, granted: Boolean?, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            when (granted) { true -> "✅ "; false -> "⚠️ "; null -> "ℹ️ " } + title,
            modifier = Modifier.weight(1f), fontSize = 14.sp
        )
        if (granted != true) TextButton(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun TimeDialog(title: String, initialMin: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val st = rememberTimePickerState(initialMin / 60, initialMin % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = st) },
        confirmButton = { TextButton(onClick = { onConfirm(st.hour * 60 + st.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AppPicker(selected: Set<String>, onToggle: (String, Boolean) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { apps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { loadApps(ctx) } }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Apps to block") },
        text = {
            Column {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text("Search") }, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (apps.isEmpty()) Text("Loading…")
                LazyColumn(Modifier.height(380.dp)) {
                    items(apps.filter { it.label.contains(query, true) }, key = { it.pkg }) { a ->
                        val on = a.pkg in selected
                        Row(
                            Modifier.fillMaxWidth().clickable { onToggle(a.pkg, !on) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(a.icon.toBitmap().asImageBitmap(), null, Modifier.size(36.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(a.label, Modifier.weight(1f), maxLines = 1)
                            Checkbox(checked = on, onCheckedChange = { onToggle(a.pkg, it) })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } }
    )
}

private fun loadApps(ctx: Context): List<AppItem> {
    val pm = ctx.packageManager
    val home = ctx.homePackages()
    val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryActivitiesCompat(launch)
        .map { it.activityInfo.packageName }
        .distinct()
        .filter { it != ctx.packageName && it !in home }
        .mapNotNull { pkg ->
            try {
                val ai: ApplicationInfo = pm.getApplicationInfo(pkg, 0)
                AppItem(pkg, ai.loadLabel(pm).toString(), ai.loadIcon(pm))
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
        .sortedBy { it.label.lowercase() }
}

private fun Drawable.toBitmap(): Bitmap {
    if (this is BitmapDrawable && bitmap != null) return bitmap
    val w = intrinsicWidth.coerceAtLeast(1)
    val h = intrinsicHeight.coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    setBounds(0, 0, w, h)
    draw(c)
    return bmp
}
