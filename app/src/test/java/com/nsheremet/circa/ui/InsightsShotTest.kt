package com.nsheremet.circa.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/** Pictures of the charts of Insights with invented data, for the eye: captures/c8. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InsightsShotTest {
    @get:Rule val rule = createComposeRule()

    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

    private fun effect(metric: String, with: Double, without: Double, z: Double, strong: Boolean = true) =
        """{"metric":"$metric","delta":${with - without},"pct":${(100 * (with - without) / without).toInt()},"z":$z,"strong":$strong,"with":$with,"without":$without}"""

    private fun factor(with: Int, without: Int, vararg top: String, more: String = "") =
        """{"status":"ok","n_with":$with,"n_without":$without,"top":[${top.joinToString()}],"all":[${top.joinToString()}]$more}"""

    private val kinds = """{
        "alcohol":${factor(6, 34, effect("rem_min", 83.0, 110.0, -1.3), effect("rhr", 57.4, 56.6, 0.6))},
        "caffeine_late":${factor(9, 31, effect("bed_start", 25.0, -20.0, 0.8))},
        "late_meal":${factor(3, 37, effect("sleep_score", 74.0, 89.0, -2.4))},
        "workout":${factor(12, 28, effect("hrv", 53.0, 50.0, 0.55))},
        "travel":{"status":"learning","need":1,"n_with":2,"n_without":60},
        "stress":${factor(8, 30)},
        "sick":${factor(4, 60, effect("strain", 41.2, 12.5, 2.2), more = ""","lead":{"days":2,"n":2}""")}}"""

    private val start = LocalDate.now().minusDays(8)

    private fun experiment(status: String, more: String, from: LocalDate = start) =
        """{"id":4,"kind":"caffeine_late","metric":"deep_min","status":"$status","start":"$from","plan":"10110010110100","kept":[0,1,2,4,5,6],$more}"""

    private val running = experiment("running", """"day":9,"today":"on","skipped":[3,7]""")

    private fun thing(name: String, n: Int, vararg hours: Int) = """{"name":"$name","n":$n,"n_with":5,"status":"ok","marks":[${
        hours.mapIndexed { i, h -> start.plusDays(i % 8L).atTime(h, 20).atZone(ZoneId.systemDefault()).toEpochSecond() }.joinToString()}],
        "top":[${effect("total_min", 380.0, 432.0, -1.1)}],"pattern":{"metric":"total_min","hits":4,"marked":5,"alike":9}}"""

    private val headache = thing("Headache", 5, 13, 14, 14, 16, 17)
    private val crash = thing("Energy crash", 27, 15, 14, 15, 16, 9, 15, 13, 14, 20, 15, 16, 17, 11, 15, 14, 19, 12, 16, 15, 2)

    private fun list(s: String): List<Pair<String, JsonObject>> = json(s).map { (k, v) -> k to v.jsonObject }

    @Test fun affects() = rule.shot("c8", "what-affects-you") { WhatAffectsYou(list(kinds), {}) }
    @Test fun affectsLarge() = rule.shot("c8", "what-affects-you-font13", 1.3f) { WhatAffectsYou(list(kinds), null) }
    @Test fun plan() = rule.shot("c8", "experiment") { ExperimentCard(json(running), {}, {}) }
    @Test fun planLarge() = rule.shot("c8", "experiment-font13", 1.3f) { ExperimentCard(json(running), {}, {}) }
    @Test fun planDone() = rule.shot("c8", "experiment-done") {
        ExperimentCard(json(experiment("done", from = start.minusDays(20), more = """"skipped":[3,7,8,9,10,11,12,13],"result":{"all":[${effect("deep_min", 52.0, 72.0, -1.2)}]}""")), {}, {})
    }
    @Test fun oneTime() = rule.shot("c8", "things-you-mark") { MarkInsight(json(headache)) }
    @Test fun manyTimes() = rule.shot("c8", "things-you-mark-many") { MarkInsight(json(crash)) }
    @Test fun manyTimesLarge() = rule.shot("c8", "things-you-mark-font13", 1.3f) { MarkInsight(json(crash)) }

    @Test fun screen() {
        val server = FakeServer { line ->
            when (line) {
                "GET /journal/insights" -> """{"kinds":$kinds}"""
                "GET /experiments" -> """{"active":$running,"past":[]}"""
                "GET /marks" -> """{"things":[$headache,$crash]}"""
                "GET /today" -> "{}"
                else -> null
            }
        }
        rule.shot("c8", "screen", act = { waitUntil(20_000) { onAllNodes(hasText("What affects you")).fetchSemanticsNodes().isNotEmpty() } }) {
            Box(Modifier.height(1500.dp)) { InsightsScreen {} }
        }
        server.close()
    }
}
