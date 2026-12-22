package com.nsheremet.circa.ui

import android.content.ClipData
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.nsheremet.circa.ColmiProtocol
import com.nsheremet.circa.FirmwareFile
import com.nsheremet.circa.FirmwareKind
import com.nsheremet.circa.SyncWorker
import com.nsheremet.circa.goToRescue
import com.nsheremet.circa.holdRescue
import com.nsheremet.circa.installWarning
import com.nsheremet.circa.isMainFw
import com.nsheremet.circa.isOurs
import com.nsheremet.circa.isRescue
import com.nsheremet.circa.MOTION_LABELS
import com.nsheremet.circa.motionFile
import com.nsheremet.circa.Prefs.ringAddress
import com.nsheremet.circa.Prefs.ringFirmware
import com.nsheremet.circa.Prefs.tapeState
import com.nsheremet.circa.RecordingService
import com.nsheremet.circa.RingInfo
import com.nsheremet.circa.dumpRing
import com.nsheremet.circa.R09_CHAIN
import com.nsheremet.circa.flashFirmware
import com.nsheremet.circa.nextR09Build
import com.nsheremet.circa.lightFile
import com.nsheremet.circa.lightR09File
import com.nsheremet.circa.r09Build
import com.nsheremet.circa.recordLightR09
import com.nsheremet.circa.beatsFile
import com.nsheremet.circa.recordBeats
import com.nsheremet.circa.readRingInfo
import com.nsheremet.circa.recordLight
import com.nsheremet.circa.recordMotion
import com.nsheremet.circa.ringAfterUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime

/** Stock RY02 3.00.33 plus our patches (full-rate stream, motion-only with no gaps, double tap as A1 09, light samples as A1 0C, pulse stored and sent as measured), build ca0010 from emu/patch_fw.py. */
private const val BUNDLED_PATCH = "RY02_3.00.33_ca0010.bin"
/** Colmi's own RY02 3.00.33 image, unchanged: the way back from any patch. */
private const val BUNDLED_STOCK = "RY02_3.00.33_250117.bin"
/** Colmi's own RT09 3.10.22 image, unchanged: the way back. The R09 builds are the assets named after R09_CHAIN's versions. */
private const val BUNDLED_R09_STOCK = "RT09_3.10.22_260420.bin"

/** Settings > Ring lab: record the patched firmware's full-rate motion stream, and install a firmware file on the ring. */
@Composable
internal fun RingLabScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = (ctx as ComponentActivity).lifecycleScope
    val c = AppTheme.colors
    // A1 commands can wipe a stock ring's calibration (R09: A1 01): an R09 gets only the check, the next R09 build, the stock file and the dump.
    var ringInfo by remember { mutableStateOf<RingInfo?>(null) }
    val stored = ctx.ringFirmware
    // Where our own firmware is involved, the last read decides: an install changes what the ring is before a sync stores it.
    val firmware = ringInfo?.firmware?.takeIf { isOurs(it) || isOurs(stored) } ?: stored
    val rescue = isRescue(firmware)
    val main = isMainFw(firmware)
    val ry02 = firmware?.startsWith("RY02") == true
    val r09 = firmware?.startsWith("RT09_3.10.22_") == true
    // what the screen shows only: each recorder reads the ring's version itself before any A1 packet
    val r09Shown = r09Build(firmware) ?: 0
    if (!ry02 && !r09 && !rescue && !main) {
        BackHandler { onBack() }
        return LargeTitleScaffold(
            "Ring lab",
            back = { Text("‹ Settings", style = AppType.headline, color = c.tint, modifier = Modifier.clickable { onBack() }.padding(start = AppSpace.xs, bottom = AppSpace.xs)) },
        ) {
            item {
                Text(
                    "Ring lab works only with RY02 firmware or an R09 on RT09_3.10.22. The active ring reports ${firmware ?: "no firmware read yet: sync first"}.",
                    style = AppType.footnote, color = c.secondaryLabel,
                    modifier = Modifier.padding(start = AppSpace.l, end = AppSpace.l),
                )
            }
        }
    }
    val address = ctx.ringAddress
    val haptic = LocalHapticFeedback.current
    var label by remember { mutableStateOf("other") }
    val shareDir = File(ctx.cacheDir, "share")
    // Labelled motion, light and beat recordings only: the old circa-motion.csv has no dash after "motion".
    fun recordings() = shareDir.listFiles { f -> (f.name.startsWith("circa-motion-") || f.name.startsWith("circa-light-") || f.name.startsWith("circa-beats-")) && f.name.endsWith(".csv") }.orEmpty()
    fun newestDump() = shareDir.listFiles { f -> f.name.startsWith("circa-ringdump-") && f.name.endsWith(".zip") }.orEmpty().maxByOrNull { it.lastModified() }

    var recording by remember { mutableStateOf<Job?>(null) }
    var samples by remember { mutableIntStateOf(0) }
    var stockPackets by remember { mutableIntStateOf(0) }
    var doubleTaps by remember { mutableIntStateOf(0) }
    var lostSamples by remember { mutableStateOf<Int?>(null) }
    var last by remember { mutableStateOf<ColmiProtocol.MotionSample?>(null) }
    var startedAt by remember { mutableStateOf(0L) }
    var motionNote by remember { mutableStateOf("") }
    var hasRecording by remember { mutableStateOf(recordings().isNotEmpty()) }
    var lightJob by remember { mutableStateOf<Job?>(null) }
    var lightSamples by remember { mutableIntStateOf(0) }
    var lightNote by remember { mutableStateOf("") }
    var lightReads by remember { mutableIntStateOf(0) }
    var lightInterval by remember { mutableIntStateOf(0) }
    var lightError by remember { mutableIntStateOf(0) }
    var beatsJob by remember { mutableStateOf<Job?>(null) }
    var beatRows by remember { mutableIntStateOf(0) }
    var beatInterval by remember { mutableIntStateOf(0) }
    var beatError by remember { mutableIntStateOf(0) }
    var beatsNote by remember { mutableStateOf("") }
    var dumpJob by remember { mutableStateOf<Job?>(null) }
    var dumpNote by remember { mutableStateOf("") }
    var dumpStopped by remember { mutableStateOf(false) }
    var hasDump by remember { mutableStateOf(newestDump() != null) }

    var file by remember { mutableStateOf<FirmwareFile?>(null) }
    var checking by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableIntStateOf(0) } // recordings to delete; 0 = dialog closed
    var flashing by remember { mutableStateOf(false) }
    var flashNote by remember { mutableStateOf("") }

    var confirmRescue by remember { mutableStateOf(false) }
    var hold by remember { mutableStateOf<Job?>(null) } // the kept link to a ring in its rescue
    fun readUnconfirmed() = address != null && ctx.tapeState(address).unconfirmed
    var unconfirmed by remember { mutableStateOf(readUnconfirmed()) }
    LaunchedEffect(unconfirmed) { while (unconfirmed) { delay(2_000); unconfirmed = readUnconfirmed() } } // a sync clears it
    DisposableEffect(Unit) { onDispose { hold?.cancel() } }

    val busy = recording != null || lightJob != null || beatsJob != null || flashing || checking || dumpJob != null
    val anyRecording = recording != null || lightJob != null || beatsJob != null
    // leaving mid-update would hide its result; a stray touch in a pocket must not end a recording or a dump (Stop does)
    BackHandler { if (!flashing && !anyRecording && dumpJob == null) onBack() }
    val view = LocalView.current
    DisposableEffect(busy) { view.keepScreenOn = busy; onDispose { view.keepScreenOn = false } }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() }
            file = bytes?.let(::FirmwareFile)
            flashNote = if (bytes == null) "Could not read the file" else ""
        }
    }

    // Without a foreground service Android freezes the app soon after the screen locks, and the recording with it.
    val foreground = Intent(ctx, RecordingService::class.java)
    // a refused start leaves the recording as it was before the service: running while the screen is on
    fun holdForeground() { runCatching { ctx.startForegroundService(foreground) } }

    /** Keeps a ring in its rescue connected while the user picks a file; Install and Check ring take the link over. */
    fun holdLink() {
        holdForeground()
        hold = scope.launch {
            try { withContext(Dispatchers.IO) { holdRescue(ctx, address!!) { ringInfo = it } } }
            finally { ctx.stopService(foreground); hold = null }
        }
    }

    fun rescueRing() {
        flashing = true
        scope.launch {
            val error = withContext(Dispatchers.IO) { goToRescue(ctx, address!!) { flashNote = it } }
            if (error == null) {
                ringInfo = null
                flashNote = "The ring is in its rescue. Choose an update file and install it."
                delay(4_000) // the ring restarts
                holdLink()
            } else flashNote = error
            flashing = false
        }
    }

    fun toggleRecording() {
        recording?.let { it.cancel(); return }
        samples = 0; stockPackets = 0; doubleTaps = 0; lostSamples = null; last = null; motionNote = "Connecting…"; startedAt = System.currentTimeMillis()
        // shortcut: recordings live in cacheDir, the OS may clear them; move to filesDir if a week of files is ever lost
        val out = motionFile(shareDir, label, LocalDateTime.now())
        holdForeground()
        recording = scope.launch {
            var error: String? = null
            try {
                error = withContext(Dispatchers.IO) {
                    recordMotion(ctx, address!!, out, label) { n, s, stock, taps, lost ->
                        samples = n; stockPackets = stock; doubleTaps = taps; lostSamples = lost
                        if (s != null) last = s
                        motionNote = when {
                            n > 0 -> "Recording"
                            stock > 0 -> "Only 1-a-second packets so far. Move the ring; stock firmware never sends more."
                            else -> "Waiting for the ring to move"
                        }
                    }
                }
            } finally { // Stop cancels this coroutine, so nothing after withContext would run
                ctx.stopService(foreground)
                recording = null
                hasRecording = recordings().isNotEmpty()
                motionNote = error ?: "Stopped: $samples samples saved"
            }
        }
    }

    fun toggleLight() {
        lightJob?.let { it.cancel(); return }
        lightSamples = 0; lightReads = 0; lightInterval = 0; lightError = 0; lightNote = "Connecting…"
        val out = if (r09) lightR09File(shareDir, LocalDateTime.now()) else lightFile(shareDir, LocalDateTime.now())
        holdForeground()
        lightJob = scope.launch {
            var error: String? = null
            try {
                error = withContext(Dispatchers.IO) {
                    if (r09) recordLightR09(ctx, address!!, out) { n, reads, ms, err ->
                        lightSamples = n; lightReads = reads; lightInterval = ms; lightError = err; lightNote = "Recording"
                    }
                    else recordLight(ctx, address!!, out) { n -> lightSamples = n; lightNote = "Recording" }
                }
            } finally {
                ctx.stopService(foreground)
                lightJob = null
                hasRecording = recordings().isNotEmpty()
                lightNote = error ?: "Stopped: $lightSamples ${if (r09) "packets" else "samples"} saved"
            }
        }
    }

    fun toggleBeats() {
        beatsJob?.let { it.cancel(); return }
        beatRows = 0; beatInterval = 0; beatError = 0; beatsNote = "Connecting…"
        val out = beatsFile(shareDir, LocalDateTime.now())
        holdForeground()
        beatsJob = scope.launch {
            var error: String? = null
            try {
                error = withContext(Dispatchers.IO) {
                    recordBeats(ctx, address!!, out) { n, ms, err -> beatRows = n; beatInterval = ms; beatError = err; beatsNote = "Recording" }
                }
            } finally {
                ctx.stopService(foreground)
                beatsJob = null
                hasRecording = recordings().isNotEmpty()
                beatsNote = error ?: "Stopped: $beatRows rows saved"
            }
        }
    }

    fun shareRecordings() {
        val uris = recordings().sortedBy { it.name }.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".share", it) }
        if (uris.isEmpty()) return
        ctx.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("text/csv").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // the grant travels with the chooser only through ClipData
                .apply { clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } } },
            null,
        ))
    }

    fun toggleDump() {
        dumpJob?.let { dumpStopped = true; it.cancel(); return }
        dumpNote = "Connecting…"; dumpStopped = false
        holdForeground()
        dumpJob = scope.launch {
            var error: String? = null
            try {
                error = withContext(Dispatchers.IO) { dumpRing(ctx, address!!, shareDir) { dumpNote = it } }
            } finally {
                ctx.stopService(foreground)
                dumpJob = null
                hasDump = newestDump() != null
                dumpNote = error ?: if (dumpStopped) "Stopped: the dump file keeps what was read" else "Complete"
            }
        }
    }

    fun flash(fw: FirmwareFile) {
        flashing = true
        scope.launch {
            hold?.cancelAndJoin()
            val error = withContext(Dispatchers.IO) { flashFirmware(ctx, address!!, fw) { flashNote = it } }
            if (error != null) { flashNote = error; if (isRescue(ctx.ringFirmware)) holdLink() }
            else {
                flashNote = "File sent. Waiting for the ring to restart…"
                val after = withContext(Dispatchers.IO) { ringAfterUpdate(ctx, address!!) }
                ringInfo = after
                flashNote = if (after == null) "File sent, but the ring has not come back yet. Put it on the charger and try Check ring."
                else "Done. The ring reports firmware ${after.firmware ?: "unknown"}." +
                    if (r09 && fw.kind == FirmwareKind.STOCK) " If that is still the old version, the ring did not take the file; press Check ring to read it again." else ""
                if (fw.kind != FirmwareKind.STOCK) {
                    unconfirmed = readUnconfirmed()
                    if (isRescue(after?.firmware)) {
                        flashNote = if (fw.kind == FirmwareKind.RESCUE) "The rescue runs. Choose main.bin and install it."
                        else "The ring is in its rescue. It may start main by itself: wait 2 minutes, then press Check ring."
                        if (fw.kind == FirmwareKind.RESCUE) holdLink() // else holding it would keep main from starting
                    } else SyncWorker.runNow(ctx) // confirms the build
                }
            }
            flashing = false
        }
    }

    LargeTitleScaffold(
        "Ring lab",
        back = { Text("‹ Settings", style = AppType.headline, color = c.tint, modifier = Modifier.clickable(enabled = !flashing && !anyRecording && dumpJob == null) { onBack() }.padding(start = AppSpace.xs, bottom = AppSpace.xs)) },
    ) {
        if (ry02 || r09Shown >= 2) item {
            SettingsGroup(
                "Raw motion",
                if (r09) "Records every accelerometer sample (25 a second) to a file you can share. Needs our R09 build ca0002 or later. Streaming drains the ring's battery fast."
                else "Records every accelerometer sample (25 a second) to a file you can share. Needs the patched firmware; stock firmware sends one sample a second. " +
                    "Firmware before the no-gaps patch only samples while the ring thinks it is moving. Streaming drains the ring's battery fast.",
            ) {
                Row(Modifier.padding(horizontal = AppSpace.l, vertical = AppSpace.m), horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
                    MOTION_LABELS.forEach { k ->
                        val on = k == label
                        Text(
                            k, style = AppType.footnote.copy(fontWeight = FontWeight.Medium), textAlign = TextAlign.Center, maxLines = 1,
                            color = if (on) c.tint else if (recording == null) c.label else c.secondaryLabel,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).background((if (on) c.tint else c.secondaryLabel).copy(alpha = 0.16f))
                                .clickable(enabled = recording == null, role = Role.RadioButton) { haptic.tick(); label = k }.padding(vertical = 9.dp),
                        )
                    }
                }
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow(if (recording != null) "Stop recording" else "Start recording", enabled = address != null && (recording != null || !busy), onClick = ::toggleRecording)
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Status", motionNote.ifEmpty { if (address == null) "No ring set up" else "Idle" })
                Hairline(Modifier.padding(start = AppSpace.l))
                val seconds = ((System.currentTimeMillis() - startedAt) / 1000.0).coerceAtLeast(1.0)
                ValueRow("Samples", if (samples == 0) "–" else "$samples" + if (recording != null) "  (${"%.0f".format(samples / seconds)} a second)" else "")
                Hairline(Modifier.padding(start = AppSpace.l))
                if (samples > 0) {
                    ValueRow("Lost samples", lostSamples?.toString() ?: "not numbered")
                    Hairline(Modifier.padding(start = AppSpace.l))
                }
                ValueRow("Double taps", if (recording == null && doubleTaps == 0) "–" else "$doubleTaps")
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Latest (mg)", last?.let { "x ${it.x}   y ${it.y}   z ${it.z}" } ?: "–")
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow("Share recordings", enabled = hasRecording && !anyRecording, onClick = ::shareRecordings)
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow("Delete recordings", enabled = hasRecording && !anyRecording) { confirmDelete = recordings().size }
            }
        }
        if (ry02) item {
            SettingsGroup(
                "Light",
                "Records the optical sensor's samples to a file shared with the motion recordings. " +
                    "Runs a live heart rate measurement while recording, so the green light is on. Needs the patched firmware.",
            ) {
                ButtonRow(if (lightJob != null) "Stop recording" else "Start recording", enabled = address != null && (lightJob != null || !busy), onClick = ::toggleLight)
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Status", lightNote.ifEmpty { if (address == null) "No ring set up" else "Idle" })
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Samples", if (lightSamples == 0) "–" else "$lightSamples")
            }
        }
        if (r09Shown >= 4) item {
            SettingsGroup(
                "Light",
                "Records the optical sensor's readings, undecoded, to a file shared with the other recordings, for at most 5 minutes. " +
                    "Runs the live HRV measurement while recording, so the green light is on. Needs our R09 build ca0004 or later.",
            ) {
                ButtonRow(if (lightJob != null) "Stop recording" else "Start recording", enabled = address != null && (lightJob != null || !busy), onClick = ::toggleLight)
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Status", if (lightJob != null && lightError != 0) "Ring reports not worn" else lightNote.ifEmpty { if (address == null) "No ring set up" else "Idle" })
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Packets", if (lightSamples == 0) "–" else "$lightSamples")
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Reads", if (lightReads == 0) "–" else "$lightReads")
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Last interval", if (lightInterval == 0) "–" else "$lightInterval ms")
            }
        }
        if (r09) item {
            SettingsGroup(
                "Record beats",
                "Records the beat-to-beat intervals the ring reports during its live HRV measurement, so the green light is on. " +
                    "Wear the ring and keep the hand still for 5 minutes.",
            ) {
                ButtonRow(if (beatsJob != null) "Stop recording" else "Start recording", enabled = address != null && (beatsJob != null || !busy), onClick = ::toggleBeats)
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Status", if (beatsJob != null && beatError != 0) "Ring reports not worn" else beatsNote.ifEmpty { if (address == null) "No ring set up" else "Idle" })
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Rows", if (beatRows == 0) "–" else "$beatRows")
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Last interval", if (beatInterval == 0) "–" else "$beatInterval ms")
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow("Share recordings", enabled = hasRecording && !anyRecording, onClick = ::shareRecordings)
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow("Delete recordings", enabled = hasRecording && !anyRecording) { confirmDelete = recordings().size }
            }
        }
        item {
            val f = file
            SettingsGroup(
                "Firmware",
                "Installs an update file on the ring over Bluetooth. A file that is wrong for this ring, or modified code that fails to start, " +
                    "can leave the ring unusable with no way to repair it. Keep the ring on its charger and next to the phone until it restarts.",
            ) {
                if (ry02) {
                    ButtonRow("Use built-in RY02 build ca0010", enabled = !busy) {
                        file = FirmwareFile(ctx.assets.open(BUNDLED_PATCH).use { it.readBytes() })
                        flashNote = ""
                    }
                    Hairline(Modifier.padding(start = AppSpace.l))
                    ButtonRow("Restore stock firmware", enabled = !busy) {
                        file = FirmwareFile(ctx.assets.open(BUNDLED_STOCK).use { it.readBytes() })
                        flashNote = ""
                    }
                    Hairline(Modifier.padding(start = AppSpace.l))
                    ButtonRow("Choose update file", enabled = !busy) { pick.launch(arrayOf("*/*")) }
                } else if (main) {
                    if (unconfirmed) {
                        ValueRow("Build", "Unconfirmed build: sync within 15 min")
                        Hairline(Modifier.padding(start = AppSpace.l))
                        ButtonRow("Sync now", enabled = !busy) { SyncWorker.runNow(ctx) }
                        Hairline(Modifier.padding(start = AppSpace.l))
                    }
                    ButtonRow("Choose update file", enabled = !busy) { pick.launch(arrayOf("*/*")) }
                    Hairline(Modifier.padding(start = AppSpace.l))
                    ButtonRow("Go to rescue", enabled = address != null && !busy) { confirmRescue = true }
                } else {
                    val running = ringInfo?.firmware ?: firmware
                    val next = nextR09Build(running)
                    if (next != null) {
                        ButtonRow("Use built-in R09 build ${next.substringAfterLast('_')}", enabled = !busy) {
                            file = FirmwareFile(ctx.assets.open("$next.bin").use { it.readBytes() })
                            flashNote = ""
                        }
                        Hairline(Modifier.padding(start = AppSpace.l))
                    } else if (running == R09_CHAIN.last()) {
                        ValueRow("Built-in build", "The newest build is installed")
                        Hairline(Modifier.padding(start = AppSpace.l))
                    }
                    ButtonRow("Restore R09 stock firmware", enabled = !busy) {
                        file = FirmwareFile(ctx.assets.open(BUNDLED_R09_STOCK).use { it.readBytes() })
                        flashNote = ""
                    }
                    Hairline(Modifier.padding(start = AppSpace.l))
                    ButtonRow("Choose update file", enabled = !busy) { pick.launch(arrayOf("*/*")) }
                }
                if (f != null) {
                    Hairline(Modifier.padding(start = AppSpace.l))
                    ValueRow("File", f.problem ?: "${f.version}\nfor ${f.hardware} · ${f.bytes.size / 1024} KB · ${if (f.modified) "modified" else f.kind.label}")
                }
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow(if (checking) "Checking…" else "Check ring", enabled = address != null && !busy) {
                    checking = true
                    scope.launch {
                        hold?.cancelAndJoin()
                        ringInfo = withContext(Dispatchers.IO) { readRingInfo(ctx, address!!) }
                        if (isRescue(ringInfo?.firmware)) holdLink()
                        if (ringInfo == null) flashNote = "Could not reach the ring"
                        checking = false
                    }
                }
                ringInfo?.let {
                    Hairline(Modifier.padding(start = AppSpace.l))
                    ValueRow("Ring", "${it.firmware ?: "unknown"}\n${it.hardware ?: "unknown"} · battery ${it.battery?.level?.let { b -> "$b%" } ?: "unknown"}${it.state?.let { s -> " · $s" }.orEmpty()}")
                }
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow(if (flashing && !main) "Installing…" else "Install on ring", enabled = address != null && f != null && f.problem == null && !busy && !main) { confirm = true }
                if (flashNote.isNotEmpty()) {
                    Hairline(Modifier.padding(start = AppSpace.l))
                    ValueRow("Update", flashNote)
                }
            }
        }
        if (ry02 || r09) item {
            SettingsGroup(
                "Memory dump",
                "Reads the ring's whole memory (ROM, RAM, flash) into a zip file to share. Needs our firmware (on an R09: RT09_3.10.22_ca0001 or later). " +
                    "Can take an hour or more: keep the ring next to the phone, off the finger or on the charger. A stopped dump keeps what it read; " +
                    "the last part is the ROM, the least needed, and may be stopped.",
            ) {
                ButtonRow(if (dumpJob != null) "Stop dump" else "Dump", enabled = address != null && (dumpJob != null || !busy), onClick = ::toggleDump)
                Hairline(Modifier.padding(start = AppSpace.l))
                ValueRow("Status", dumpNote.ifEmpty { if (address == null) "No ring set up" else "Idle" })
                Hairline(Modifier.padding(start = AppSpace.l))
                ButtonRow("Share dump", enabled = hasDump && dumpJob == null) {
                    val uri = newestDump()?.let { FileProvider.getUriForFile(ctx, ctx.packageName + ".share", it) } ?: return@ButtonRow
                    ctx.startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(null, uri) },
                        null,
                    ))
                }
            }
        }
    }

    val f = file
    if (confirm && f != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Install ${f.version}?") },
        text = {
            Text(
                installWarning(firmware, f)?.let { "$it Keep the ring on its charger next to the phone." } ?: if (r09) when (f.version.substringAfterLast('_')) {
                    "ca0001" -> "This build adds a memory read, used by Memory dump. "
                    "ca0002" -> "This build adds a crash record, every motion sample, a motion-only stream and double tap. " +
                        "It is the first build that changes how the ring starts. It has run only in the emulator, from this ring's memory. "
                    "ca0003" -> "This build adds a motion log kept in the ring's memory. It has run only in the emulator, from this ring's memory. "
                    "ca0004" -> "This build adds a copy of the light sensor's readings and the wear state. It has run only in the emulator, from this ring's memory. "
                    "ca0005" -> "This build stores and sends pulse and temperature as measured, where the stock firmware replaced some with made-up or adjusted values. It has run only in the emulator, from this ring's memory. "
                    else -> ""
                } +
                    "If the ring does not start afterwards, it cannot be repaired. Its settings go back to defaults; the next sync sets them again. " +
                    "Keep it on its charger next to the phone; afterwards press Check ring and read the version. " +
                    "The way back is Restore R09 stock firmware."
                else (if (f.unchecked) "This is a modified image: the ring will not check it before installing. " else if (f.modified) "This is a modified image. " else "") +
                    "If the new firmware does not start, the ring cannot be repaired over Bluetooth. " +
                    "The ring must be ${f.hardware}, on its charger, and stay next to the phone.",
            )
        },
        confirmButton = { TextButton({ confirm = false; flash(f) }) { Text("Install", color = c.activity) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )

    if (confirmRescue) AlertDialog(
        onDismissRequest = { confirmRescue = false },
        title = { Text("Go to rescue?") },
        text = {
            Text(
                "The app reads what the ring still holds, then the ring restarts into its rescue. There it records nothing and uses more battery, " +
                    "and it stays there until a firmware file is installed: have the file ready and the ring on its charger.",
            )
        },
        confirmButton = { TextButton({ confirmRescue = false; rescueRing() }) { Text("Go to rescue", color = c.activity) } },
        dismissButton = { TextButton({ confirmRescue = false }) { Text("Cancel") } },
    )

    if (confirmDelete > 0) AlertDialog(
        onDismissRequest = { confirmDelete = 0 },
        text = { Text("Delete $confirmDelete recording${if (confirmDelete == 1) "" else "s"} from this phone? Share them first if you still need them.") },
        confirmButton = {
            TextButton({
                confirmDelete = 0
                recordings().forEach { it.delete() }
                hasRecording = recordings().isNotEmpty()
            }) { Text("Delete", color = c.badText) }
        },
        dismissButton = { TextButton({ confirmDelete = 0 }) { Text("Cancel") } },
    )
}
