"""Reference codec of the ring's own GATT protocol (docs/newfw/PROTOCOL.md): both directions, for the fake phone and the tests."""
import struct

SERVICE = "e10f0001-2f98-4c2c-8b5e-d3235d6e4846"
VERSION = 1
ALL = 0xFFFFFFFF                    # LOG_READ length: up to the head
REBOOT_GUARD, RESCUE_GUARD = 0x4252, 0x5352
LIGHT, MOTION = 1, 2                # STREAM mask
STATUS = ("OK", "UNKNOWN_COMMAND", "BAD_LENGTH", "BAD_ARGUMENT", "BAD_POSITION", "NOT_NOW", "FAILED")

COMMANDS = {                        # name: opcode, request fields, fields of an OK reply
    "HELLO": (0x01, "", "protocol:B build:H board:B boot:H cause:B bits:B uptime:I head:I sectors:B"),
    "TIME_SET": (0x02, "utc:I utc_ms:H offset_min:h", "uptime:I uptime_ms:H"),
    "STATUS": (0x03, "", "state:B worn:B mv:H percent:B charger:B uptime:I heap:H buffers:H"),
    "COUNTERS": (0x04, "first:B", "c0:I c1:I c2:I c3:I"),
    "CONFIG_GET": (0x05, "key:B", "value:I"),
    "CONFIG_SET": (0x06, "key:B value:I", "value:I"),
    "LOG_READ": (0x10, "position:I length:I", "start:I end:I"),
    "LOG_ACK": (0x11, "position:I", "acked:I"),
    "WORKOUT": (0x20, "on:B type:B", ""),
    "STREAM": (0x21, "mask:B seconds:H", ""),
    "CONFIRM_HEALTHY": (0x30, "", ""),
    "REBOOT": (0x31, "guard:H", ""),
    "GO_TO_RESCUE": (0x32, "guard:H", ""),
}
PACKETS = {                         # name: type, fields, what repeats after them
    "LOG_DATA": (0x01, "position:I", "raw"),
    "LOG_END": (0x02, "status:B position:I", ""),
    "LIGHT": (0x03, "count:H time:I led:B proximity:B", "H"),
    "MOTION": (0x04, "count:H time:I", "hhh"),
    "STREAM_END": (0x05, "reason:B", ""),
}
COMMAND_OF = {v[0]: k for k, v in COMMANDS.items()}
PACKET_OF = {v[0]: k for k, v in PACKETS.items()}


class Refused(ValueError):
    """What the ring answers with an error status before it looks at the arguments."""
    def __init__(self, status):
        super().__init__(status)
        self.status = status


def _spec(spec):
    pairs = [f.split(":") for f in spec.split()]
    return [n for n, _ in pairs], struct.Struct("<" + "".join(c for _, c in pairs))


def _pack(spec, fields):
    names, s = _spec(spec)
    if set(names) != set(fields): raise ValueError(f"fields {sorted(fields)}, expected {names}")
    return s.pack(*(fields[n] for n in names))


def _unpack(spec, data):
    """Reads the fields known here from the front of data."""
    names, s = _spec(spec)
    if len(data) < s.size: raise ValueError(f"{len(data)} bytes, expected {s.size}")
    return dict(zip(names, s.unpack_from(data)))


# ---- phone to ring
def request(name, tag, **fields):
    op, spec, _ = COMMANDS[name]
    return bytes([op, tag]) + _pack(spec, fields)


def decode_request(data):
    """-> (name, tag, fields); Refused for an unknown command or a wrong length."""
    name = COMMAND_OF.get(data[0])
    if name is None: raise Refused("UNKNOWN_COMMAND")
    spec = COMMANDS[name][1]
    if len(data) != 2 + _spec(spec)[1].size: raise Refused("BAD_LENGTH")
    return name, data[1], _unpack(spec, data[2:])


# ---- ring to phone
def reply(op, tag, status="OK", **fields):
    """op: a command's name, or the raw opcode of an unknown one."""
    code = COMMANDS[op][0] if isinstance(op, str) else op
    return bytes([code | 0x80, tag, STATUS.index(status)]) + (_pack(COMMANDS[op][2], fields) if status == "OK" else b"")


def packet(name, items=(), **fields):
    kind, spec, each = PACKETS[name]
    tail = bytes(items) if each == "raw" else b"".join(struct.pack("<" + each, *(i if len(each) > 1 else (i,))) for i in items)
    return bytes([kind]) + _pack(spec, fields) + tail


def decode(data):
    """One notification -> dict. A reply: reply (name or None), tag, status, its fields. A packet: packet (name), fields, items.
    None: a packet type this version does not know, to be ignored. ValueError: malformed."""
    if not data: raise ValueError("empty notification")
    if data[0] & 0x80:
        if len(data) < 3: raise ValueError("short reply")
        name = COMMAND_OF.get(data[0] & 0x7F)
        status = STATUS[data[2]] if data[2] < len(STATUS) else data[2]
        return {"reply": name, "tag": data[1], "status": status, **(_unpack(COMMANDS[name][2], data[3:]) if name and status == "OK" else {})}
    name = PACKET_OF.get(data[0])
    if name is None: return None
    _, spec, each = PACKETS[name]
    out, tail = {"packet": name, **_unpack(spec, data[1:])}, data[1 + _spec(spec)[1].size:]
    if "status" in out and out["status"] < len(STATUS): out["status"] = STATUS[out["status"]]
    if each == "raw": out["items"] = tail
    elif each:
        if len(tail) % struct.calcsize("<" + each): raise ValueError("part of a sample")
        out["items"] = [v if len(v) > 1 else v[0] for v in struct.iter_unpack("<" + each, tail)]
    if each and not tail: raise ValueError("no data")
    return out


def missing(before, now):
    """Samples lost between two decoded LIGHT or two decoded MOTION packets that came one after the other."""
    return (now["count"] - before["count"] - len(before["items"])) & 0xFFFF


class Download:
    """One LOG_READ: write .request, then feed() every notification until it returns True.
    complete: everything up to `end` is in `data`. If not, go on with Download(self.next, a new tag), unless `status` is an error reply."""
    def __init__(self, position, tag, length=ALL):
        self.request, self.tag = request("LOG_READ", tag, position=position, length=length), tag
        self.data, self.start, self.next, self.end = bytearray(), None, position, None
        self.status, self.lost, self.over = None, False, False

    @property
    def complete(self): return self.over and self.status == "OK" and self.next == self.end

    def feed(self, raw):
        m = decode(raw)
        if m is None or self.over: return self.over
        if m.get("reply") == "LOG_READ" and m["tag"] == self.tag and self.end is None:
            self.status = m["status"]
            if self.status == "OK": self.start, self.next, self.end = m["start"], m["start"], m["end"]
            else: self.over = True
        elif self.end is not None and m.get("packet") in ("LOG_DATA", "LOG_END"):       # before the reply: left over from an older read
            if m["position"] != self.next: self.lost = self.over = True
            elif m["packet"] == "LOG_END": self.status, self.over = m["status"], True
            else:
                if self.next + len(m["items"]) > self.end: raise ValueError("data past the end")
                self.data += m["items"]
                self.next += len(m["items"])
        return self.over
