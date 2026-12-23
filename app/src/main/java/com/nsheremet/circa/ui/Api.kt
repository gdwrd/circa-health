package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.nsheremet.circa.Prefs.apiToken
import com.nsheremet.circa.Prefs.vmUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Client for the optional backend at the same base URL the ring pushes to. */
object Api {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private fun request(ctx: Context, path: String, method: String = "GET", json: String? = null): Request? {
        val base = ctx.vmUrl.trim().trimEnd('/')
        if (base.isEmpty()) return null
        val token = ctx.apiToken
        return runCatching {
            Request.Builder().url("$base$path")
                .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
                .method(method, if (method == "GET" || method == "DELETE") null else (json ?: "").toRequestBody("application/json".toMediaType()))
                .build()
        }.getOrNull()
    }

    /** Epoch ms of the cached answer the last GET fell back to; null when it was live. */
    val stale = mutableStateOf<Long?>(null)

    /** True when the last GET (or backend probe) failed and nothing was cached to show instead. */
    val unreachable = mutableStateOf(false)

    /** HTTP status of the last GET (or backend probe); null when no answer came. */
    val status = mutableStateOf<Int?>(null)

    /** Why the last GET brought nothing new, in words. */
    val trouble get() = when {
        status.value in listOf(401, 403) -> "The server refused the token"
        (status.value ?: 0) >= 400 -> "Server error"
        else -> "Server unreachable"
    }

    private fun cacheFile(ctx: Context, path: String) =
        File(File(ctx.cacheDir, "api"), MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString("") { "%02x".format(it) })

    fun clearCache(ctx: Context) { File(ctx.cacheDir, "api").deleteRecursively(); stale.value = null }

    /** Parsed JSON body on 2xx, else null. A failed GET falls back to the last good body of that path. */
    private suspend fun call(ctx: Context, path: String, method: String = "GET", json: String? = null): JsonElement? = withContext(Dispatchers.IO) {
        val req = request(ctx, path, method, json) ?: return@withContext null
        val file = cacheFile(ctx, path)
        var code: Int? = null
        val live = runCatching {
            client.newCall(req).execute().use { r ->
                code = r.code
                if (r.isSuccessful) r.body!!.string().also { Json.parseToJsonElement(it) } else null
            }
        }.getOrNull()
        if (method != "GET") return@withContext live?.let { Json.parseToJsonElement(it) }
        status.value = code
        if (live != null) {
            runCatching { file.parentFile!!.mkdirs(); file.writeText(live) }
            stale.value = null
            unreachable.value = false
            return@withContext Json.parseToJsonElement(live)
        }
        val old = runCatching { Json.parseToJsonElement(file.readText()) }.getOrNull()
        stale.value = if (old != null) file.lastModified() else null
        unreachable.value = old == null
        old
    }

    private suspend fun get(ctx: Context, path: String) = call(ctx, path)

    suspend fun today(ctx: Context) = get(ctx, "/today")
    suspend fun today(ctx: Context, date: LocalDate) = get(ctx, "/today?date=$date")
    suspend fun sleep(ctx: Context, date: String) = get(ctx, "/sleep?date=$date")
    suspend fun trends(ctx: Context, metric: String, days: Int) = get(ctx, "/trends?metric=$metric&days=$days")
    suspend fun week(ctx: Context) = get(ctx, "/week")
    suspend fun month(ctx: Context, ym: String) = get(ctx, "/month?month=$ym")
    suspend fun hr(ctx: Context, hours: Int) = get(ctx, "/hr?hours=$hours")
    suspend fun hr(ctx: Context, date: LocalDate) = get(ctx, "/hr?date=$date")
    suspend fun activity(ctx: Context, date: LocalDate) = get(ctx, "/activity?date=$date")
    suspend fun stress(ctx: Context, date: LocalDate) = get(ctx, "/stress?date=$date")
    suspend fun journal(ctx: Context, days: Int) = get(ctx, "/journal?days=$days")
    suspend fun insights(ctx: Context) = get(ctx, "/journal/insights")
    suspend fun marks(ctx: Context) = get(ctx, "/marks")
    suspend fun settings(ctx: Context) = get(ctx, "/settings") as? JsonObject
    suspend fun notifications(ctx: Context) = get(ctx, "/notifications/pending")
    /** [given]: the advice lines shown on the day before [date] (FN2), so a card can follow up on them. */
    suspend fun report(ctx: Context, date: LocalDate, given: List<String> = emptyList()) =
        get(ctx, "/report?date=$date" + given.joinToString("") { "&given=" + URLEncoder.encode(it, "UTF-8") })
    /** LW4: `{start, end, days, baseline, cards}` of the Mon to Sun week from [start]; no [start] = the last finished week. */
    suspend fun reportWeek(ctx: Context, start: String? = null) =
        get(ctx, "/report/week" + (start?.let { "?start=$it" } ?: "")) as? JsonObject
    /** `{date, events: [{t (epoch s), kind, label}]}` in time order. */
    suspend fun timeline(ctx: Context, date: LocalDate) = get(ctx, "/timeline?date=$date") as? JsonObject

    /** POST /report/update ([since] epoch s, [given] advice lines already given today) → `{at, nothing_new, evening, facts, advice, fallback}`, or null on failure. */
    suspend fun reportUpdate(ctx: Context, since: Long, given: List<String>) =
        call(ctx, "/report/update", "POST", JsonObject(mapOf("since" to JsonPrimitive(since), "given" to JsonArray(given.map { JsonPrimitive(it) }))).toString()) as? JsonObject

    /** GET /export.csv: the last 90 days as CSV text on 2xx, else null. Never cached: a share must be current. */
    suspend fun exportCsv(ctx: Context): String? = withContext(Dispatchers.IO) {
        val req = request(ctx, "/export.csv?days=90") ?: return@withContext null
        runCatching { client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body!!.string() else null } }.getOrNull()
    }

    suspend fun ack(ctx: Context, id: Int): Boolean = call(ctx, "/notifications/$id/ack", "POST") != null

    /** Returns the new entry id, or null on failure. */
    suspend fun addJournal(ctx: Context, date: String, kind: String, value: String? = null, note: String? = null): Int? {
        val body = JsonObject(mapOf("date" to JsonPrimitive(date), "kind" to JsonPrimitive(kind), "value" to JsonPrimitive(value), "note" to JsonPrimitive(note)))
        return ((call(ctx, "/journal", "POST", body.toString()) as? JsonObject)?.get("id") as? JsonPrimitive)?.content?.toIntOrNull()
    }

    suspend fun deleteJournal(ctx: Context, id: Int): Boolean = call(ctx, "/journal/$id", "DELETE") != null

    /** All three return `{active: {...}|null, past: [...]}`; start and stop give null on failure (409 while one runs). */
    suspend fun experiments(ctx: Context) = get(ctx, "/experiments")
    suspend fun startExperiment(ctx: Context, kind: String, metric: String) =
        call(ctx, "/experiments", "POST", JsonObject(mapOf("kind" to JsonPrimitive(kind), "metric" to JsonPrimitive(metric), "days" to JsonPrimitive(14))).toString()) as? JsonObject
    suspend fun stopExperiment(ctx: Context, id: Int) = call(ctx, "/experiments/$id", "DELETE") as? JsonObject

    /** POST /guess ([value] null = "Just show me") and /guess/verdict (0..2); [date] is `/today.date`. Both return the new `/today`, or null on failure. */
    suspend fun guess(ctx: Context, date: String, value: Int?) = postToday(ctx, "/guess", mapOf("date" to JsonPrimitive(date), "value" to JsonPrimitive(value)))
    suspend fun verdict(ctx: Context, date: String, v: Int) = postToday(ctx, "/guess/verdict", mapOf("date" to JsonPrimitive(date), "verdict" to JsonPrimitive(v)))

    /** PUT /notes/{key} ([key] = `/today.last_time.key`; empty [text] removes the note). Returns the new `/today`, or null on failure. */
    suspend fun putNote(ctx: Context, key: String, text: String) = postToday(ctx, "/notes/$key", mapOf("text" to JsonPrimitive(text)), "PUT")

    /** The reply also replaces the cached GET `/today`: offline, the app must not show the gate, the verdict chips or the old note again. */
    private suspend fun postToday(ctx: Context, path: String, body: Map<String, JsonPrimitive>, method: String = "POST"): JsonObject? =
        (call(ctx, path, method, JsonObject(body).toString()) as? JsonObject)?.also { cacheAs(ctx, "/today", it) }

    private suspend fun cacheAs(ctx: Context, path: String, r: JsonObject) =
        withContext(Dispatchers.IO) { runCatching { cacheFile(ctx, path).apply { parentFile!!.mkdirs() }.writeText(r.toString()) } }

    /** Body is a subset of the backend settings keys; returns the full settings, or null on failure. The reply also replaces the cached GET `/settings`. */
    suspend fun patchSettings(ctx: Context, body: Map<String, JsonElement>) =
        (call(ctx, "/settings", "PATCH", JsonObject(body).toString()) as? JsonObject)?.also { cacheAs(ctx, "/settings", it) }

    /** GET /mind: `{days: [{date, energy, valence, focus, appetite, crash, feelings, load, mg}], phq: [{ts, total}]}`. */
    suspend fun mind(ctx: Context, days: Int) = get(ctx, "/mind?days=$days") as? JsonObject

    /** DELETE /mind/phq: removes one questionnaire result (ts as /mind gives it); `{phq: [{ts, total}]}`, 90 days. */
    suspend fun deletePhq(ctx: Context, ts: Double) = call(ctx, "/mind/phq?ts=$ts", "DELETE") as? JsonObject

    class DoseStep(val from: LocalDate, val mg: Double)

    /** "30 mg", "2.5 mg". */
    fun mgLabel(mg: Double) = (if (mg % 1.0 == 0.0) mg.toLong().toString() else mg.toString()) + " mg"

    /** Setting `medication_doses` of a GET/PATCH /settings reply, oldest first. */
    fun doseSteps(settings: JsonObject?): List<DoseStep> = (settings?.get("medication_doses") as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        runCatching { DoseStep(LocalDate.parse((o["from"] as JsonPrimitive).content), (o["mg"] as JsonPrimitive).content.toDouble()) }.getOrNull()
    }.sortedBy { it.from }

    /** The [patchSettings] body for the whole list; sorted, one step per date (the server refuses two), the last one given wins. */
    fun doseBody(steps: List<DoseStep>) = mapOf("medication_doses" to JsonArray(
        steps.associateBy { it.from }.values.sortedBy { it.from }.map { JsonObject(mapOf("from" to JsonPrimitive(it.from.toString()), "mg" to JsonPrimitive(it.mg))) },
    ))

    /** One `insights.kinds.medication.levels` entry; [means] null where under 3 dose days. [to] null = the current step. */
    class DoseLevel(val from: LocalDate, val to: LocalDate?, val mg: Double, val n: Int, val means: Map<String, Double?>)

    fun doseLevels(medication: JsonObject?): List<DoseLevel> = (medication?.get("levels") as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        runCatching {
            DoseLevel(
                LocalDate.parse(s("from")), s("to")?.let(LocalDate::parse), (o["mg"] as JsonPrimitive).content.toDouble(),
                (o["n"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: 0,
                (o["means"] as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.content?.toDoubleOrNull() },
            )
        }.getOrNull()
    }

    /** PATCH /workouts relabels one detected workout ([start] = its unix start); returns `{workouts: [...]}` for the day. */
    suspend fun setWorkoutKind(ctx: Context, date: LocalDate, start: Long, kind: String) =
        call(ctx, "/workouts", "PATCH", JsonObject(mapOf("date" to JsonPrimitive(date.toString()), "start" to JsonPrimitive(start), "kind" to JsonPrimitive(kind))).toString()) as? JsonObject

    /** POST /workouts adds a workout entered by hand ([start], [end] in unix s, start on [date]); returns `{workouts: [...]}`, or null on failure. */
    suspend fun addWorkout(ctx: Context, date: LocalDate, start: Long, end: Long, kind: String) =
        call(ctx, "/workouts", "POST", JsonObject(mapOf("date" to JsonPrimitive(date.toString()), "start" to JsonPrimitive(start), "end" to JsonPrimitive(end), "kind" to JsonPrimitive(kind))).toString()) as? JsonObject

    /** PUT /workouts moves the manual workout at ([date], [start]) to [on], [newStart]–[newEnd], [kind]; returns `{workouts: [...]}` of [on], or null on failure. */
    suspend fun moveWorkout(ctx: Context, date: LocalDate, start: Long, on: LocalDate, newStart: Long, newEnd: Long, kind: String) =
        call(ctx, "/workouts", "PUT", JsonObject(mapOf("date" to JsonPrimitive(date.toString()), "start" to JsonPrimitive(start), "new" to JsonObject(mapOf(
            "date" to JsonPrimitive(on.toString()), "start" to JsonPrimitive(newStart), "end" to JsonPrimitive(newEnd), "kind" to JsonPrimitive(kind))))).toString()) as? JsonObject

    /** PATCH /sleep overrides the night ending on [date] (unix s); returns GET /sleep, or null on failure. */
    suspend fun setSleep(ctx: Context, date: LocalDate, start: Long, end: Long) =
        call(ctx, "/sleep", "PATCH", JsonObject(mapOf("date" to JsonPrimitive(date.toString()), "start" to JsonPrimitive(start), "end" to JsonPrimitive(end))).toString()) as? JsonObject

    /** DELETE /sleep drops the override, back to the ring's times. */
    suspend fun clearSleep(ctx: Context, date: LocalDate) = call(ctx, "/sleep?date=$date", "DELETE") as? JsonObject

    /** POST /breathe; [samples] are (epoch ms, bpm), kept only inside [startMs, endMs]. True on 2xx. */
    suspend fun postBreathe(ctx: Context, startMs: Long, endMs: Long, rounds: Int, feelBefore: Int?, feelAfter: Int?, samples: List<Pair<Long, Int>>): Boolean {
        val start = startMs / 1000
        val end = maxOf(endMs / 1000, start + 1)
        val pts = samples.filter { it.first / 1000.0 in start.toDouble()..end.toDouble() && it.second in 30..220 }.takeLast(1200)
            .map { JsonArray(listOf(JsonPrimitive(it.first / 1000.0), JsonPrimitive(it.second))) }
        val body = JsonObject(mapOf(
            "start" to JsonPrimitive(start), "end" to JsonPrimitive(end), "rounds" to JsonPrimitive(rounds),
            "feel_before" to JsonPrimitive(feelBefore), "feel_after" to JsonPrimitive(feelAfter), "samples" to JsonArray(pts),
        ))
        return call(ctx, "/breathe", "POST", body.toString()) != null
    }

    private val probe = client.newBuilder().callTimeout(3, TimeUnit.SECONDS).build()
    // Session cache of the last probe, keyed by URL+token so editing either re-probes.
    private var cache: Pair<String, Boolean>? = null

    private fun key(ctx: Context) = ctx.vmUrl.trim() + "|" + ctx.apiToken

    /** Instant answer (blank URL or cached probe), or null when a probe is needed. */
    fun cached(ctx: Context): Boolean? {
        if (ctx.vmUrl.isBlank()) return false
        return cache?.takeIf { it.first == key(ctx) }?.second
    }

    /** `/today` answers 200 when the URL points at the backend. */
    suspend fun hasBackend(ctx: Context): Boolean {
        cached(ctx)?.let { return it }
        val k = key(ctx)
        var code: Int? = null
        val ok = withContext(Dispatchers.IO) {
            val req = request(ctx, "/today") ?: return@withContext false
            runCatching { probe.newCall(req).execute().use { code = it.code; if (it.code >= 500) null else it.code == 200 } }.getOrNull()
        }
        // No answer about the address but a cache exists: render from it (uncached, so the next call re-probes).
        if (ok == null && File(ctx.cacheDir, "api").list()?.isNotEmpty() == true) return true
        unreachable.value = ok == null
        status.value = code
        // An exception (network or VPN still waking) or a server error is not an answer: don't cache, so the next call re-probes.
        ok?.let { cache = k to it }
        return ok ?: false
    }
}
