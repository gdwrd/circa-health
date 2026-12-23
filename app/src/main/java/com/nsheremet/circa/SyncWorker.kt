package com.nsheremet.circa

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.bluetooth.BluetoothManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.Manifest
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nsheremet.circa.ColmiProtocol.ActivitySample
import com.nsheremet.circa.ColmiProtocol.BatteryStatus
import com.nsheremet.circa.ColmiProtocol.HrSample
import com.nsheremet.circa.ColmiProtocol.HrvSample
import com.nsheremet.circa.ColmiProtocol.SLEEP_AWAKE
import com.nsheremet.circa.ColmiProtocol.SLEEP_DEEP
import com.nsheremet.circa.ColmiProtocol.SLEEP_LIGHT
import com.nsheremet.circa.ColmiProtocol.SLEEP_REM
import com.nsheremet.circa.ColmiProtocol.SleepSession
import com.nsheremet.circa.ColmiProtocol.Spo2Sample
import com.nsheremet.circa.ColmiProtocol.StressSample
import com.nsheremet.circa.Prefs.apiToken
import com.nsheremet.circa.Prefs.autoReadings
import com.nsheremet.circa.Prefs.lastAutoReadingMs
import com.nsheremet.circa.Prefs.rememberRing
import com.nsheremet.circa.Prefs.motionSeq
import com.nsheremet.circa.Prefs.setMotionSeq
import com.nsheremet.circa.Prefs.lastTempMs
import com.nsheremet.circa.ui.runLiveHr
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import com.nsheremet.circa.Prefs.batteryAlerts
import com.nsheremet.circa.Prefs.batteryWarned
import com.nsheremet.circa.Prefs.chargedTold
import com.nsheremet.circa.Prefs.lastBatteryPct
import com.nsheremet.circa.Prefs.lastCharging
import com.nsheremet.circa.Prefs.lastDeepSyncDay
import com.nsheremet.circa.Prefs.lastScreenMs
import com.nsheremet.circa.Prefs.movesRegistered
import com.nsheremet.circa.Prefs.phoneMoves
import com.nsheremet.circa.Prefs.phoneSensor
import com.nsheremet.circa.Prefs.usageAccess
import com.nsheremet.circa.Prefs.staleWarned
import com.nsheremet.circa.Prefs.syncIntervalMin
import com.nsheremet.circa.Prefs.todayJson
import com.nsheremet.circa.Prefs.todayJsonMs
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.ringAddress
import com.nsheremet.circa.Prefs.ringPicked
import com.nsheremet.circa.Prefs.ringSyncMs
import com.nsheremet.circa.Prefs.rings
import com.nsheremet.circa.Prefs.setRingSyncMs
import com.nsheremet.circa.Prefs.tapeState
import com.nsheremet.circa.Prefs.vmUrl
import com.nsheremet.circa.ui.Api
import com.nsheremet.circa.ui.reportsOff
import com.nsheremet.circa.widget.RingWidget
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.LocalDate
import java.util.Calendar
import java.util.concurrent.TimeUnit

private const val TAG = "SyncWorker"
private const val NOTIF_CHANNEL = "ring_sync"
private const val NOTIF_ID = 1

/** Why no automatic reading runs now; null = take one, "" = not due (switch off or under 30 min since the last start; not logged). */
internal fun autoReadingSkip(on: Boolean, lastMs: Long, nowMs: Long, battery: BatteryStatus?, worn: Boolean?, live: Boolean, ry02: Boolean): String? = when {
    !on || nowMs - lastMs < 30 * 60_000L -> ""
    !ry02 -> "not an RY02 firmware"
    live -> "Measure or Breathe is running"
    battery == null -> "no battery reading"
    battery.charging -> "charging"
    battery.level <= 20 -> "battery ${battery.level} %"
    worn == null -> "wear state unknown (firmware without it, or no measurement since the ring started)"
    !worn -> "ring not worn"
    else -> null
}

/** The build number of our R09 firmware (`RT09_3.10.22_caNNNN`), else null: on stock R09 firmware `A1 01` / `06` wipe calibration, so no A1 packet goes to an R09 without it. */
internal fun r09Build(fw: String?): Int? = fw?.let { Regex("RT09_3\\.10\\.22_ca(\\d{4})").matchEntire(it) }?.groupValues?.get(1)?.toInt()

/** The metric for this connection's temperature slots: our R09 build 5 on stores the measured value, stock stores an adjusted one the backend undoes. */
// shortcut: slots stored on an older build but not synced before the update go out once under the raw name, upgrade if a mixed night shows up
internal fun tempMetric(build: Int?): String = if ((build ?: 0) >= 5) "biometric_skin_temp_raw_c" else "biometric_skin_temp_c"

/** The ring order of a run: the active ring, then every other known ring in list order. */
internal fun ringOrder(active: String, known: List<String>): List<String> = listOf(active) + known.filter { it != active }

/** Worn = not charging (no battery reply counts as not charging) and the wear state says so, or, without one, a pulse in the last 30 min. */
internal fun ringWorn(battery: BatteryStatus?, worn: Boolean?, hr: List<HrSample>, nowMs: Long): Boolean =
    battery?.charging != true && (worn ?: hr.any { it.bpm > 0 && it.timestampMs > nowMs - 30 * 60_000L })

/** (active ring, still hand-picked) after [worn] was seen worn: a ring picked in Settings stays active until it is seen worn itself. */
internal fun activeAfter(active: String, picked: Boolean, worn: String): Pair<String, Boolean> = when {
    worn == active -> active to false
    picked -> active to true
    else -> worn to false
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    @SuppressLint("MissingPermission")
    override suspend fun doWork(): Result {
        val log = { msg: String -> SyncLog.add(applicationContext, msg) }
        log("Sync started")
        if (applicationContext.phoneMoves && applicationContext.movesRegistered != movesKey(applicationContext)) registerMoves(applicationContext)

        val address = applicationContext.ringAddress
        if (address.isNullOrBlank()) {
            Log.w(TAG, "No ring address configured")
            log("Skipped: no ring address in Settings")
            return Result.failure()
        }
        val vmUrl = applicationContext.vmUrl
        if (vmUrl.isBlank()) {
            Log.w(TAG, "No server URL configured")
            log("Skipped: no server URL in Settings")
            return Result.failure()
        }

        if (liveHrActive) {
            log("Skipped: ring busy with live heart rate")
            scheduleNext(applicationContext)
            return Result.success()
        }

        // Deep sync re-reads the 7 days the ring keeps: daily from 04:00 (one decision for the run), or when that ring's last good push is over 24 h old.
        // Re-sending is safe: VM dedup keeps the larger sample per series+timestamp and slot values only grow.
        val cal = Calendar.getInstance()
        val todayKey = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        val daily = todayKey != applicationContext.lastDeepSyncDay && cal.get(Calendar.HOUR_OF_DAY) >= 4

        return try {
            // Android 12+ refuses a foreground start from a delayed background run unless battery-exempt; sync anyway.
            runCatching { setForeground(buildForegroundInfo("Syncing ring…")) }
                .onFailure { if (it is CancellationException) throw it; log("Sync: no foreground") }

            // log bytes an earlier run read from a ring on our firmware and could not send; nothing to do for a stock ring
            runCatching { postTapes(applicationContext, log) }
                .onFailure { if (it is CancellationException) throw it; log("Ring log: ${it.javaClass.simpleName}: ${it.message}") }

            // The active ring first, then the others until one is worn: the worn ring becomes active unless the user picked one.
            val ctx = applicationContext
            val known = ctx.rings
            val order = ringOrder(address, known.map { it.address })
            var synced = 0
            var sent = 0
            var deep = false
            for (a in order) {
                if (order.size > 1) log("Ring: ${known.firstOrNull { it.address == a }?.name ?: a}")
                val r = syncRing(a, vmUrl, daily, log) ?: continue
                if (!r.pushed) { scheduleNext(ctx); return Result.success() }
                synced++; sent += r.sent; deep = deep || r.deep
                if (!r.worn) continue
                val active = ctx.ringAddress ?: address
                val (next, picked) = activeAfter(active, ctx.ringPicked, a)
                if (next != active) {
                    ctx.ringAddress = next
                    log("Active ring: ${known.firstOrNull { it.address == next }?.name ?: next} (worn), was ${known.firstOrNull { it.address == active }?.name ?: active}")
                }
                ctx.ringPicked = picked
                break
            }
            if (synced == 0) { scheduleNext(ctx); return Result.success() }

            // Every sync, not only after a push: the hash skips unchanged cards, and a model that just arrived gets its first run.
            // Before the notifications: the morning / weekly body is the start of the note written here.
            runCatching { writeReports(applicationContext) }.onSuccess { it?.let(log) }
                .onFailure { if (it is CancellationException) throw it; log("Reports: ${it.javaClass.simpleName}: ${it.message}") }
            runCatching { writeWeek(applicationContext) }.onSuccess { it?.let(log) }
                .onFailure { if (it is CancellationException) throw it; log("Week: ${it.javaClass.simpleName}: ${it.message}") }
            if (sent > 0) runCatching { postPending() }.onSuccess { n -> if (n > 0) log("Server: showed $n notifications") }

            // Widget snapshot (a failed push returned above); plain VM answers /today 404 (null), so the widget keeps "Open to sync".
            runCatching {
                Api.today(applicationContext)?.let {
                    applicationContext.todayJson = it.toString()
                    applicationContext.todayJsonMs = System.currentTimeMillis()
                }
                RingWidget().updateAll(applicationContext)
            }.onFailure { log("Widget: ${it.javaClass.simpleName}: ${it.message}") }

            applicationContext.lastSyncMs = System.currentTimeMillis()
            applicationContext.staleWarned = false
            if (deep) applicationContext.lastDeepSyncDay = todayKey
            Log.i(TAG, "Sync complete, pushed $sent samples")
            scheduleNext(applicationContext)
            Result.success()

        } catch (e: Exception) {
            if (e is CancellationException) throw e // a REPLACE enqueue cancelled this run; rescheduling would replace the new request
            log("Sync error: ${e.javaClass.simpleName}: ${e.message}")
            scheduleNext(applicationContext)
            Result.success()
        } finally {
            runCatching { warnIfStale() } // every attempt incl. "could not connect", which is the case it exists for
        }
    }

    private class RingSync(val worn: Boolean, val sent: Int, val deep: Boolean, val pushed: Boolean)

    /** One ring's part of a run; null = it did not connect or failed mid-way (logged), so the run goes on to the next ring. */
    @SuppressLint("MissingPermission")
    private suspend fun syncRing(address: String, vmUrl: String, daily: Boolean, log: (String) -> Unit): RingSync? {
        val now = System.currentTimeMillis()
        val lastOk = applicationContext.ringSyncMs(address)
        val stale = lastOk == 0L || now - lastOk > 24 * 3_600_000L
        val deep = stale || daily
        if (stale) log(if (lastOk == 0L) "Deep sync (no push yet)" else "Deep sync (last push ${(now - lastOk) / 3_600_000} h ago)")
        else if (deep) log("Deep sync (daily)")
        val days = if (deep) 6 else 1
        val hrN = IntArray(days + 1); val hrvN = IntArray(days + 1); val actN = IntArray(days + 1); val stressN = IntArray(days + 1)

        val conn = ColmiConnection(applicationContext, address)
        return try {
            val connected = conn.connect()
            if (!connected) {
                Log.w(TAG, "Could not connect to ring")
                log("Ring: could not connect")
                return null
            }
            if (conn.isMain) return syncMain(conn, address, vmUrl, log)

            // ── Battery ───────────────────────────────────────────────────
            conn.writePacket(ColmiProtocol.batteryRequest())
            val battery = collectBattery(conn)
            if (battery != null) onBattery(battery)

            // ── Clock ─────────────────────────────────────────────────────
            // A ring that lost power (or a new one) dates every sample wrong; a missing reply never fails the sync.
            conn.writePacket(ColmiProtocol.setTimeRequest())
            val clock = withTimeoutOrNull(5_000) {
                var p: ByteArray
                do p = conn.notifyV1.receive() while (p.isEmpty() || p[0] != ColmiProtocol.CMD_SET_DATE_TIME)
                p
            }
            log(if (clock != null) "Ring: clock set" else "Ring: clock set, no reply")

            // ── Hardware / firmware version ───────────────────────────────
            // Tells the ring variants apart (R02_V3.0, RY02_V3.0, RT02R_V3.1 ...); logged once per ring per app start.
            // Read every sync: the A1 commands exist only in our firmware (RY02, R09 ca000N); an unread string counts as neither.
            val fw = conn.readString(ColmiProtocol.CHAR_FIRMWARE_REV)
            val ry02 = fw?.startsWith("RY02") == true
            val r09 = fw?.take(4)?.endsWith("09") == true   // RT09, RY09: the skin-temperature ring
            val build = r09Build(fw)                          // from this connection's read only, never a stored version
            val hasWear = ry02 || (build ?: 0) >= 4
            val hasMotion = ry02 || (build ?: 0) >= 3
            val bleName = runCatching { applicationContext.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address.uppercase()).name }.getOrNull()
            applicationContext.rememberRing(address, bleName, fw)
            if (isRescue(fw) || fw == null && bleName == RESCUE_NAME) {
                log("Ring: it is in its rescue and records nothing: install a firmware file in Ring lab")
                return null
            }
            if (ringVersionLogged != address) {
                val hw = conn.readString(ColmiProtocol.CHAR_HARDWARE_REV)
                if (hw != null || fw != null) {
                    ringVersionLogged = address
                    log("Ring: hardware ${hw ?: "unknown"}, firmware ${fw ?: "unknown"}")
                }
            }

            // ── HR log interval ───────────────────────────────────────────
            // The ring ships logging one reading per 15 min; the backend's workout detection needs one per 5 min.
            conn.writePacket(ColmiProtocol.hrLogSettingsRequest())
            val hrLog = withTimeoutOrNull(5_000) {
                var p: ByteArray
                do p = conn.notifyV1.receive() while (p.size < 4 || p[0] != ColmiProtocol.CMD_HR_LOG_SETTINGS || p[1].toInt() != 1)
                p
            }
            if (hrLog != null && (hrLog[2].toInt() != 1 || hrLog[3].toInt() != 5)) {
                conn.writePacket(ColmiProtocol.hrLogEvery5MinRequest())
                log("Ring: heart rate log set to every 5 min (was ${if (hrLog[2].toInt() == 1) "every ${hrLog[3].toInt() and 0xff} min" else "off"})")
            }

            // ── Automatic logging 2C / 36 / 38 (SpO2 / stress / HRV, which is which unverified) ──
            // The R09 shipped with all three off; the R02 reports them on (no write).
            val noReply = mutableListOf<String>()
            for (op in listOf<Byte>(0x2C, 0x36, 0x38)) {
                conn.writePacket(ColmiProtocol.autoLogRequest(op))
                val r = withTimeoutOrNull(5_000) {
                    var p: ByteArray
                    do p = conn.notifyV1.receive() while (p.size < 3 || p[0] != op || p[1].toInt() != 1)
                    p
                }
                if (r == null) noReply += "%02X".format(op)
                else if (r[2].toInt() != 1) {
                    conn.writePacket(ColmiProtocol.autoLogOnRequest(op, r.getOrElse(3) { 0 }))
                    log("Ring: automatic logging %02X switched on (was %d)".format(op, r[2].toInt() and 0xff))
                }
            }
            if (noReply.isNotEmpty()) log("Ring: no reply to logging setting ${noReply.joinToString("/")}")

            // ── Skin temperature logging (R09) ────────────────────────────
            if (r09) {
                conn.writePacket(ColmiProtocol.tempLogRequest())
                val t = withTimeoutOrNull(5_000) {
                    var p: ByteArray
                    do p = conn.notifyV1.receive() while (p.size < 4 || p[0] != 0x3A.toByte() || p[1].toInt() != 3 || p[2].toInt() != 1)
                    p
                }
                if (t == null) log("Ring: no reply to temperature setting")
                else if (t[3].toInt() != 1) {
                    conn.writePacket(ColmiProtocol.tempLogOnRequest())
                    log("Ring: temperature logging switched on (was ${t[3].toInt() and 0xff})")
                }
            }

            // ── Heart rate — today + yesterday (deep: 7 days) ─────────────
            val hrSamples = mutableListOf<HrSample>()
            for (daysBack in 0..days) {
                val day = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_MONTH, -daysBack)
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                conn.writePacket(ColmiProtocol.hrRequest(day))
                val got = collectHr(conn, day)
                hrN[daysBack] = got.size
                hrSamples += got
            }

            // ── HRV — today + yesterday (deep: 7 days) ────────────────────
            val hrvSamples = mutableListOf<HrvSample>()
            for (daysAgo in 0..days) {
                val day = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_MONTH, -daysAgo)
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                conn.writePacket(ColmiProtocol.hrvRequest(daysAgo))
                val got = collectHrv(conn, day)
                hrvN[daysAgo] = got.size
                hrvSamples += got
            }

            // ── Activity (steps/calories/distance) — today + yesterday (deep: 7 days)
            val activitySamples = mutableListOf<ActivitySample>()
            for (daysAgo in 0..days) {
                conn.writePacket(ColmiProtocol.activityRequest(daysAgo))
                val got = collectActivity(conn)
                actN[daysAgo] = got.size
                activitySamples += got
            }

            // ── Stress — today (deep: days 1..6 too, if the ring honours the offset) ──
            val today = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            conn.writePacket(ColmiProtocol.stressRequest())
            val stressSamples = collectStress(conn, today).toMutableList()
            stressN[0] = stressSamples.size
            if (deep) {
                val todayLevels = stressSamples.map { it.level }
                for (daysAgo in 1..days) {
                    val day = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -daysAgo) }
                    conn.writePacket(ColmiProtocol.stressRequest(daysAgo))
                    val got = collectStress(conn, day)
                    // Same values as today's reply = the ring ignored the offset; keeping them would copy today onto d-N.
                    if (got.isNotEmpty() && got.map { it.level } == todayLevels) {
                        log("Deep sync: stress d-$daysAgo echoes today (${got.size})")
                    } else {
                        stressN[daysAgo] = got.size
                        stressSamples += got
                    }
                }
                for (d in 0..days) log("Deep sync: d-$d hr ${hrN[d]} · hrv ${hrvN[d]} · act ${actN[d]} · stress ${stressN[d]}")
            }

            // ── SpO2 ──────────────────────────────────────────────────────
            conn.writeCommand(ColmiProtocol.spo2Request())
            val spo2Samples = collectSpo2(conn)

            // ── Sleep ─────────────────────────────────────────────────────
            conn.writeCommand(ColmiProtocol.sleepRequest())
            val sleepSessions = collectSleep(conn)

            // ── Wear state (patched firmware; older firmware answers A1 FF, no answer is the same) ──
            if (hasWear) conn.writePacket(ColmiProtocol.wearRequest())
            val wear = if (!hasWear) null else withTimeoutOrNull(3_000) {
                var p: ByteArray
                do p = conn.notifyV1.receive() while (p.size < 2 || p[0] != ColmiProtocol.CMD_RAW_STREAM || (p[1] != 0x0F.toByte() && p[1] != 0xFF.toByte()))
                ColmiProtocol.parseWearPacket(p)
            }
            log(when {
                !hasWear -> "Ring: no wear state (${if (r09) "R09 needs our build ca0004 or later" else "not an RY02 firmware"})"
                wear == null -> "Ring: no wear state (firmware without it)"
                wear.worn == null -> "Ring: wear state unknown (no measurement since the ring started)"
                else -> "Ring: ${if (wear.worn) "worn" else "not worn"} since ${wear.sinceMs?.let { java.util.Date(it) } ?: "unknown time"}"
            })

            // ── Motion log (patched firmware ca0008; older firmware answers A1 FF, no answer is the same) ──
            if (hasMotion) conn.writePacket(ColmiProtocol.motionInfoRequest())
            val motionInfo = if (!hasMotion) null else withTimeoutOrNull(3_000) {
                var p: ByteArray
                do p = conn.notifyV1.receive() while (p.size < 2 || p[0] != ColmiProtocol.CMD_RAW_STREAM || (p[1] != 0x0E.toByte() && p[1] != 0xFF.toByte()))
                ColmiProtocol.parseMotionInfo(p)
            }
            val motion = mutableListOf<Pair<Long, Int>>()   // (minute ms, record)
            var motionSeq: Long? = null                      // the new watermark, saved after the push
            if (!hasMotion) log("Ring: no motion log (${if (r09) "R09 needs our build ca0003 or later" else "not an RY02 firmware"})")
            else if (motionInfo == null) log("Ring: no motion log (firmware without it)")
            else {
                suspend fun nextMotion(): ByteArray? = withTimeoutOrNull(3_000) {
                    var p: ByteArray
                    do p = conn.notifyV1.receive() while (p.size < 16 || p[0] != ColmiProtocol.CMD_RAW_STREAM || p[1] != 0x0D.toByte())
                    p
                }
                var w = applicationContext.motionSeq(address, ry02)
                if (motionInfo.next < w) w = motionInfo.oldest   // area wiped or another ring
                var busy = 0
                var pages = 0
                var done = false
                while (pages < 48) {   // the whole area at most; the rest comes next sync
                    conn.writePacket(ColmiProtocol.motionLogRequest(w))
                    val p = nextMotion() ?: break
                    if (ColmiProtocol.isMotionBusy(p)) { if (++busy > 5) break; delay(200); continue }
                    val head = ColmiProtocol.parseMotionHead(p) ?: break
                    if (head.n == 0) { done = true; break }
                    val recs = mutableListOf<Int>()
                    while (recs.size < head.n) recs += ColmiProtocol.parseMotionRecords(nextMotion() ?: break) ?: break
                    if (recs.size < head.n) break   // a packet lost: this page again next sync
                    recs.forEachIndexed { j, r -> motion += ColmiProtocol.ringClockMs(head.t + 60L * j) to r }
                    w = head.seq + head.n
                    pages++
                }
                motionSeq = w
                log("Ring: motion log ${motion.size} minutes, next ${motionInfo.next}${if (done) "" else ", more next sync"}" +
                    if (motionInfo.state == 1) ", logging stopped (foreign data in its area)" else "")
            }

            // ── Skin temperature (R09), last of the history reads ─────────
            val tempSamples = if (!r09) emptyList() else {
                conn.writeCommand(ColmiProtocol.temperatureRequest())
                // The R09 answers with one complete reply per day held, yesterday first: take replies until 1.5 s pass without a new one.
                val replies = mutableListOf<ByteArray>()
                while (replies.size < 8) replies += collectBigData(conn, ColmiProtocol.BIG_DATA_TYPE_TEMP, "temperature", if (replies.isEmpty()) 20_000 else 1_500) ?: break
                val parsed = replies.map { ColmiProtocol.parseTemperaturePacket(it, today) }
                val bad = parsed.indexOf(null)
                if (bad < 0) parsed.flatMap { it!! } else {
                    log("Ring: temperature layout not understood, payload " + replies[bad].drop(6).take(16).joinToString(" ") { "%02x".format(it) })
                    emptyList()
                }
            }
            // Finished slots newer than the watermark: a slot pushed once is never re-sent.
            val lastTemp = applicationContext.lastTempMs
            val temps = tempSamples.filter { it.timestampMs > lastTemp && it.timestampMs + 1_800_000 <= System.currentTimeMillis() }

            log(
                "Ring: read ${hrSamples.size} HR, ${hrvSamples.size} HRV, ${activitySamples.size} activity, " +
                    "${stressSamples.size} stress, ${spo2Samples.size} SpO2, ${sleepSessions.size} sleep sessions" +
                    (if (r09) ", ${tempSamples.size} temp" else "") +
                    (battery?.let { ", battery ${it.level}%" } ?: "")
            )

            // ── Compute + push metrics ────────────────────────────────────
            val metrics = buildMetrics(
                battery, hrSamples, hrvSamples,
                activitySamples, stressSamples, spo2Samples, sleepSessions, wear, motion, temps, tempMetric(build)
            )

            val ctx = applicationContext
            val sent = pushStored(metrics, vmUrl, log) ?: return RingSync(worn = false, sent = 0, deep = deep, pushed = false)
            motionSeq?.let { ctx.setMotionSeq(address, it) }
            temps.maxOfOrNull { it.timestampMs }?.let { ctx.lastTempMs = it }
            // ── Automatic pulse reading (ST3): after the push, so a failed reading never costs the sync's data ──
            when (val skip = autoReadingSkip(ctx.autoReadings, ctx.lastAutoReadingMs, System.currentTimeMillis(), battery, wear?.worn, liveHrActive, ry02)) {
                null -> autoReading(conn, address)
                "" -> {}
                else -> log("Stress reading: skipped, $skip")
            }
            ctx.setRingSyncMs(address, System.currentTimeMillis())
            RingSync(ringWorn(battery, wear?.worn, hrSamples, System.currentTimeMillis()), sent, deep, pushed = true)
        } catch (e: Exception) {
            if (e is CancellationException) throw e // a REPLACE enqueue cancelled this run; rescheduling would replace the new request
            log("Sync error: ${e.javaClass.simpleName}: ${e.message}")
            null
        } finally {
            conn.disconnect()
        }
    }

    /** Stores [metrics] and the phone's own rows, then sends every unsent row; how many went, null when a push failed (logged). */
    private fun pushStored(metrics: List<Metric>, vmUrl: String, log: (String) -> Unit): Int? {
        // Everything read is kept on the phone; every unsent row goes out, so a failed push is retried with no age limit.
        val store = SampleStore.get(applicationContext)
        val ctx = applicationContext
        val now = System.currentTimeMillis()
        val phone = ctx.phoneSensor && ctx.usageAccess
        val screen = if (phone) screenMetrics(ctx, if (ctx.lastScreenMs == 0L) now - 7 * 86_400_000L else ctx.lastScreenMs, now) else emptyList()
        // shortcut: stamped at the hour and the larger value wins inside it, so an alarm moved earlier within the same hour is ignored until the next hour, upgrade if that bites
        val alarm = (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock?.triggerTime
        val alarmRows = if (phone && alarm != null) listOf(Metric("phone_next_alarm", mapOf("device" to "colmi_r02"), alarm / 1000.0, now - now % 3_600_000L)) else emptyList()
        store.add(metrics + screen + alarmRows)
        if (phone) ctx.lastScreenMs = screen.maxOfOrNull { it.timestampMs } ?: now
        val pusher = MetricsPusher(vmUrl, applicationContext.apiToken)
        var sent = 0
        while (true) {
            val chunk = store.unsent(5000)
            if (chunk.isEmpty()) break
            if (!pusher.push(chunk)) {
                log("Server: push FAILED for ${chunk.size} samples to $vmUrl (${pusher.lastResult}), ${store.stats().third} waiting")
                return null
            }
            store.markSent(chunk)
            sent += chunk.size
        }
        if (sent == 0) {
            Log.i(TAG, "No new metrics to push")
            log("Server: nothing new to push")
        } else {
            log("Server: pushed $sent samples to $vmUrl (${pusher.lastResult})")
        }
        return sent
    }

    /**
     * A ring on our own main firmware ([MainRing]): its log goes to the server as it is, which makes the samples from it.
     * An exception (link lost, no answer) is syncRing's: what was read stays on disk and the next run sends it.
     */
    private suspend fun syncMain(conn: ColmiConnection, address: String, vmUrl: String, log: (String) -> Unit): RingSync? {
        val ctx = applicationContext
        ctx.rememberRing(address, MAIN_NAME, ctx.rings.firstOrNull { it.address == address }?.firmware?.takeIf(::isMainFw) ?: MAIN_FW)
        val r = readTape(ctx, address, conn, log)
        ctx.rememberRing(address, MAIN_NAME, mainVersion(r.hello))
        if (r.status == null) {
            conn.disconnect()
            val version = r.hello.getValue("protocol")
            val what = if (version > RingProtocol.VERSION) "Update the app" else "Update the ring's firmware in Ring lab"
            log("Ring: it speaks protocol $version, this app ${RingProtocol.VERSION}. $what")
            if (!protocolTold && canNotify()) { post(7, "Ring and app do not match", "$what: the ring keeps about a day of data."); protocolTold = true }
            return null
        }
        val battery = mainBattery(r.status)
        if (battery != null) onBattery(battery)
        log("Ring: our firmware build ${r.hello["build"]}, read ${r.bytes} bytes of its log" +
            (battery?.let { ", battery ${it.level}%" } ?: "") + (mainState(r.status)?.let { ", $it" } ?: ""))
        // on the open link, so the ring hears at once what the server holds; it hangs up by itself after 10 s
        val taped = MainRing(conn.notifyMain, log, conn::writeMain).postThenAck({ ctx.tapeState(address).acked }) { postTapes(ctx, log) }
        conn.disconnect()
        val sent = pushStored(emptyList(), vmUrl, log) // the phone's own rows and what waited from a stock ring
        if (!taped || sent == null) return RingSync(worn = false, sent = sent ?: 0, deep = false, pushed = false)
        ctx.setRingSyncMs(address, System.currentTimeMillis())
        // + 1: the log itself, so the run fetches the server's notifications
        return RingSync(ringWorn(battery, r.status["worn"] == 1L, emptyList(), System.currentTimeMillis()), sent + 1, deep = false, pushed = true)
    }

    /** 75 s of light on the sync's connection through runLiveHr (its stop sequence, gate and push); ends after 10 s without an `A1 0C`. */
    private suspend fun autoReading(conn: ColmiConnection, address: String) = coroutineScope {
        val ctx = applicationContext
        ctx.lastAutoReadingMs = System.currentTimeMillis()
        val packets = AtomicInteger(); val samples = AtomicInteger()
        val job = launch {
            runLiveHr(ctx, address, durationMs = 75_000, stopWhenStable = false, shared = conn,
                onLight = { packets.incrementAndGet(); samples.addAndGet(it.size) }) {}
        }
        delay(10_000)
        if (packets.get() == 0) { job.cancel(); SyncLog.add(ctx, "Stress reading: skipped, no light samples in 10 s (firmware without the light copy)") }
        job.join()
        // runLiveHr logs "gate failed" or "pulse ... pushed" only when it kept a sample
        if (packets.get() > 0 && samples.get() == 0) SyncLog.add(ctx, "Stress reading: ${packets.get()} light packets, all saturated, nothing sent")
    }

    // ── Collection helpers ─────────────────────────────────────────────────

    private suspend fun collectBattery(conn: ColmiConnection): BatteryStatus? {
        return withTimeoutOrNull(10_000) {
            while (true) {
                val pkt = conn.notifyV1.receive()
                if (pkt.size >= 3 && pkt[0] == ColmiProtocol.CMD_BATTERY) {
                    return@withTimeoutOrNull ColmiProtocol.parseBatteryPacket(pkt)
                }
            }
            @Suppress("UNREACHABLE_CODE") null
        }
    }

    private suspend fun collectHr(conn: ColmiConnection, day: Calendar): List<HrSample> {
        val samples = mutableListOf<HrSample>()
        var totalPackets = -1
        withTimeoutOrNull(15_000) {
            while (true) {
                val pkt = conn.notifyV1.receive()
                if (pkt.isEmpty() || pkt[0] != ColmiProtocol.CMD_SYNC_HEART_RATE) continue
                val nr = pkt[1].toInt() and 0xff
                if (nr == 0xff) break
                if (nr == 0) { totalPackets = pkt[2].toInt() and 0xff; continue }
                val parsed = ColmiProtocol.parseHrPacket(pkt, day) ?: continue
                samples += parsed
                if (totalPackets > 0 && nr == totalPackets - 1) break
            }
        }
        return samples
    }

    private suspend fun collectHrv(conn: ColmiConnection, day: Calendar): List<HrvSample> {
        val samples = mutableListOf<HrvSample>()
        withTimeoutOrNull(15_000) {
            while (true) {
                val pkt = conn.notifyV1.receive()
                if (pkt.isEmpty() || pkt[0] != ColmiProtocol.CMD_SYNC_HRV) continue
                val nr = pkt[1].toInt() and 0xff
                if (nr == 0xff) break
                if (nr == 0) continue
                val parsed = ColmiProtocol.parseHrvPacket(pkt, day) ?: continue
                samples += parsed
                if (nr == 4) break
            }
        }
        return samples
    }

    private suspend fun collectActivity(conn: ColmiConnection): List<ActivitySample> {
        val samples = mutableListOf<ActivitySample>()
        withTimeoutOrNull(20_000) {
            while (true) {
                val pkt = conn.notifyV1.receive()
                if (pkt.isEmpty() || pkt[0] != ColmiProtocol.CMD_SYNC_ACTIVITY) continue
                val nr = pkt[1].toInt() and 0xff
                if (nr == 0xff) break  // empty history
                if (nr == 0xf0) continue  // initial/header packet
                val parsed = ColmiProtocol.parseActivityPacket(pkt)
                if (parsed != null) samples += parsed
                if (pkt.size > 6) {
                    val current = pkt[5].toInt() and 0xff
                    val total   = pkt[6].toInt() and 0xff
                    if (total > 0 && current == total - 1) break
                }
            }
        }
        return samples
    }

    private suspend fun collectStress(conn: ColmiConnection, today: Calendar): List<StressSample> {
        val samples = mutableListOf<StressSample>()
        withTimeoutOrNull(15_000) {
            while (true) {
                val pkt = conn.notifyV1.receive()
                if (pkt.isEmpty() || pkt[0] != ColmiProtocol.CMD_SYNC_STRESS) continue
                val nr = pkt[1].toInt() and 0xff
                if (nr == 0xff) break
                if (nr == 0) continue
                samples += ColmiProtocol.parseStressPacket(pkt, today)
                if (nr == 4) break
            }
        }
        return samples
    }

    private suspend fun collectSpo2(conn: ColmiConnection): List<Spo2Sample> =
        collectBigData(conn, ColmiProtocol.BIG_DATA_TYPE_SPO2, "SpO2")?.let(ColmiProtocol::parseSpo2Packet) ?: emptyList()

    /**
     * Big-data V2 replies (sleep, SpO2) are longer than one BLE notification (20 bytes at the default MTU):
     * a 6-byte header carrying the payload length at bytes 2..3, then the payload split over several
     * notifications. Reassemble them; parsing only the first notification truncated the night after 3 stages.
     */
    // [headerMs]: how long to wait for a header packet; a reply once started has the 20 s.
    private suspend fun collectBigData(conn: ColmiConnection, type: Byte, what: String, headerMs: Long = 20_000): ByteArray? {
        var buf: ByteArray? = null
        var need = Int.MAX_VALUE
        withTimeoutOrNull(20_000) {
            while ((buf?.size ?: 0) < need) {
                val pkt = (if (buf == null) withTimeoutOrNull(headerMs) { conn.notifyV2.receive() } else conn.notifyV2.receive()) ?: break
                val b = buf
                if (b == null) {
                    if (pkt.size < 6 || pkt[0] != ColmiProtocol.CMD_BIG_DATA_V2 || pkt[1] != type) continue
                    need = 6 + ((pkt[2].toInt() and 0xff) or ((pkt[3].toInt() and 0xff) shl 8))
                    buf = pkt
                } else {
                    buf = b + pkt
                }
            }
        }
        val b = buf ?: return null
        if (b.size < need) SyncLog.add(applicationContext, "Ring: $what reply incomplete (${b.size}/$need bytes), parsing what arrived")
        return b.copyOf(minOf(b.size, need))
    }

    private suspend fun collectSleep(conn: ColmiConnection): List<SleepSession> =
        collectBigData(conn, ColmiProtocol.BIG_DATA_TYPE_SLEEP, "sleep")?.let(ColmiProtocol::parseSleepPacket) ?: emptyList()

    // ── Metric computation ─────────────────────────────────────────────────

    /** Phone screen on/off moments (1.0 / 0.0); only times, never app names. */
    private fun screenMetrics(ctx: Context, from: Long, to: Long): List<Metric> {
        val labels = mapOf("device" to "colmi_r02")
        val ev = (ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(from, to)
        val e = UsageEvents.Event()
        val out = mutableListOf<Metric>()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.SCREEN_INTERACTIVE) out += Metric("biometric_screen_on", labels, 1.0, e.timeStamp)
            else if (e.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE) out += Metric("biometric_screen_on", labels, 0.0, e.timeStamp)
        }
        return out
    }

    private fun buildMetrics(
        battery: BatteryStatus?,
        hrSamples: List<HrSample>,
        hrvSamples: List<HrvSample>,
        activitySamples: List<ActivitySample>,
        stressSamples: List<StressSample>,
        spo2Samples: List<Spo2Sample>,
        sessions: List<SleepSession>,
        wear: ColmiProtocol.WearState?,
        motion: List<Pair<Long, Int>>,
        temps: List<ColmiProtocol.TempSample>,
        tempName: String
    ): List<Metric> {
        val metrics = mutableListOf<Metric>()
        val labels  = mapOf("device" to "colmi_r02")
        val nowMs   = System.currentTimeMillis()

        // No watermarks for slot data or sleep: everything the ring holds is re-sent and VM dedup keeps the larger sample.

        // ── Battery (always push — instantaneous reading) ─────────────────
        if (battery != null) {
            metrics += Metric("ring_battery_pct",  labels, battery.level.toDouble(), nowMs)
            metrics += Metric("ring_charging",     labels, if (battery.charging) 1.0 else 0.0, nowMs)
        }

        // ── Wear: the state at the minute it last changed; the same sample each sync until it changes again ──
        if (wear?.worn != null && wear.sinceMs != null) {
            metrics += Metric("ring_worn", labels, if (wear.worn) 1.0 else 0.0, wear.sinceMs)
        }

        // ── Motion log: one record a minute (docs/FIRMWARE.md § Motion log); the backend labels the minutes ──
        for ((ms, r) in motion) {
            val m = ColmiProtocol.parseMotionRecord(r)
            metrics += Metric("motion_level",   labels, m.levelMg.toDouble(), ms)
            metrics += Metric("motion_jerk",    labels, m.jerkMg.toDouble(),  ms)
            metrics += Metric("motion_still",   labels, m.still.toDouble(),   ms)
            metrics += Metric("motion_sampled", labels, m.sampled.toDouble(), ms)
            if (m.pose <= 5) metrics += Metric("motion_pose", labels, m.pose.toDouble(), ms)
        }

        // ── Heart rate: raw 5-min samples (ring's native granularity) ─────
        // Aggregations like RHR (overnight min) are computed in PromQL / the backend.
        for (s in hrSamples.filter { it.bpm > 0 }) {
            metrics += Metric("biometric_hr_bpm", labels, s.bpm.toDouble(), s.timestampMs)
        }

        // ── HRV: raw 30-min samples (ring's native granularity) ───────────
        for (s in hrvSamples.filter { it.valueMs > 0 }) {
            metrics += Metric("biometric_hrv_rmssd", labels, s.valueMs.toDouble(), s.timestampMs)
        }

        // ── Activity: steps/calories/distance per hourly slot ─────────────
        for (s in activitySamples) {
            metrics += Metric("biometric_steps",            labels, s.steps.toDouble(),          s.timestampMs)
            metrics += Metric("biometric_calories",         labels, s.calories.toDouble(),        s.timestampMs)
            metrics += Metric("biometric_distance_meters",  labels, s.distanceMeters.toDouble(),  s.timestampMs)
        }

        // ── Stress: level per 30-min slot ────────────────────────────────
        for (s in stressSamples) {
            metrics += Metric("biometric_stress", labels, s.level.toDouble(), s.timestampMs)
        }

        // ── SpO2: hourly average + minimum ────────────────────────────────
        for (s in spo2Samples) {
            // Finished hours only: the backend keeps the larger value per timestamp, so a part-hour's higher value would stick.
            if (s.timestampMs + 3_600_000 > nowMs) continue
            metrics += Metric("biometric_spo2_pct", labels, s.pct.toDouble(), s.timestampMs)
            metrics += Metric("biometric_spo2_min_pct", labels, s.min.toDouble(), s.timestampMs)
        }

        // ── Skin temperature: 30-min slots (R09), already past the watermark ──
        for (s in temps) {
            metrics += Metric(tempName, labels, s.celsius, s.timestampMs)
        }

        // ── Sleep: total + stage breakdown for every session the ring holds ──
        // No watermark: a reply cut off by the timeout loses stages, and only a re-send on a later sync completes the night.
        for (s in sessions.filter { it.durationMinutes > 0 }) {
            metrics += Metric("biometric_sleep_total_min", labels, s.durationMinutes.toDouble(), s.startMs)

            val deepMin  = s.stages.filter { it.stage == SLEEP_DEEP  }.sumOf { it.durationMinutes }
            val remMin   = s.stages.filter { it.stage == SLEEP_REM   }.sumOf { it.durationMinutes }
            val lightMin = s.stages.filter { it.stage == SLEEP_LIGHT }.sumOf { it.durationMinutes }
            if (deepMin  > 0) metrics += Metric("biometric_sleep_deep_min",  labels, deepMin.toDouble(),  s.startMs)
            if (remMin   > 0) metrics += Metric("biometric_sleep_rem_min",   labels, remMin.toDouble(),   s.startMs)
            if (lightMin > 0) metrics += Metric("biometric_sleep_light_min", labels, lightMin.toDouble(), s.startMs)

            val awakeMin = s.stages.filter { it.stage == SLEEP_AWAKE }.sumOf { it.durationMinutes }
            metrics += Metric("biometric_sleep_awake_min", labels, awakeMin.toDouble(), s.startMs)
            metrics += Metric("biometric_sleep_end_ts", labels, s.endMs / 1000.0, s.startMs)
            for (seg in s.stages) {
                val v = when (seg.stage) { SLEEP_LIGHT -> 1.0; SLEEP_DEEP -> 2.0; SLEEP_REM -> 3.0; SLEEP_AWAKE -> 4.0; else -> continue }
                metrics += Metric("biometric_sleep_stage", labels, v, seg.startMs)
            }
            // No end marker: a sync during the night would leave one inside the session. biometric_sleep_end_ts ends the stages.
        }

        return metrics
    }

    // ── Backend notifications ──────────────────────────────────────────────

    /** Silent no-op without a backend (404 -> null). Unposted (no permission) stay pending. */
    @SuppressLint("MissingPermission")
    private suspend fun postPending(): Int {
        val ctx = applicationContext
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return 0
        val pending = Api.notifications(ctx) as? JsonArray ?: return 0
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("health", "Health", NotificationManager.IMPORTANCE_DEFAULT))
        var shown = 0
        for (n in pending) {
            val o = n.jsonObject
            val id = o["id"]!!.jsonPrimitive.int
            if (!Api.ack(ctx, id)) continue // ack first: a failed ack would re-alert on every sync
            val intent = Intent(ctx, MainActivity::class.java)
            val extra = o["extra"] as? JsonObject
            extra?.forEach { (k, v) -> intent.putExtra(k, v.jsonPrimitive.content) }
            if (o["kind"]?.jsonPrimitive?.content == "experiment") intent.putExtra("open", "insights") // the backend still sends "today"
            // request code = id: each notification keeps its own extras
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(ctx, id, intent, flags)
            // morning: the first two sentences of today's written note instead of the backend's line, when there is one
            // weekly: the same from the last week's overview in weeks.json (written by writeWeek just before postPending);
            // blank (Regenerate rewriting it) keeps the backend's line
            // evening: the wind-down update is written now; no entry (null, nothing new) keeps the backend's line
            val week = o["kind"]?.jsonPrimitive?.content == "weekly"
            val note = if (reportsOff(ctx)) null else when (o["kind"]?.jsonPrimitive?.content) {
                "morning" -> "today"; "weekly" -> "week_overview"
                "evening" -> runCatching { writeUpdate(ctx, evening = true) }.getOrNull()
                    ?.takeIf { it["nothing_new"]?.jsonPrimitive?.content != "true" }?.get("at")?.jsonPrimitive?.content?.let { "update-$it" }
                else -> null }
                ?.let { k -> runCatching {
                    val (file, day) = if (week) "weeks.json" to lastWeekStart(LocalDate.now()) else "reports.json" to LocalDate.now()
                    ((Json.parseToJsonElement(File(ctx.filesDir, file).readText()) as JsonObject)["$day/$k"] as? JsonObject)
                        ?.get("text")?.jsonPrimitive?.content?.takeUnless { week && it.isBlank() }
                }.getOrNull() }
            val body = note?.let(::firstSentences) ?: o["body"]!!.jsonPrimitive.content
            val notif = NotificationCompat.Builder(ctx, "health")
                .setSmallIcon(R.drawable.ic_stat_circa)
                .setContentTitle(o["title"]!!.jsonPrimitive.content)
                .setContentText(body)
                .setContentIntent(open)
                .setAutoCancel(true)
            if (note != null) notif.setStyle(NotificationCompat.BigTextStyle().bigText(body))
            // "Was this a workout?": confirm the server's guess or dismiss it without opening the app; a tap opens the day.
            val guess = extra?.get("kind")?.jsonPrimitive?.content
            if (extra?.get("open")?.jsonPrimitive?.content == "workout" && guess != null) {
                notif.setStyle(NotificationCompat.BigTextStyle().bigText(body))
                listOf("Yes, a $guess" to guess, "Not a workout" to "none").forEachIndexed { n, (label, kind) ->
                    val reply = Intent(ctx, WorkoutActionReceiver::class.java).putExtra("kind", kind).putExtra("notif", 1000 + id)
                    for (k in listOf("date", "start")) reply.putExtra(k, extra[k]?.jsonPrimitive?.content)
                    notif.addAction(0, label, PendingIntent.getBroadcast(ctx, id * 2 + n, reply, flags))
                }
            }
            if (o["kind"]?.jsonPrimitive?.content == "dose") notif.addAction(0, "Taken",
                PendingIntent.getBroadcast(ctx, id * 2, Intent(ctx, DoseActionReceiver::class.java).putExtra("notif", 1000 + id), flags))
            nm.notify(1000 + id, notif.build()) // offset keeps clear of the sync notification id
            shown++
        }
        return shown
    }

    /** Stores the level and posts "battery low" / "charged" once per discharge / charge. Skipped without permission. */
    @SuppressLint("MissingPermission")
    private fun onBattery(b: BatteryStatus) {
        val ctx = applicationContext
        ctx.lastBatteryPct = b.level
        ctx.lastCharging = b.charging
        val low = b.level <= 20 && !b.charging
        val full = b.charging && b.level == 100
        if (!low && ctx.batteryWarned) ctx.batteryWarned = false
        if (!b.charging) ctx.chargedTold = false
        if (!ctx.batteryAlerts || !canNotify()) return
        if (low && !ctx.batteryWarned) { post(2, "Ring battery ${b.level} %", "Charge the ring soon."); ctx.batteryWarned = true }
        if (full && !ctx.chargedTold) { post(3, "Ring charged", "Put it back on to keep tracking."); ctx.chargedTold = true }
    }

    /** "Ring not synced for N days" once per gap over 48 h; the ring keeps 7 days, so this is the last warning before loss. */
    private fun warnIfStale() {
        val ctx = applicationContext
        val gap = System.currentTimeMillis() - ctx.lastSyncMs
        if (ctx.lastSyncMs == 0L || gap <= 48 * 3_600_000L || ctx.staleWarned || !canNotify()) return
        post(4, "Ring not synced for ${gap / 86_400_000} days", "Data older than a week is lost.")
        ctx.staleWarned = true
    }

    private fun canNotify(): Boolean =
        ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Posts on the "health" channel; callers check [canNotify] first. */
    @SuppressLint("MissingPermission")
    private fun post(id: Int, title: String, text: String) {
        val ctx = applicationContext
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("health", "Health", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(id, NotificationCompat.Builder(ctx, "health")
            .setSmallIcon(R.drawable.ic_stat_circa).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setAutoCancel(true).build())
    }

    // ── Foreground notification ────────────────────────────────────────────

    private fun buildForegroundInfo(text: String): ForegroundInfo {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // unguarded: re-creating renames the channel left by v2.x ("Ring sync")
        nm.createNotificationChannel(NotificationChannel(NOTIF_CHANNEL, "Circa sync", NotificationManager.IMPORTANCE_LOW))
        val notif = NotificationCompat.Builder(applicationContext, NOTIF_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_circa)
            .setContentTitle(applicationContext.getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            ForegroundInfo(NOTIF_ID, notif)
        }
    }

    companion object {
        /** True while runLiveHr (Measure now, Breathe) holds the ring; a sync then skips its turn. */
        @Volatile internal var liveHrActive = false
        @Volatile private var protocolTold = false                 // one notification per process: the tape waits only a day
        @Volatile private var ringVersionLogged: String? = null   // the ring address the version line was logged for

        // Kick off the first sync immediately; each run re-schedules the next one.
        // PeriodicWorkRequest has a hard 15-min OS floor, so we use self-chaining
        // OneTimeWorkRequests with an initial delay instead.
        fun schedule(ctx: Context) {
            if (ctx.syncIntervalMin <= 0) return
            val wm = WorkManager.getInstance(ctx)
            wm.cancelUniqueWork("ring_sync_periodic")
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            wm.enqueueUniqueWork(
                "ring_sync",
                androidx.work.ExistingWorkPolicy.KEEP,
                request
            )
        }

        internal fun scheduleNext(ctx: Context) {
            val user = ctx.syncIntervalMin
            if (user <= 0) {
                SyncLog.add(ctx, "Background sync is off; nothing scheduled")
                return
            }
            val minutes = when {
                ctx.lastCharging -> maxOf(user, 30)
                ctx.lastBatteryPct in 0..20 -> maxOf(user, 15)
                else -> user
            }
            val why = if (minutes == user) "" else if (ctx.lastCharging) " (charging)" else " (battery ${ctx.lastBatteryPct} %)"
            SyncLog.add(ctx, "Next sync in $minutes min$why")
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "ring_sync",
                androidx.work.ExistingWorkPolicy.REPLACE,
                request
            )
        }

        /** Applies a changed interval: drops the pending run, then (unless off) syncs now and re-chains. */
        fun reschedule(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork("ring_sync")
            if (ctx.syncIntervalMin > 0) runNow(ctx) else SyncLog.add(ctx, "Background sync turned off")
        }

        fun runNow(ctx: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "ring_sync",
                androidx.work.ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
