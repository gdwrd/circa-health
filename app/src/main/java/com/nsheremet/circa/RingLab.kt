package com.nsheremet.circa

import android.content.Context
import com.nsheremet.circa.Prefs.rememberRing
import com.nsheremet.circa.Prefs.rings
import com.nsheremet.circa.Prefs.vmUrl
import com.nsheremet.circa.Prefs.ringFirmware
import com.nsheremet.circa.Prefs.setTapeState
import com.nsheremet.circa.Prefs.tapeState
import com.nsheremet.circa.RingProtocol.Command
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// Ring lab: full-rate motion recording and the firmware updater.
// Both were worked out against the emulated firmware in emu/ (ringemu.py); see emu/patch_fw.py for the patch.

/** CRC-16/MODBUS over [data]; 0xFFFF for empty input, as the update protocol expects. */
fun crc16(data: ByteArray): Int {
    var crc = 0xFFFF
    for (b in data) {
        crc = crc xor (b.toInt() and 0xff)
        repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
    }
    return crc
}

/** One update packet: `BC type len(2) crc16(2) payload`, little-endian. */
fun updatePacket(type: Int, payload: ByteArray = ByteArray(0)): ByteArray {
    val crc = crc16(payload)
    return byteArrayOf(0xBC.toByte(), type.toByte(), payload.size.toByte(), (payload.size shr 8).toByte(), crc.toByte(), (crc shr 8).toByte()) + payload
}

// Our own firmware (docs/newfw/RESCUE.md, MAIN.md): the version texts it reports begin with these, and what it advertises.
const val OUR_FW = "RT09_NF_"
const val RESCUE_FW = "RT09_NF_rescue"
const val MAIN_FW = "RT09_NF_main"
const val RESCUE_NAME = "Circa rescue"
const val MAIN_NAME = "Circa"

fun isOurs(firmware: String?) = firmware?.startsWith(OUR_FW) == true
fun isRescue(firmware: String?) = firmware?.startsWith(RESCUE_FW) == true
/** After first.bin or a main file the ring runs main, whatever the file is called. */
fun isMainFw(firmware: String?) = isOurs(firmware) && !isRescue(firmware)

/** What an update file is. [STOCK]: any app image that is not ours, Colmi's or a patch of it. */
enum class FirmwareKind(val label: String) { STOCK("vendor"), RESCUE("our rescue, without main"), FIRST("our rescue and main, first install"), MAIN("our main") }

/** An update file: an 80-byte wrapper (lengths, byte sum, version texts), then the Realtek app image or our main (its own header). */
class FirmwareFile(val bytes: ByteArray) {
    private fun le32(o: Int) = (0..3).sumOf { (bytes[o + it].toLong() and 0xff) shl (8 * it) }
    private fun le16(o: Int) = (bytes[o].toInt() and 0xff) or ((bytes[o + 1].toInt() and 0xff) shl 8)
    private fun text(o: Int) = String(bytes, o, 32, Charsets.US_ASCII).substringBefore('\u0000')

    val version: String = if (bytes.size >= WRAP) text(0x10) else ""
    val hardware: String = if (bytes.size >= WRAP) text(0x30) else ""
    private fun mainAt(o: Int) = bytes.size >= o + 0x40 && le32(o) == MAIN_MAGIC

    val kind: FirmwareKind = when {
        mainAt(WRAP) -> FirmwareKind.MAIN
        !isOurs(version) -> FirmwareKind.STOCK
        mainAt(WRAP + RESCUE_SIZE) -> FirmwareKind.FIRST
        else -> FirmwareKind.RESCUE
    }

    /** What the rescue's own check would refuse (RESCUE.md section 5); an image length off a multiple of 4 would leave a dead ring. */
    private fun ourProblem(): String? {
        val image = bytes.size - WRAP
        return when {
            le32(0) != 0x81BDC3E5L -> "Not an update file (wrong start)"
            hardware != "RT09_V3.1" -> "Not for this ring's board (${hardware.ifEmpty { "none named" }})"
            !version.startsWith("RT09_") -> "Not an R09 firmware (${version.ifEmpty { "no version" }})"
            image % 4 != 0 -> "Image length is not a multiple of 4"
            kind == FirmwareKind.MAIN -> when {
                le32(WRAP + 4) != image.toLong() -> "Main's length does not match the file"
                le32(WRAP + 0x0C) != 0x39305452L -> "Main is for another board"
                image > 0x19000 -> "Main is too large"
                else -> null
            }
            image > 0x24000 -> "The image is too large"
            bytes[WRAP].toInt() != 0x0C || le16(WRAP + 2) or 0x80 != 0x0981 || le16(WRAP + 6) != 0 ||
                !bytes.copyOfRange(WRAP + 0x0C, WRAP + 0x1C).contentEquals(ROM_UUID) || le32(WRAP + 0x28) != SLOT ||
                le32(WRAP + 0x1C) !in SLOT + HEADER until SLOT + image -> "The image header is not the R09's"
            else -> null
        }
    }

    /** Why this is not an installable image; null when every field agrees. */
    val problem: String? = when {
        bytes.size < WRAP + HEADER || bytes.size > 400_000 -> "Not an update file (wrong size)"
        le32(4) != (bytes.size - WRAP).toLong() || le32(8) != le32(4) -> "Length fields do not match the file"
        le32(0x0C) != bytes.drop(WRAP).sumOf { (it.toInt() and 0xff).toLong() } and 0xFFFFFFFFL -> "Byte sum does not match (file damaged?)"
        kind == FirmwareKind.MAIN -> ourProblem()
        le16(WRAP + 4) != 0x2793 -> "Not an RY02 app image"
        le32(WRAP + 8) != (bytes.size - WRAP - HEADER).toLong() -> "Image length does not match the file"
        kind != FirmwareKind.STOCK -> ourProblem()
        else -> null
    }

    /** True when the image is already marked ready (our builds up to ca0008): the ring installs it without its integrity check. */
    val unchecked: Boolean = problem == null && le16(WRAP + 2) and 0x80 == 0

    /** Ours, not the vendor's: marked ready, or tagged _ca<nnnn> (from ca0009 the flag is the vendor's and the header's digest is true). */
    val modified: Boolean = unchecked || problem == null && Regex("_ca\\d{4}$").containsMatchIn(version)

    private companion object {
        const val WRAP = 0x50
        const val HEADER = 0x400
        const val MAIN_MAGIC = 0x00804D43L
        const val RESCUE_SIZE = 0xA000 // main's place in first.bin
        const val SLOT = 0x826000L
        val ROM_UUID = intArrayOf(0xF9, 0x4C, 0x6B, 0x7E, 0x11, 0xC5, 0xEB, 0x11, 0x82, 0x82, 0xF7, 0x4A, 0x0C, 0x0C, 0xEF, 0x5B).map { it.toByte() }.toByteArray()
    }
}

/** SHA-256 of the R09 files the app carries: our builds RT09_3.10.22_ca0001..ca0005 and Colmi's RT09_3.10.22_260420 (the way back). */
const val R09_CA0001_SHA256 = "ff81985dab4bf460d12f04b7862e34dbf0514ba0db66ec111c873f0b04041e63"
const val R09_CA0002_SHA256 = "b96499c81480361e4a8144dff2be07bd3d02614fb23174ae8fdc85eec418923b"
const val R09_CA0003_SHA256 = "e56a53e9ceecdc934332103489d978f8dd81596abd3a13984cdda183d22124ba"
const val R09_CA0004_SHA256 = "bc1106d0fad4656cc2745a01090b547f42054ae88ba7a9b61c64138267c79ce4"
const val R09_CA0005_SHA256 = "d2218bdfe81dcc9a2068615c98e1117070d772223d63f44a6a46c506503374a1"
const val R09_STOCK_SHA256 = "5e85bb1a2fc0c4d2f25dd7ef8927bf00b17d15c78b60851f0183fe0aa4d71d2e"

/** The probe build (docs/newfw/PROBE.md): stock plus read-only commands. Not carried by the app and not in [R09_CHAIN]. */
const val R09_PROBE = "RT09_3.10.22_ca0000"
const val R09_PROBE_SHA256 = "efe6876b162b2fcc584a25d2f267606c83ca0c49e650f40419770eb8c6651cbd"

/** Stock, then our builds in the order they go on an R09, one at a time, each only after the one before runs. */
val R09_CHAIN = listOf("RT09_3.10.22_260420", "RT09_3.10.22_ca0001", "RT09_3.10.22_ca0002", "RT09_3.10.22_ca0003", "RT09_3.10.22_ca0004", "RT09_3.10.22_ca0005")

/** The build to install after [running]; null on the newest build and on any version not in [R09_CHAIN]. */
fun nextR09Build(running: String?): String? {
    val i = R09_CHAIN.indexOf(running ?: return null)
    return if (i < 0) null else R09_CHAIN.getOrNull(i + 1)
}

fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * Why [fw] may not go on a ring that runs [running]; null when it may (the other checks in [flashFirmware] still follow).
 * An R09 on 3.10.22 takes only the six bundled R09 files and the probe: anything else was never run in the emulator on that model.
 * Of those, the stock file always and a build only right after the one before it, whatever version the screen last showed.
 * The probe goes over any build in [R09_CHAIN]; from the probe, stock or straight to the newest build (emu/test_r09_probe.py ran both).
 * Our own rescue or first.bin goes on there too. The rescue takes our files and Colmi's own; our main takes none.
 */
fun installRefusal(running: String?, fw: FirmwareFile): String? = when {
    running?.startsWith("RY02") == true -> null
    isRescue(running) -> if (fw.kind != FirmwareKind.STOCK || sha256Hex(fw.bytes) == R09_STOCK_SHA256) null
        else "The rescue installs only our files and Colmi's own R09 file"
    isOurs(running) -> "The ring runs our firmware: press Go to rescue first"
    running?.startsWith("RT09_3.10.22_") == true -> when {
        fw.kind == FirmwareKind.RESCUE || fw.kind == FirmwareKind.FIRST -> null
        fw.kind == FirmwareKind.MAIN -> "Main needs our rescue on the ring: install first.bin, or rescue.bin and then this file"
        sha256Hex(fw.bytes) !in setOf(R09_CA0001_SHA256, R09_CA0002_SHA256, R09_CA0003_SHA256, R09_CA0004_SHA256, R09_CA0005_SHA256, R09_STOCK_SHA256, R09_PROBE_SHA256) ->
            "On an R09 only the built-in R09 files and the probe build can be installed"
        running == R09_PROBE -> if (fw.version == R09_CHAIN.first() || fw.version == R09_CHAIN.last()) null
            else "From the probe build only stock or ${R09_CHAIN.last()} can be installed"
        fw.version == R09_PROBE && running in R09_CHAIN -> null
        fw.version != R09_CHAIN[0] && fw.version != nextR09Build(running) ->
            "The ring runs $running: ${fw.version} is not the build after it. Press Check ring and choose again"
        else -> null
    }
    else -> "Install works only on a ring running RY02 or RT09_3.10.22 firmware; this ring reports ${running ?: "unknown"}"
}

/** What the user must know before [fw] goes on a ring that runs [running], where our own firmware is involved; null = nothing beyond the usual text. */
fun installWarning(running: String?, fw: FirmwareFile): String? {
    val rescue = isRescue(running)
    return when {
        fw.kind == FirmwareKind.MAIN -> "The rescue stays on the ring, so a main that does not work can be replaced. " +
            "The ring must sync within 15 minutes of its start, or it goes back to the rescue."
        rescue -> "This file replaces the rescue itself" + (if (fw.kind == FirmwareKind.STOCK) ", and our main with it. " else ". ") +
            "If the new one does not start, the ring cannot be repaired."
        fw.kind == FirmwareKind.STOCK -> null
        else -> "This replaces the ring's firmware with our own. After it there is no way back except through the rescue: Colmi's app can no longer update the ring, " +
            "and if the rescue does not start, the ring cannot be repaired. " +
            (if (fw.kind == FirmwareKind.RESCUE) "The rescue records nothing: install main right after it. " else "") +
            "Sync first: what the ring still holds is lost."
    }
}

/** The rescue's answers 1..5 (RESCUE.md section 5). */
fun rescueRefusal(status: Int): String = when (status) {
    1 -> "a part came in the wrong order; start again"
    2 -> "the file is not for this ring (size, board, version or header)"
    3 -> "the file arrived damaged (checksum); start again"
    4 -> "the ring's flash did not take it"
    5 -> "the image's own hash is wrong"
    else -> "status $status"
}

data class RingInfo(val hardware: String?, val firmware: String?, val battery: ColmiProtocol.BatteryStatus?, val state: String? = null)

private suspend fun ringInfo(conn: ColmiConnection): RingInfo {
    if (conn.isMain) {
        val ring = MainRing(conn.notifyMain, {}, conn::writeMain)
        val hello = ring.hello()
        val status = ring.ask(Command.STATUS)?.fields.orEmpty()
        return RingInfo(if (hello["board"] == 1L) "RT09_V3.1" else null, mainVersion(hello), mainBattery(status), mainState(status))
    }
    val hw = conn.readString(ColmiProtocol.CHAR_HARDWARE_REV)
    val fw = conn.readString(ColmiProtocol.CHAR_FIRMWARE_REV) ?: RESCUE_FW.takeIf { conn.name == RESCUE_NAME }
    conn.writePacket(ColmiProtocol.batteryRequest())
    val battery = withTimeoutOrNull(5_000) {
        var b: ColmiProtocol.BatteryStatus?
        do b = ColmiProtocol.parseBatteryPacket(conn.notifyV1.receive()) while (b == null)
        b
    }
    return RingInfo(hw, fw, battery)
}

/** Connects, reads the ring's versions and battery, disconnects; null when the ring does not answer. */
suspend fun readRingInfo(ctx: Context, address: String): RingInfo? {
    val conn = ColmiConnection(ctx, address)
    SyncWorker.liveHrActive = true // keeps a background sync off the ring
    return try {
        if (conn.connect()) ringInfo(conn).also {
            // to, from or within our firmware: the next connection must know which it is
            if (it.firmware != null && (isOurs(it.firmware) || isOurs(ctx.rings.firstOrNull { r -> r.address == address }?.firmware))) ctx.rememberRing(address, null, it.firmware)
        } else null
    } catch (t: Throwable) {
        null
    } finally {
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/**
 * Sends [fw] to the ring the way the public web flasher does: start, announce (length, CRC, byte sum), 1 KB parts,
 * finish, apply. The ring answers each step; it restarts about a second after "apply".
 * Returns null when the ring took the whole file, else what went wrong. Until "apply" the ring keeps its old firmware.
 * Our rescue speaks the same protocol, and says why it refuses.
 */
suspend fun flashFirmware(ctx: Context, address: String, fw: FirmwareFile, onProgress: (String) -> Unit): String? {
    fw.problem?.let { return it }
    val conn = ColmiConnection(ctx, address)
    SyncWorker.liveHrActive = true // a background sync mid-update would mix its packets into ours
    return try {
        onProgress("Connecting…")
        if (!conn.connect()) return "Could not connect to the ring"
        val info = ringInfo(conn)
        // Same chip and update wrapper on the stock R09: a file whose hardware text matches it would otherwise go through.
        installRefusal(info.firmware ?: ctx.ringFirmware, fw)?.let { return it }
        if (info.hardware != fw.hardware) return "This file is for ${fw.hardware}, the ring is ${info.hardware ?: "unknown"}"
        // A patched image is RY02_3.00.33_ca0001 (older ones _circa<n>): it replaces the stock build of that name or another patch of it.
        val base = fw.version.substringBeforeLast('_')
        if (fw.modified && info.firmware?.substringBeforeLast('_') != base) return "This patch is for $base, the ring runs ${info.firmware ?: "unknown"}"
        val battery = info.battery ?: return "Could not read the ring's battery"
        if (battery.level < 30 && !battery.charging) return "Ring battery is ${battery.level}%: charge it to 30% first"

        val chunk = minOf(200, conn.requestMtu(247) - 3) // the web flasher's 200-byte writes when the link allows
        suspend fun send(type: Int, payload: ByteArray = ByteArray(0)): Boolean =
            updatePacket(type, payload).asList().chunked(chunk).all { conn.writeCommand(it.toByteArray()) }
        val rescue = isRescue(info.firmware)
        var status = 0 // of the last answer
        fun why(text: String) = if (rescue && status != 0) "The rescue refused: ${rescueRefusal(status)}" else text
        suspend fun answered(type: Int): Boolean {
            val p = withTimeoutOrNull(20_000) {
                var p: ByteArray
                do p = conn.notifyV2.receive() while (p.size < 7 || p[0] != 0xBC.toByte() || p[1].toInt() != type)
                p
            }
            status = p?.get(6)?.toInt() ?: 0
            return p != null && status == 0
        }
        suspend fun step(type: Int, payload: ByteArray = ByteArray(0)) = send(type, payload) && answered(type)

        val image = fw.bytes
        val crc = crc16(image)
        val sum = image.sumOf { it.toInt() and 0xff } and 0xFFFF
        val announce = byteArrayOf(1) + ByteArray(4) { (image.size shr (8 * it)).toByte() } +
            byteArrayOf(crc.toByte(), (crc shr 8).toByte(), sum.toByte(), (sum shr 8).toByte())
        if (!step(1)) return why("The ring did not accept the update start")
        if (!step(2, announce)) return why("The ring refused the file (size or checksum)")
        val parts = (image.size + 1023) / 1024
        for (i in 0 until parts) {
            if (!currentCoroutineContext().isActive) return "Cancelled"
            onProgress("Sending part ${i + 1} of $parts")
            val part = image.copyOfRange(i * 1024, minOf(image.size, (i + 1) * 1024))
            if (!step(3, byteArrayOf((i + 1).toByte(), ((i + 1) shr 8).toByte()) + part)) return why("The ring stopped answering at part ${i + 1} of $parts; its old firmware is untouched")
        }
        if (!step(4)) return why("The ring did not confirm the complete file; its old firmware is untouched")
        onProgress("Applying…")
        if (fw.kind != FirmwareKind.STOCK) { // before "apply": the ring is another one from there on, even if the app dies now
            ctx.rememberRing(address, null, fw.version)
            val s = ctx.tapeState(address)
            ctx.setTapeState(address, (if (rescue) s else s.copy(tape = s.tape + 1, boot = 0, read = 0, acked = null, oldest = 0)).copy(unconfirmed = true))
        }
        send(5) // no answer follows: the ring restarts
        SyncLog.add(ctx, "Firmware: sent ${fw.version} (${image.size} bytes${if (fw.modified) ", modified" else ""}) to the ring")
        null
    } catch (t: Throwable) {
        "Update stopped: ${t.message ?: t::class.simpleName}"
    } finally {
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/**
 * Main to rescue: reads what the ring still holds first (installing Colmi's firmware afterwards erases it), then GO_TO_RESCUE.
 * Returns null when the ring restarts into its rescue, where it stays until a file is installed; else what went wrong.
 */
suspend fun goToRescue(ctx: Context, address: String, onProgress: (String) -> Unit): String? {
    val conn = ColmiConnection(ctx, address)
    SyncWorker.liveHrActive = true
    val log = { msg: String -> SyncLog.add(ctx, msg) }
    return try {
        onProgress("Connecting…")
        if (!conn.connect()) return "Could not connect to the ring"
        if (!conn.isMain) return "The ring does not run our main firmware: press Check ring"
        onProgress("Reading what the ring still holds…")
        try {
            readTape(ctx, address, conn, log)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // a main that cannot sync is what the rescue is for
            log("Ring log: ${e.javaClass.simpleName}: ${e.message}")
        }
        onProgress("Restarting into the rescue…")
        val r = MainRing(conn.notifyMain, log, conn::writeMain).ask(Command.GO_TO_RESCUE, "guard" to RingProtocol.RESCUE_GUARD)
            ?: return "The ring did not answer: press Check ring to see what it runs"
        if (r.status != 0) return "The ring did not go to its rescue (${RingProtocol.STATUS.getOrNull(r.status) ?: r.status})"
        ctx.rememberRing(address, null, RESCUE_FW)
        conn.disconnect()
        // the ring is in its rescue now, whatever becomes of this: the next sync posts what stays behind
        if (ctx.vmUrl.isNotBlank()) runCatching { postTapes(ctx, log) }.onFailure { if (it is CancellationException) throw it; log("Ring log: ${it.javaClass.simpleName}: ${it.message}") }
        null
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        "Stopped: ${t.message ?: t::class.simpleName}. Press Check ring to see what the ring runs"
    } finally {
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/**
 * Holds the link to a ring in its rescue until cancelled, with a battery request every 30 s: the rescue drops a phone that is silent for
 * 3 minutes, and after a power loss or crash it starts main 60 s after the last write. [onInfo] gets what each connection read.
 * Returns when the ring runs something else or does not come back.
 */
suspend fun holdRescue(ctx: Context, address: String, onInfo: (RingInfo) -> Unit) {
    SyncWorker.liveHrActive = true
    try {
        var failures = 0
        while (failures < 5) {
            val conn = ColmiConnection(ctx, address)
            try {
                if (conn.connect()) {
                    val info = ringInfo(conn)
                    onInfo(info)
                    if (!isRescue(info.firmware)) return
                    failures = 0
                    while (conn.writePacket(ColmiProtocol.batteryRequest())) delay(30_000)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SyncLog.add(ctx, "Rescue: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                conn.disconnect()
            }
            failures++
            delay(2_000)
        }
    } finally {
        SyncWorker.liveHrActive = false
    }
}

/** What the wearer was doing during a recording; written into the file name and its first line. */
val MOTION_LABELS = listOf("walk", "run", "ride", "desk", "other")

/** `circa-motion-<label>-<yyyyMMdd-HHmm>.csv` in [dir], with `-2`, `-3`… when that name is taken, so no recording is overwritten. */
fun motionFile(dir: File, label: String, time: LocalDateTime): File {
    val base = "circa-motion-$label-" + time.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
    return generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$base.csv" else "$base-$it.csv") }.first { !it.exists() }
}

/** Samples missing between the packet numbered [prev] and [p]; 0 for the first packet (prev 0) or a ring without numbers. */
fun lostSamples(prev: Int, p: ColmiProtocol.MotionPacket): Int =
    if (prev == 0 || p.seq == 0) 0
    else ((p.seq - prev + ColmiProtocol.SEQ_MAX) % ColmiProtocol.SEQ_MAX - p.samples.size).coerceAtLeast(0)

/** An R09 `A1 14` sample packet: the RY02's `A1 05` layout under another number (emu/test_r09_full.py); null for any other packet. */
fun parseR09MotionPacket(p: ByteArray): ColmiProtocol.MotionPacket? =
    if (p.size < 2 || p[0] != ColmiProtocol.CMD_RAW_STREAM || p[1] != 0x14.toByte()) null
    else ColmiProtocol.parseMotionPacket(p.copyOf().also { it[1] = 0x05 })

/**
 * Turns the ring's motion-only stream on (`A1 07`; on a ring that answers `A1 FF`, the raw stream `A1 04` instead)
 * and writes every `A1 05` motion sample to [out] as CSV, after a `# label=` line, until cancelled.
 * Any ring whose version, read in this connection, is not RY02 is an R09: our build ca0002 or later only, `A1 15` / `A1 14` / `A1 16`, no raw stream.
 * [onUpdate] gets the sample count, the latest sample, how many stock 1-a-second packets and how many double taps came in,
 * and the lost samples (null while the ring's packets are not numbered).
 * Returns null on a normal stop, else what went wrong.
 */
suspend fun recordMotion(ctx: Context, address: String, out: File, label: String, onUpdate: (Int, ColmiProtocol.MotionSample?, Int, Int, Int?) -> Unit): String? {
    val conn = ColmiConnection(ctx, address)
    var started = false
    var rawStream = false // true once the ring refused A1 07 and the A1 04 raw stream runs instead
    var r09 = false
    SyncWorker.liveHrActive = true
    return try {
        if (!conn.connect()) return "Could not connect to the ring"
        // stock R09 firmware gives A1 04 / 05 / 07 / 08 other meanings: nothing is sent before the version is read
        val fw = conn.readString(ColmiProtocol.CHAR_FIRMWARE_REV) ?: return "Could not read the ring's firmware version: try again"
        r09 = !fw.startsWith("RY02")
        if (r09 && (r09Build(fw) ?: 0) < 2) return "The ring runs $fw: this needs our R09 build ca0002 or later"
        out.parentFile?.mkdirs()
        out.bufferedWriter().use { w ->
            w.write("# label=$label\n")
            // n counts samples received (25 a second on the ring's clock); arrival is the phone's clock;
            // seq is the ring's own sample number (circa8 and later, 0 before), so a gap in it is a lost sample
            w.write("n,arrival_ms,x_mg,y_mg,z_mg,seq\n")
            conn.writePacket(if (r09) ColmiProtocol.buildPacket(byteArrayOf(ColmiProtocol.CMD_RAW_STREAM, 0x15)) else ColmiProtocol.motionOnlyStartRequest())
            started = true
            var n = 0
            var stock = 0
            var taps = 0
            var prev = 0
            var lost: Int? = null
            while (currentCoroutineContext().isActive) {
                val p = conn.notifyV1.receive()
                val packet = if (r09) parseR09MotionPacket(p) else ColmiProtocol.parseMotionPacket(p)
                if (packet == null) {
                    if (r09 && p.size >= 2 && p[0] == ColmiProtocol.CMD_RAW_STREAM && p[1] == 0xFF.toByte()) return "The ring refused the motion stream (A1 FF): is it on the charger?"
                    if (p.size >= 2 && p[0] == ColmiProtocol.CMD_RAW_STREAM && p[1] == 0xFF.toByte() && !rawStream) {
                        rawStream = true
                        conn.writePacket(ColmiProtocol.rawStreamStartRequest())
                    }
                    if (p.size >= 2 && p[0] == ColmiProtocol.CMD_RAW_STREAM && p[1].toInt() == 3) onUpdate(n, null, ++stock, taps, lost)
                    if (ColmiProtocol.parseTapPacket(p) != null) onUpdate(n, null, stock, ++taps, lost)
                    continue
                }
                val now = System.currentTimeMillis()
                val samples = packet.samples
                samples.forEachIndexed { i, s ->
                    val seq = if (packet.seq == 0) 0 else (packet.seq - (samples.size - 1 - i) + ColmiProtocol.SEQ_MAX - 1) % ColmiProtocol.SEQ_MAX + 1
                    w.write("${n++},$now,${s.x},${s.y},${s.z},$seq\n")
                }
                if (packet.seq != 0) lost = (lost ?: 0) + lostSamples(prev, packet)
                prev = packet.seq
                onUpdate(n, samples.last(), stock, taps, lost)
            }
        }
        null
    } catch (t: kotlinx.coroutines.CancellationException) {
        null // Stop pressed
    } catch (t: ClosedReceiveChannelException) {
        "Ring disconnected. Recording saved up to here." // ColmiConnection closes notifyV1 when the link drops
    } catch (t: Throwable) {
        "Recording stopped: ${t.message ?: t::class.simpleName}"
    } finally {
        if (started) runCatching {
            // NonCancellable: Stop cancels this coroutine, and a cancelled coroutine cannot suspend to send the stop command.
            withContext(NonCancellable) { withTimeoutOrNull(2_000) {
                conn.writePacket(when {
                    r09 -> ColmiProtocol.buildPacket(byteArrayOf(ColmiProtocol.CMD_RAW_STREAM, 0x16))
                    rawStream -> ColmiProtocol.rawStreamStopRequest()
                    else -> ColmiProtocol.motionOnlyStopRequest()
                })
            } }
        }
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/** `circa-light-<yyyyMMdd-HHmm>.csv` in [dir], `-2`, `-3`… when taken, as [motionFile]. */
fun lightFile(dir: File, time: LocalDateTime): File {
    val base = "circa-light-" + time.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
    return generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$base.csv" else "$base-$it.csv") }.first { !it.exists() }
}

/**
 * True when light samples that were flowing (last one at [lastSampleMs], 0 = none yet) have stopped for 1 s
 * and no restart was sent since that sample ([restarted]), so a silent ring gets one restart, not one per loop.
 */
fun lightRestartDue(now: Long, lastSampleMs: Long, restarted: Boolean): Boolean =
    lastSampleMs > 0 && !restarted && now - lastSampleMs >= 1_000

/**
 * Runs live heart rate the way Breathe does (runLiveHr's long mode: `69 01`, again after 30 s without a valid reading,
 * `69 02` at the end) so the ring measures, turns the light copy on (`A1 0A`) after each `69 01`, and writes every `A1 0C` optical sample
 * to [out] as CSV until cancelled. When samples stop for 1 s (the ring ended its measurement) it restarts at once ([lightRestartDue]).
 * [onUpdate] gets the sample count. Returns null on a normal stop, else what went wrong.
 */
suspend fun recordLight(ctx: Context, address: String, out: File, onUpdate: (Int) -> Unit): String? {
    val conn = ColmiConnection(ctx, address)
    var started = false
    var measuring = false
    SyncWorker.liveHrActive = true
    return try {
        if (!conn.connect()) return "Could not connect to the ring"
        val fw = conn.readString(ColmiProtocol.CHAR_FIRMWARE_REV) ?: return "Could not read the ring's firmware version: try again"
        if (!fw.startsWith("RY02")) return "The ring runs $fw: this recorder needs RY02 firmware"
        out.parentFile?.mkdirs()
        out.bufferedWriter().use { w ->
            // n counts samples received; arrival is the phone's clock; value is the sensor's 3 bytes, little-endian, as sent
            w.write("n,arrival_ms,value\n")
            // 69 01 first: a measurement start clears the light copy, so A1 0A sent before it gives no samples
            conn.writePacket(ColmiProtocol.liveHrStartRequest())
            measuring = true
            conn.writePacket(ColmiProtocol.lightOnRequest())
            started = true
            var lastLock = System.currentTimeMillis() // last start request or valid reading, as in runLiveHr
            var lastSample = 0L
            var restarted = false
            var n = 0
            while (currentCoroutineContext().isActive) {
                val silent = lightRestartDue(System.currentTimeMillis(), lastSample, restarted)
                // 30 s rule kept for a ring that never sends samples (not worn)
                if (silent || System.currentTimeMillis() - lastLock >= 30_000) {
                    conn.writePacket(ColmiProtocol.liveHrStartRequest())
                    conn.writePacket(ColmiProtocol.lightOnRequest()) // ca0002 turns the copy off at each measurement end
                    lastLock = System.currentTimeMillis()
                    restarted = true
                }
                // short wait so 1 s of silence is seen within about 1.2 s
                val p = withTimeoutOrNull(200) { conn.notifyV1.receive() } ?: continue
                if (ColmiProtocol.parseLiveHrPacket(p)?.let { it.error == 0 && it.bpm > 0 } == true) lastLock = System.currentTimeMillis()
                if (p.size >= 2 && p[0] == ColmiProtocol.CMD_RAW_STREAM && p[1] == 0xFF.toByte()) return "This firmware has no light samples: install the built-in patch"
                val values = ColmiProtocol.parseLightPacket(p) ?: continue
                val now = System.currentTimeMillis()
                lastSample = now
                restarted = false
                values.forEach { w.write("${n++},$now,$it\n") }
                onUpdate(n)
            }
        }
        null
    } catch (t: kotlinx.coroutines.CancellationException) {
        null // Stop pressed
    } catch (t: ClosedReceiveChannelException) {
        "Ring disconnected. Recording saved up to here."
    } catch (t: Throwable) {
        "Recording stopped: ${t.message ?: t::class.simpleName}"
    } finally {
        if (measuring) runCatching {
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { conn.writePacket(ColmiProtocol.liveHrStopRequest()) } }
        }
        if (started) runCatching {
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { conn.writePacket(ColmiProtocol.lightOffRequest()) } }
        }
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/** `circa-light-r09-<yyyyMMdd-HHmm>.csv` in [dir], `-2`, `-3`… when taken, as [motionFile]. */
fun lightR09File(dir: File, time: LocalDateTime): File {
    val base = "circa-light-r09-" + time.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
    return generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$base.csv" else "$base-$it.csv") }.first { !it.exists() }
}

/** An R09 `A1 0C` light packet: true for a head (byte 2 = 0, opens a read of the sensor's queue), false for a data packet; null for any other packet. */
fun r09LightHead(p: ByteArray): Boolean? =
    if (p.size < 16 || p[0] != ColmiProtocol.CMD_RAW_STREAM || p[1] != 0x0C.toByte()) null else p[2].toInt() == 0

/**
 * R09 light copy, our build ca0004 or later (read in this connection): live HRV `69 0A` (again every 40 s), then `A1 0A`;
 * both again at once when `A1 0C` packets stop for 1 s ([lightRestartDue]), then with every `69 0A` while none comes. Every `A1 0C` packet and `69 0A` reply goes to [out]
 * as `ms,hex`, undecoded, for 5 minutes or until cancelled; `6A 0A` and `A1 0B` on every way out.
 * [onUpdate] gets the light packets, the reads (head packets), the last beat interval in ms and the last error byte.
 */
suspend fun recordLightR09(ctx: Context, address: String, out: File, onUpdate: (Int, Int, Int, Int) -> Unit): String? {
    val conn = ColmiConnection(ctx, address)
    var measuring = false
    var copying = false
    SyncWorker.liveHrActive = true
    return try {
        if (!conn.connect()) return "Could not connect to the ring"
        val fw = conn.readString(ColmiProtocol.CHAR_FIRMWARE_REV) ?: return "Could not read the ring's firmware version: try again"
        if ((r09Build(fw) ?: 0) < 4) return "The ring runs $fw: this needs our R09 build ca0004 or later"
        out.parentFile?.mkdirs()
        out.bufferedWriter().use { w ->
            w.write("ms,hex\n")
            val start = System.currentTimeMillis()
            var lastStart = start
            measuring = true
            conn.writePacket(ColmiProtocol.buildPacket(byteArrayOf(0x69, 0x0A)))
            copying = true
            conn.writePacket(ColmiProtocol.lightOnRequest()) // after the start: a measurement start clears the copy
            var lastPacket = 0L
            var restarted = false
            var packets = 0
            var reads = 0
            var interval = 0
            var error = 0
            while (currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                if (now - start >= 300_000) break
                // a write drops the packets that wait (ColmiConnection), so the requests go out only when none waits
                val p = conn.notifyV1.tryReceive().getOrNull() ?: run {
                    if (lightRestartDue(now, lastPacket, restarted) || now - lastStart >= 40_000) { // one 69 0A lasts about 61 s
                        conn.writePacket(ColmiProtocol.buildPacket(byteArrayOf(0x69, 0x0A)))
                        // a running copy outlives the new 69 0A; one that stopped (measurement over, ring taken off) needs A1 0A again
                        if (now - lastPacket >= 1_000) conn.writePacket(ColmiProtocol.lightOnRequest())
                        lastStart = now
                        restarted = true
                    }
                    withTimeoutOrNull(200) { conn.notifyV1.receive() }
                } ?: continue
                if (p.size >= 2 && p[0] == ColmiProtocol.CMD_RAW_STREAM && p[1] == 0xFF.toByte()) return "The ring refused the light copy (A1 FF): is it on the charger?"
                val head = r09LightHead(p)
                val beat = parseBeatReply(p)
                if (head == null && beat == null) continue
                val at = System.currentTimeMillis()
                w.write("${at - start},${p.joinToString("") { "%02x".format(it) }}\n")
                if (head != null) { packets++; if (head) reads++; lastPacket = at; restarted = false }
                if (beat != null) { interval = beat.intervalMs; error = beat.error }
                onUpdate(packets, reads, interval, error)
            }
        }
        null
    } catch (t: kotlinx.coroutines.CancellationException) {
        null // Stop pressed
    } catch (t: ClosedReceiveChannelException) {
        "Ring disconnected. Recording saved up to here."
    } catch (t: Throwable) {
        "Recording stopped: ${t.message ?: t::class.simpleName}"
    } finally {
        if (measuring) runCatching {
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { conn.writePacket(ColmiProtocol.buildPacket(byteArrayOf(0x6A, 0x0A))) } }
        }
        if (copying) runCatching {
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { conn.writePacket(ColmiProtocol.lightOffRequest()) } }
        }
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/** `circa-beats-<yyyyMMdd-HHmm>.csv` in [dir], `-2`, `-3`… when taken, as [motionFile]. */
fun beatsFile(dir: File, time: LocalDateTime): File {
    val base = "circa-beats-" + time.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
    return generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$base.csv" else "$base-$it.csv") }.first { !it.exists() }
}

/** One R09 `69 0A` reply: [error] non-zero when not worn, [byte3] 0 until a run's last reply, [intervalMs] the last beat-to-beat interval. */
data class BeatReply(val error: Int, val byte3: Int, val intervalMs: Int)

/** Bytes 2, 3 and 6..7 (little-endian) of a `69 0A` reply; null for any other packet or one too short. */
fun parseBeatReply(p: ByteArray): BeatReply? =
    if (p.size < 8 || p[0] != 0x69.toByte() || p[1] != 0x0A.toByte()) null
    else BeatReply(p[2].toInt() and 0xff, p[3].toInt() and 0xff, (p[6].toInt() and 0xff) or ((p[7].toInt() and 0xff) shl 8))

/**
 * Runs the R09's live HRV measurement (`69 0A`, again every 40 s since one run ends after about 61 s) for 5 minutes or until cancelled,
 * and writes every `69 0A` reply to [out] as CSV. `6A 0A` stops it on every way out.
 * [onUpdate] gets the rows written, the last interval in ms and the last error byte. Returns null on a normal stop, else what went wrong.
 */
suspend fun recordBeats(ctx: Context, address: String, out: File, onUpdate: (Int, Int, Int) -> Unit): String? {
    val conn = ColmiConnection(ctx, address)
    var started = false
    SyncWorker.liveHrActive = true
    return try {
        if (!conn.connect()) return "Could not connect to the ring"
        out.parentFile?.mkdirs()
        out.bufferedWriter().use { w ->
            w.write("ms,byte3,interval_ms,hex\n")
            val start = System.currentTimeMillis()
            var lastStart = start
            started = true
            conn.writePacket(ColmiProtocol.buildPacket(byteArrayOf(0x69, 0x0A)))
            var rows = 0
            while (currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                if (now - start >= 300_000) break
                if (now - lastStart >= 40_000) {
                    conn.writePacket(ColmiProtocol.buildPacket(byteArrayOf(0x69, 0x0A)))
                    lastStart = now
                }
                val p = withTimeoutOrNull(1_000) { conn.notifyV1.receive() } ?: continue
                val r = parseBeatReply(p) ?: continue
                w.write("${System.currentTimeMillis() - start},${r.byte3},${r.intervalMs},${p.joinToString("") { "%02x".format(it) }}\n")
                onUpdate(++rows, r.intervalMs, r.error)
            }
        }
        null
    } catch (t: kotlinx.coroutines.CancellationException) {
        null // Stop pressed
    } catch (t: ClosedReceiveChannelException) {
        "Ring disconnected. Recording saved up to here."
    } catch (t: Throwable) {
        "Recording stopped: ${t.message ?: t::class.simpleName}"
    } finally {
        if (started) runCatching {
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { conn.writePacket(ColmiProtocol.buildPacket(byteArrayOf(0x6A, 0x0A))) } }
        }
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/** Firmware that answers `A1 10` memory reads: our builds only (stock R09 firmware gives A1 sub-commands other meanings). */
val DUMP_FIRMWARE = Regex("^(RY02_3\\.00\\.33|RT09_3\\.10\\.22)_ca\\d{4}$")

/**
 * What a dump reads, (start, length), most valuable first so a stopped dump is still useful.
 * The firmware allows ROM 0x0..0x43F4C, RAM 0x200000..0x216000, flash 0x800000..0x880000; the flash parts cover it once.
 */
val DUMP_RANGES = listOf(
    0x00000000L to 0x1000,  // ROM head
    0x00800000L to 0x3000,  // config, boot header, image table
    0x00848000L to 0x6000,  // settings storage
    0x00872000L to 0xE000,  // history, temperature, motion log
    0x00803000L to 0x23000, // system images
    0x00200000L to 0x16000, // RAM
    0x00826000L to 0x22000, // app image
    0x0084E000L to 0x24000, // update staging area
    0x00001000L to 0x42F4C, // rest of the ROM
)

/** `A1 10`: read [n] (1..12) bytes of the ring's memory at [addr]. */
fun peekRequest(addr: Long, n: Int): ByteArray =
    ColmiProtocol.buildPacket(byteArrayOf(0xA1.toByte(), 0x10) + ByteArray(4) { (addr shr (8 * it)).toByte() } + byteArrayOf(n.toByte()))

/**
 * The next `A1 10` reply with a good checksum and length [n] (or 0xFF, a refusal) on [rx]; null after [timeoutMs] or when the link
 * closed. Every other packet is skipped, a late reply to an earlier try too: each try of a chunk asks a different length.
 */
suspend fun awaitPeekReply(rx: ReceiveChannel<ByteArray>, n: Int, timeoutMs: Long): ByteArray? = withTimeoutOrNull(timeoutMs) {
    var p: ByteArray
    do p = rx.receiveCatching().getOrNull() ?: return@withTimeoutOrNull null
    while (p.size < 16 || p[0] != 0xA1.toByte() || p[1] != 0x10.toByte() || ((0..14).sumOf { p[it].toInt() and 0xff } and 0xff) != (p[15].toInt() and 0xff) ||
        (p[2].toInt() and 0xff).let { it != n && it != 0xFF })
    p
}

/**
 * Reads [len] bytes from [addr] in 12-byte `A1 10` requests, one at a time (the reply carries no address, so order is everything).
 * [ask] sends a request and returns the ring's `A1 10` reply, or null when none came (it waits and reconnects itself).
 * A chunk is asked up to 5 times, each try one byte shorter (12, 11, … 8; a short tail chunk gets fewer tries) so a late reply to an
 * earlier try cannot pass for this one's; the next chunk starts after the bytes answered. Every failed try's address goes into
 * [retries]. Returns null when all was read, else why it stopped.
 */
suspend fun readMemory(addr: Long, len: Int, retries: MutableList<Long>, ask: suspend (ByteArray) -> ByteArray?, sink: (ByteArray) -> Unit): String? {
    var done = 0
    while (done < len) {
        currentCoroutineContext().ensureActive() // Stop takes effect between chunks
        val first = minOf(12, len - done)
        val at = addr + done
        var data: ByteArray? = null
        for (n in first downTo maxOf(1, first - 4)) {
            val p = ask(peekRequest(at, n))
            if (p != null && p[2] == 0xFF.toByte()) return "The ring refused $n bytes at 0x%08X".format(at)
            if (p != null && p[2].toInt() == n) { data = p.copyOfRange(3, 3 + n); break }
            retries += at
        }
        sink(data ?: return "No answer for 0x%08X after ${minOf(5, first)} tries".format(at))
        done += data.size
    }
    return null
}

/**
 * Reads [DUMP_RANGES] through [ask] into a zip at [out]: one entry per range (`<start>.bin`, written as it completes, partial when
 * the dump stopped inside it), then `info.txt` ([header], each range's counts and retries, how it ended). The zip is closed in every
 * case, cancel included, so it always holds what was read. [onProgress] gets the part (1-based index in [DUMP_RANGES]), bytes done and the total. Returns null when complete.
 */
suspend fun dumpMemory(out: File, header: String, ask: suspend (ByteArray) -> ByteArray?, onProgress: (Int, Int, Int) -> Unit): String? {
    val total = DUMP_RANGES.sumOf { it.second }
    var done = 0
    var ending = "complete"
    val info = StringBuilder(header)
    out.parentFile?.mkdirs()
    val zip = ZipOutputStream(out.outputStream().buffered())
    try {
        for ((part, range) in DUMP_RANGES.withIndex()) {
            val (addr, len) = range
            val buf = ByteArrayOutputStream()
            val retries = mutableListOf<Long>()
            var error: String? = null
            try {
                error = readMemory(addr, len, retries, ask) { buf.write(it); done += it.size; onProgress(part + 1, done, total) }
            } finally { // also on cancel: keep what this range got
                if (buf.size() > 0) { zip.putNextEntry(ZipEntry("%08X.bin".format(addr))); buf.writeTo(zip); zip.closeEntry(); zip.flush() }
                info.append("range 0x%08X  asked %d  read %d  retries %s\n".format(addr, len, buf.size(),
                    retries.joinToString(" ") { "0x%08X".format(it) }.ifEmpty { "none" }))
            }
            if (error != null) return error.also { ending = it }
        }
        return null
    } catch (e: kotlinx.coroutines.CancellationException) {
        ending = "stopped by the user"
        throw e
    } finally { // blocking writes only, so they run on cancel too
        info.append("ended ${LocalDateTime.now()}: $ending\n")
        zip.putNextEntry(ZipEntry("info.txt")); zip.write(info.toString().toByteArray()); zip.closeEntry()
        zip.close()
    }
}

/** `circa-ringdump-<firmware>-<yyyyMMdd-HHmm>.zip` in [dir], `-2`, `-3`… when taken, as [motionFile]. */
fun dumpFile(dir: File, firmware: String, time: LocalDateTime): File {
    val base = "circa-ringdump-$firmware-" + time.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
    return generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$base.zip" else "$base-$it.zip") }.first { !it.exists() }
}

/**
 * Dumps the ring's memory ([DUMP_RANGES]) into a zip in [dir] ([dumpMemory]). Before any `A1` byte it reads the firmware string from
 * the ring and goes on only for [DUMP_FIRMWARE]; `A1 10` is the only A1 command sent. [onProgress] gets a status line.
 * Returns null when complete or stopped by the user, else what went wrong.
 */
suspend fun dumpRing(ctx: Context, address: String, dir: File, onProgress: (String) -> Unit): String? {
    var conn = ColmiConnection(ctx, address)
    var up = false
    SyncWorker.liveHrActive = true
    return try {
        onProgress("Connecting…")
        up = conn.connect()
        if (!up) return "Could not connect to the ring"
        conn.requestHighPriority()
        val info = ringInfo(conn)
        val fw = info.firmware
        if (fw == null || !DUMP_FIRMWARE.matches(fw)) return "Dump needs our firmware (RT09_3.10.22_ca0001 or later); the ring reports ${fw ?: "nothing"}"
        val app = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        val header = "app $app\nhardware ${info.hardware}\nfirmware $fw\n" +
            "battery ${info.battery?.let { "${it.level}%${if (it.charging) " charging" else ""}" } ?: "unknown"}\nstarted ${LocalDateTime.now()}\n"
        val ask: suspend (ByteArray) -> ByteArray? = { req ->
            // writePacket drops whatever notifyV1 holds before it writes, so a late reply never answers this request
            val reply = if (up && conn.writePacket(req)) awaitPeekReply(conn.notifyV1, req[6].toInt(), 2_000) else null
            if (reply == null) {
                delay(1_000)
                if (!up || conn.notifyV1.isClosedForReceive) { // link lost: a new connection, then the same chunk again
                    conn.disconnect()
                    conn = ColmiConnection(ctx, address)
                    up = conn.connect()
                    if (up) { conn.requestHighPriority(); delay(1_000) }
                }
            }
            reply
        }
        val start = System.currentTimeMillis()
        dumpMemory(dumpFile(dir, fw, LocalDateTime.now()), header, ask) { part, done, total ->
            val minutes = (total - done) * (System.currentTimeMillis() - start) / done.toLong() / 60_000
            onProgress("part %d of %d · %,d of %,d bytes · about %d min left".format(part, DUMP_RANGES.size, done, total, minutes))
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        null // Stop pressed
    } catch (t: Throwable) {
        "Dump stopped: ${t.message ?: t::class.simpleName}"
    } finally {
        conn.disconnect()
        SyncWorker.liveHrActive = false
    }
}

/** Waits for the ring to restart after an update, then reads what it reports. */
suspend fun ringAfterUpdate(ctx: Context, address: String): RingInfo? {
    delay(12_000)
    return readRingInfo(ctx, address)
}
