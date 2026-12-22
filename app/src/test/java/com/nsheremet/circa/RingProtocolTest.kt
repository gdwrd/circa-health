package com.nsheremet.circa

import com.nsheremet.circa.RingProtocol.Command
import com.nsheremet.circa.RingProtocol.Packet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every vector of fw/proto_vectors.json, shared with the firmware and emu/test_proto.py. */
class RingProtocolTest {
    private val vectors = Json.parseToJsonElement(File("../fw/proto_vectors.json").readText()).jsonObject
    private fun list(key: String) = vectors.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.long
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun fields(o: JsonElement) = o.jsonObject.mapValues { it.value.jsonPrimitive.long }
    private fun flat(e: JsonElement): List<Long> = if (e is JsonArray) e.flatMap(::flat) else listOf(e.jsonPrimitive.long)

    @Test fun exchanges() {
        for (v in list("exchanges")) {
            val name = v.text("name")
            val command = v.getValue("command").let { if (it is JsonNull) null else Command.valueOf(it.jsonPrimitive.content) }
            val tag = v.long("tag").toInt()
            if (command != null) assertEquals(name, v.text("request_hex"), RingProtocol.request(command, tag, fields(v.getValue("request"))).hex())
            val m = RingProtocol.decode(hex(v.text("reply_hex")))!!
            if (command != null) assertEquals(name, command, m.command)
            assertEquals(name, tag, m.tag)
            assertEquals(name, v.text("status"), RingProtocol.STATUS[m.status])
            assertEquals(name, fields(v.getValue("reply")), m.fields)
        }
    }

    @Test fun packets() {
        for (v in list("packets")) {
            val name = v.text("name")
            val m = RingProtocol.decode(hex(v.text("hex")))!!
            assertEquals(name, Packet.valueOf(v.text("packet")), m.packet)
            val expected = v.getValue("fields").jsonObject.mapValues { (_, f) -> f.jsonPrimitive.content.let { it.toLongOrNull() ?: RingProtocol.STATUS.indexOf(it).toLong() } }
            assertEquals(name, expected, m.fields)
            v["items"]?.let { assertEquals(name, flat(it), m.items) }
        }
    }

    @Test fun downloads() {
        for (v in list("downloads")) {
            val name = v.text("name")
            var data = ByteArray(0)
            val d = RingProtocol.Download(v.long("position"), v.long("tag").toInt()) { at, b -> assertEquals(name, v.long("start") + data.size, at); data += b }
            assertEquals(name, v.text("request_hex"), d.request.hex())
            for (n in v.getValue("notifications").jsonArray) d.feed(hex(n.jsonPrimitive.content))
            assertEquals(name, v.long("start"), d.start)
            assertEquals(name, v.long("end"), d.end)
            assertEquals(name, v.long("next"), d.next)
            assertEquals(name, v.text("status"), RingProtocol.STATUS[d.status])
            assertEquals(name, v.getValue("lost").jsonPrimitive.boolean, d.lost)
            assertEquals(name, v.getValue("complete").jsonPrimitive.boolean, d.complete)
            assertEquals(name, v.text("data"), data.hex())
        }
    }

    @Test fun laterVersionsAndDamage() {
        assertNull(RingProtocol.decode(hex("7f01"))) // a packet type to come
        assertEquals(mapOf("acked" to 124L), RingProtocol.decode(hex("910f007c000000ffff"))!!.fields) // bytes added at a reply's end
        for (bad in listOf("", "81", "8101", "91010000", "0100000000", "03000000000000000001")) {
            assertThrows(bad, IllegalArgumentException::class.java) { RingProtocol.decode(hex(bad)) }
        }
        val d = RingProtocol.Download(0, 1) { _, _ -> }
        d.feed(hex("9001000000000002000000"))
        assertThrows(IllegalArgumentException::class.java) { d.feed(hex("0100000000aabbcc")) } // past the end
        assertThrows(IllegalArgumentException::class.java) { RingProtocol.request(Command.LOG_ACK, 1) }
        assertArrayEquals(hex("321a5253"), RingProtocol.request(Command.GO_TO_RESCUE, 26, mapOf("guard" to RingProtocol.RESCUE_GUARD)))
    }
}
