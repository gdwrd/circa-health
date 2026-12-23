package com.nsheremet.circa.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Metric
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE) // the store's upsert is too new for the legacy one
@Config(sdk = [34])
class WritesTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before fun fresh() = freshStore()

    @Test fun aCorrectedRatingIsLaterThanTheLastButInsideTheDay() = runBlocking {
        val day = DaySpan(LocalDate.of(2026, 10, 24))
        val nine = (day.to - 3 * 3600) * 1000
        assertEquals(nine, storeRating(ctx, "rate_focus", 2.0, nine, day))
        val late = (day.to - 1800) * 1000 // rated on the day itself, at 23:30
        storeSamples(ctx, Metric("rate_focus", value = 3.0, timestampMs = late))
        assertEquals(late + 1000, storeRating(ctx, "rate_focus", 4.0, nine, day))
        storeSamples(ctx, Metric("rate_focus", value = 3.0, timestampMs = day.to * 1000 - 1000))
        assertEquals(day.to * 1000 - 1000, storeRating(ctx, "rate_focus", 5.0, nine, day))
        assertEquals(5.0, stored("rate_focus").values.last(), 0.0)
    }

    @Test fun aTapMovesPastASecondThatIsTaken() = runBlocking {
        storeSamples(ctx, Metric("moment_coffee", value = 2.0, timestampMs = 60_000))
        assertEquals(61_000, storeTap(ctx, "moment_coffee", 1.0, 60_000))
        assertEquals(mapOf(60_000L to 2.0, 61_000L to 1.0), stored("moment_coffee"))
    }

    @Test fun minutesBecomeClockTimeAndBackWhenTheClocksChange() {
        val london = ZoneId.of("Europe/London")
        val long = DaySpan(LocalDate.of(2026, 10, 25), london)
        val short = DaySpan(LocalDate.of(2026, 3, 29), london)
        assertEquals(listOf(1500f, 1380f, 1440f), listOf(long, short, DaySpan(LocalDate.of(2026, 6, 1), london)).map { it.length })
        assertEquals(780f, long.minute(LocalTime.NOON))
        assertEquals(660f, short.minute(LocalTime.NOON))
        listOf(long, short).forEach { d -> assertEquals(LocalTime.of(23, 30), d.clock(d.length - 30)); assertEquals(LocalTime.of(9, 0), d.clock(d.minute(LocalTime.of(9, 0)))) }
        assertEquals(1470f, settle(1600f, null, long.length))
    }
}
