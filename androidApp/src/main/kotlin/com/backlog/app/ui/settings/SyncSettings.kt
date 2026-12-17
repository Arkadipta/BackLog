package com.backlog.app.ui.settings

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.sync.PairingState
import com.backlog.app.sync.SyncController
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.ConfirmDialog
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.SyncDot
import com.backlog.app.ui.common.title
import com.backlog.sync.ForgetDeviceResult
import com.backlog.sync.SyncStatus
import com.backlog.sync.SyncedDevice
import com.backlog.sync.SyncedDevices
import kotlinx.coroutines.launch
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.text.DateFormat

/** Settings › Sync (4.5): pairing with the Mac's code, then the status, "Sync now", the devices with Forget (6.1) and unpairing. */
@Composable
fun SyncSettingsScreen(onBack: () -> Unit) {
    val sync = LocalGraph.current.sync ?: return
    val workerUrl by sync.workerUrl.collectAsStateWithLifecycle()
    val status by sync.status.collectAsStateWithLifecycle()
    BackLogScaffold(title = { Text("Sync") }, onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(bottom = 24.dp)) {
            val url = workerUrl
            val now = status
            if (url == null || now == null) Unpaired(sync) else Paired(sync, url, now)
        }
    }
}

@Composable
private fun Unpaired(sync: SyncController) {
    val context = LocalContext.current
    val pairing by sync.pairing.collectAsStateWithLifecycle()
    val busy = pairing == PairingState.Checking || pairing == PairingState.Unpairing
    var pasting by remember { mutableStateOf(false) }
    Text(
        "See the same tasks here and on your Mac. They’re encrypted on this phone before they’re sent, so the Worker never sees them.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp),
    )
    SettingsRow("Scan the Mac’s code", "On the Mac, open BackLog’s Settings › Sync and click Show Code", enabled = !busy) {
        scanCode(context, sync)
    }
    SettingsRow("Paste a pairing link", "From Copy Pairing Link, under the code", enabled = !busy) { pasting = true }
    when (val state = pairing) {
        PairingState.Idle -> Unit
        PairingState.Checking -> Notice("Checking with the Worker…", MaterialTheme.colorScheme.onSurfaceVariant)
        PairingState.Unpairing -> Notice("Unpairing…", MaterialTheme.colorScheme.onSurfaceVariant)
        is PairingState.Failed -> Notice(state.message, MaterialTheme.colorScheme.error, R.drawable.ic_warning)
    }
    if (pasting) {
        LinkDialog(
            onUse = {
                pasting = false
                sync.pair(it)
            },
            onDismiss = { pasting = false },
        )
    }
}

@Composable
private fun Paired(sync: SyncController, workerUrl: String, status: SyncStatus) {
    val context = LocalContext.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    val details = listOfNotNull(
        (status as? SyncStatus.Failed)?.let { SyncController.describe(it.kind, it.message) },
        status.lastSuccessAt?.let { "Last synced ${time(it)}" },
    )
    ListItem(
        supportingContent = if (details.isEmpty()) null else ({ Text(details.joinToString("\n")) }),
        trailingContent = { TextButton(onClick = sync::syncNow, enabled = status !is SyncStatus.Syncing) { Text("Sync now") } },
        colors = rowColors(),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SyncDot(status)
            Text(status.title)
        }
    }
    ListItem(supportingContent = { Text(workerUrl) }, colors = rowColors()) { Text("Worker") }
    SettingsRow("Unpair this phone", "It stops syncing. Tasks stay here, on your Mac and on the Worker") { confirming = true }
    Devices(sync)
    if (confirming) {
        ConfirmDialog(
            title = "Unpair this phone?",
            text = "It stops syncing and forgets the secret. To sync again, scan the code on your Mac.",
            confirm = "Unpair",
            onConfirm = {
                confirming = false
                sync.unpair()
            },
            onDismiss = { confirming = false },
        )
    }
}

/**
 * The devices syncing with the Worker, which it waits for before clearing out
 * old deleted tasks (6.1, D27), each but this phone with Forget.
 */
@Composable
private fun Devices(sync: SyncController) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<SyncedDevices?>(null) }
    var forgetting by remember { mutableStateOf<SyncedDevice?>(null) }
    var forgetError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { devices = sync.devices() }

    SettingsHeader("Devices")
    Text(
        "Tasks deleted more than 90 days ago are cleared out once every device here has synced since. Forget a device you no longer use, so it doesn’t hold that up.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    when (val list = devices) {
        null -> Notice("Loading devices…", MaterialTheme.colorScheme.onSurfaceVariant)
        is SyncedDevices.Failed -> SettingsRow("Couldn’t load the devices", SyncController.describe(list.kind, list.message) + " Tap to try again.") { reload++ }
        is SyncedDevices.Loaded -> for (device in list.devices) {
            ListItem(
                supportingContent = { Text(lastSeen(device.lastSeenAt)) },
                trailingContent = {
                    if (device.isThisDevice) {
                        // Lined up with the Forget buttons' text.
                        Text("This phone", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
                    } else {
                        TextButton(onClick = { forgetting = device }) { Text("Forget") }
                    }
                },
                colors = rowColors(),
            ) { Text(device.displayName) }
        }
    }
    forgetError?.let { Notice(it, MaterialTheme.colorScheme.error, R.drawable.ic_warning) }
    forgetting?.let { device ->
        ConfirmDialog(
            title = "Forget “${device.displayName}”?",
            text = "BackLog stops waiting for it before clearing out old deleted tasks. If it syncs again, it’s added back, and if old deleted tasks were cleared out meanwhile, it downloads everything again first.",
            confirm = "Forget",
            onConfirm = {
                forgetting = null
                scope.launch {
                    val result = sync.forgetDevice(device.id)
                    forgetError = (result as? ForgetDeviceResult.Failed)?.let { SyncController.describe(it.kind, it.message) }
                    reload++
                }
            },
            onDismiss = { forgetting = null },
        )
    }
}

private val SyncedDevice.displayName: String get() = name?.trim()?.ifEmpty { null } ?: "Unnamed device"

/** The Worker keeps it to the hour (API.md). */
private fun lastSeen(millis: Long): String {
    val hours = (System.currentTimeMillis() - millis) / DateUtils.HOUR_IN_MILLIS
    return when {
        hours < 1 -> "Seen in the last hour"
        hours == 1L -> "Last seen an hour ago"
        hours < 24 -> "Last seen $hours hours ago"
        else -> "Last seen on ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(java.util.Date(millis))}"
    }
}

@Composable
private fun Notice(text: String, color: Color, icon: Int? = null) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(16.dp),
    ) {
        if (icon != null) SymbolIcon(icon, label = null, tint = color)
        Text(text, color = color, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** The link holds the secret, so the text isn't saved with the screen, and the keyboard is told not to learn it. */
@Composable
private fun LinkDialog(onUse: (String) -> Unit, onDismiss: () -> Unit) {
    var link by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste a pairing link") },
        text = {
            OutlinedTextField(
                value = link,
                onValueChange = { link = it },
                placeholder = { Text("backlog://pair?…") },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onUse(link) }, enabled = link.isNotBlank()) { Text("Pair") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Google's scanner, in a window of its own, so BackLog needs no camera permission. */
private fun scanCode(context: Context, sync: SyncController) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { sync.pair(it.rawValue.orEmpty()) }
        // The first scan may have to wait for Play services to download the scanner.
        .addOnFailureListener { sync.cannotPair("The scanner didn’t open. Try again in a minute, or paste the link instead. (${it.message})") }
}

/** "at 14:05" today, "on 11 Dec 2026" before that. */
private fun time(millis: Long): String {
    val text = DateUtils.formatSameDayTime(millis, System.currentTimeMillis(), DateFormat.MEDIUM, DateFormat.SHORT)
    return if (DateUtils.isToday(millis)) "at $text" else "on $text"
}
