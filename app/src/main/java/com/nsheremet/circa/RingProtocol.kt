package com.nsheremet.circa

import java.util.UUID

/**
 * Codec of our own firmware's GATT service (docs/newfw/PROTOCOL.md), a port of emu/proto.py; vectors: fw/proto_vectors.json.
 * Specs are "name:type" lists, little-endian: B = u8, H = u16, h = i16, I = u32.
 */
object RingProtocol {
    val SERVICE: UUID = UUID.fromString("e10f0001-2f98-4c2c-8b5e-d3235d6e4846")
    val COMMAND: UUID = UUID.fromString("e10f0002-2f98-4c2c-8b5e-d3235d6e4846")
    val ANSWER: UUID = UUID.fromString("e10f0003-2f98-4c2c-8b5e-d3235d6e4846")
    const val VERSION = 1L
    const val ALL = 0xFFFFFFFFL // LOG_READ length: up to the head
    const val RESCUE_GUARD = 0x5352L
    val STATUS = listOf("OK", "UNKNOWN_COMMAND", "BAD_LENGTH", "BAD_ARGUMENT", "BAD_POSITION", "NOT_NOW", "FAILED")

    /** [args]: the request's fields, [answer]: those of an OK reply. */
    enum class Command(val op: Int, val args: String, val answer: String) {
        HELLO(0x01, "", "protocol:B build:H board:B boot:H cause:B bits:B uptime:I head:I sectors:B"),
        TIME_SET(0x02, "utc:I utc_ms:H offset_min:h", "uptime:I uptime_ms:H"),
        STATUS(0x03, "", "state:B worn:B mv:H percent:B charger:B uptime:I heap:H buffers:H"),
        COUNTERS(0x04, "first:B", "c0:I c1:I c2:I c3:I"),
        CONFIG_GET(0x05, "key:B", "value:I"),
        CONFIG_SET(0x06, "key:B value:I", "value:I"),
        LOG_READ(0x10, "position:I length:I", "start:I end:I"),
        LOG_ACK(0x11, "position:I", "acked:I"),
        WORKOUT(0x20, "on:B type:B", ""),
        STREAM(0x21, "mask:B seconds:H", ""),
        CONFIRM_HEALTHY(0x30, "", ""),
        REBOOT(0x31, "guard:H", ""),
        GO_TO_RESCUE(0x32, "guard:H", ""),
    }

    /** [each]: the types that repeat after the fields, "raw" = bytes. */
    enum class Packet(val type: Int, val fields: String, val each: String) {
        LOG_DATA(0x01, "position:I", "raw"),
        LOG_END(0x02, "status:B position:I", ""),
        LIGHT(0x03, "count:H time:I led:B proximity:B", "H"),
        MOTION(0x04, "count:H time:I", "hhh"),
        STREAM_END(0x05, "reason:B", ""),
    }

    /** One notification. A reply has a [tag] (else -1) and, for an opcode known here, its [command]; a packet has [packet]. */
    class Message(
        val command: Command?, val packet: Packet?, val tag: Int, val status: Int, val fields: Map<String, Long>,
        val raw: ByteArray = ByteArray(0), val items: List<Long> = emptyList(),
    )

    private fun width(type: Char) = when (type) { 'B' -> 1; 'I' -> 4; else -> 2 }
    private fun spec(s: String) = s.split(' ').filter { it.isNotEmpty() }.map { it.substringBefore(':') to it.last() }
    private fun size(s: String) = spec(s).sumOf { width(it.second) }

    private fun number(b: ByteArray, at: Int, type: Char): Long {
        val v = (0 until width(type)).sumOf { (b[at + it].toLong() and 0xff) shl (8 * it) }
        return if (type == 'h') v.toShort().toLong() else v
    }

    /** Reads the fields known here from [at] on; what follows them is ignored. */
    private fun unpack(s: String, b: ByteArray, at: Int): Map<String, Long> {
        require(b.size - at >= size(s)) { "${b.size - at} bytes, expected ${size(s)}" }
        var p = at
        return spec(s).associate { (name, type) -> name to number(b, p, type).also { p += width(type) } }
    }

    fun request(command: Command, tag: Int, fields: Map<String, Long> = emptyMap()): ByteArray {
        val spec = spec(command.args)
        require(spec.map { it.first }.toSet() == fields.keys) { "fields ${fields.keys} for $command" }
        return byteArrayOf(command.op.toByte(), tag.toByte()) +
            spec.flatMap { (name, type) -> List(width(type)) { (fields.getValue(name) shr (8 * it)).toByte() } }
    }

    /** null: a packet type this version does not know, to be ignored. IllegalArgumentException: malformed. */
    fun decode(b: ByteArray): Message? {
        require(b.isNotEmpty()) { "empty notification" }
        val first = b[0].toInt() and 0xff
        if (first and 0x80 != 0) {
            require(b.size >= 3) { "short reply" }
            val command = Command.entries.find { it.op == first and 0x7f }
            val status = b[2].toInt() and 0xff
            return Message(command, null, b[1].toInt() and 0xff, status, if (command != null && status == 0) unpack(command.answer, b, 3) else emptyMap())
        }
        val packet = Packet.entries.find { it.type == first } ?: return null
        val fields = unpack(packet.fields, b, 1)
        val tail = b.copyOfRange(1 + size(packet.fields), b.size)
        val status = fields["status"]?.toInt() ?: 0
        if (packet.each.isEmpty()) return Message(null, packet, -1, status, fields)
        require(tail.isNotEmpty()) { "no data" }
        if (packet.each == "raw") return Message(null, packet, -1, status, fields, raw = tail)
        require(tail.size % (2 * packet.each.length) == 0) { "part of a sample" }
        return Message(null, packet, -1, status, fields, items = List(tail.size / 2) { number(tail, 2 * it, packet.each[0]) })
    }

    /**
     * One LOG_READ: write [request], then [feed] every notification until it returns true. [complete]: everything up to [end] went to
     * [onData]. If not, go on with a new Download from [next] and a new tag, unless [start] is still null: the ring refused with [status].
     */
    class Download(position: Long, private val tag: Int, length: Long = ALL, private val onData: (Long, ByteArray) -> Unit) {
        val request = request(Command.LOG_READ, tag, mapOf("position" to position, "length" to length))
        var start: Long? = null; private set
        var next = position; private set
        var end: Long? = null; private set
        var status = -1; private set
        var lost = false; private set
        var over = false; private set
        val complete get() = over && status == 0 && next == end

        fun feed(raw: ByteArray): Boolean {
            if (over) return true
            val m = decode(raw) ?: return false
            val end = end
            if (end == null) { // packets before the reply are left over from an older read
                if (m.command != Command.LOG_READ || m.tag != tag) return false
                status = m.status
                if (status == 0) { start = m.fields["start"]; next = m.fields.getValue("start"); this.end = m.fields["end"] } else over = true
            } else if (m.packet == Packet.LOG_DATA || m.packet == Packet.LOG_END) {
                if (m.fields["position"] != next) { lost = true; over = true }
                else if (m.packet == Packet.LOG_END) { status = m.status; over = true }
                else {
                    require(next + m.raw.size <= end) { "data past the end" }
                    onData(next, m.raw) // first: `next` never passes what was stored
                    next += m.raw.size
                }
            }
            return over
        }
    }
}
