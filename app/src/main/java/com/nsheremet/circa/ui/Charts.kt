package com.nsheremet.circa.ui

import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal class Trend(val first: LocalDate, val value: List<Pair<Double, Double>>, val base: List<Pair<Double, Double>>)

/** `/trends` points as day offsets from the first date. */
internal fun trend(json: JsonElement?): Trend? {
    val pts = ((json as? JsonObject)?.get("points") as? JsonArray)?.mapNotNull { e ->
        (e as? JsonObject)?.let { o -> (o["date"] as? JsonPrimitive)?.takeIf { it.isString }?.let { LocalDate.parse(it.content) to o } }
    } ?: return null
    // The x axis starts at the first day with a value; leading empty days are dropped, gaps inside stay gaps.
    val first = pts.firstOrNull { (it.second["value"] as? JsonPrimitive)?.doubleOrNull != null }?.first ?: return null
    fun col(k: String) = pts.filter { it.first >= first }
        .mapNotNull { (d, o) -> (o[k] as? JsonPrimitive)?.doubleOrNull?.let { (d.toEpochDay() - first.toEpochDay()).toDouble() to it } }
    return Trend(first, col("value"), col("baseline"))
}

/** y range and step for [ys] with 3 to 5 round ticks: 1-2-5 steps (from 5 once values reach 20), 15-30-60… for [minutes]; from 0 for [zero]. Values within 3 of each other step by 0.5, or by 1 when all are whole. */
internal fun roundTicks(ys: List<Double>, zero: Boolean, minutes: Boolean = false): Triple<Double, Double, Double> {
    val min = if (zero) 0.0 else ys.min()
    val max = ys.max()
    val steps = if (minutes) generateSequence(15.0) { it * 2 } else generateSequence(1.0) { it * 10 }.flatMap { sequenceOf(it, it * 2, it * 5) }
    val fine = !zero && !minutes && max - min < 3
    val s = (if (fine) steps.let { if (ys.any { y -> y % 1 != 0.0 }) sequenceOf(0.5) + it else it } else steps.filter { it >= 5 || max < 20 }).first { ceil(max / it) - floor(min / it) <= 4 }
    var lo = floor(min / s) * s
    var hi = maxOf(ceil(max / s) * s, lo + s)
    if (hi - lo < 2 * s) if (zero || lo < s) hi += s else lo -= s // never fewer than 3 ticks
    return Triple(lo, hi, s)
}
