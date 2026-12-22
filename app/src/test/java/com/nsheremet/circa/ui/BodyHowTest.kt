package com.nsheremet.circa.ui

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class BodyHowTest {
    private val hint = "This is a hint that your body may be under strain, not a prediction."
    private val list = "Last night's resting heart rate, HRV, time awake and overnight recovery are compared with your own last 14 nights."

    private fun temp(status: String) = buildJsonObject {
        put("median", JsonPrimitive(35.3)); put("status", JsonPrimitive(status)); put("nights", JsonPrimitive(2)); put("need", JsonPrimitive(7))
    }

    @Test fun ok() = assertEquals(
        "Last night's resting heart rate, HRV, skin temperature, time awake and overnight recovery are compared with your own last 14 nights. $hint",
        bodyHow(temp("ok")),
    )

    @Test fun learning() = assertEquals("$list Skin temperature joins once your usual is known (2 of 7 nights). $hint", bodyHow(temp("learning")))

    @Test fun none() = assertEquals("$list There is no skin temperature for last night. $hint", bodyHow(null))
}
