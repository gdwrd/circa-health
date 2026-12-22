"""The protocol's reference codec (proto.py) against fw/proto_vectors.json, both ways: python -m pytest -q emu/test_proto.py."""
import json
from pathlib import Path

import pytest

import proto

VECTORS = json.loads((Path(__file__).resolve().parent.parent / "fw" / "proto_vectors.json").read_text())
unhex = bytes.fromhex


def rows(key): return pytest.mark.parametrize("v", VECTORS[key], ids=lambda v: v["name"])


@rows("exchanges")
def test_exchange(v):
    asked, answered = unhex(v["request_hex"]), unhex(v["reply_hex"])
    if v["command"]:
        assert proto.request(v["command"], v["tag"], **v["request"]) == asked
        assert proto.decode_request(asked) == (v["command"], v["tag"], v["request"])
    else:
        with pytest.raises(proto.Refused) as e: proto.decode_request(asked)
        assert e.value.status == v["status"]
    assert proto.reply(v["command"] or asked[0], v["tag"], v["status"], **v["reply"]) == answered
    assert proto.decode(answered) == {"reply": proto.COMMAND_OF.get(asked[0]), "tag": v["tag"], "status": v["status"], **v["reply"]}
    assert len(asked) <= 20 and len(answered) <= 20         # MTU 23


@rows("packets")
def test_packet(v):
    raw, items = unhex(v["hex"]), v.get("items", [])
    fields = dict(v["fields"], **({"status": proto.STATUS.index(v["fields"]["status"])} if "status" in v["fields"] else {}))
    assert proto.packet(v["packet"], items, **fields) == raw
    got = proto.decode(raw)
    assert [list(i) if isinstance(i, tuple) else i for i in got.pop("items", [])] == items
    assert got == {"packet": v["packet"], **v["fields"]}


@rows("downloads")
def test_download(v):
    d = proto.Download(v["position"], v["tag"])
    assert d.request == unhex(v["request_hex"])
    for n in v["notifications"]:
        assert len(n) // 2 <= v["mtu"] - 3
        m = proto.decode(unhex(n))
        if m.get("packet") == "LOG_DATA": assert proto.packet("LOG_DATA", m["items"], position=m["position"]) == unhex(n)
        d.feed(unhex(n))
    assert d.over
    assert (d.start, d.end, d.next, d.status, d.lost, d.complete, d.data.hex()) == \
        tuple(v[k] for k in ("start", "end", "next", "status", "lost", "complete", "data"))


def test_every_command_and_packet_has_a_vector():
    assert {v["command"] for v in VECTORS["exchanges"]} - {None} == set(proto.COMMANDS)
    seen = {proto.decode(unhex(n)).get("packet") for d in VECTORS["downloads"] for n in d["notifications"]} | {v["packet"] for v in VECTORS["packets"]}
    assert seen - {None} == set(proto.PACKETS)


def test_lost_samples():
    a, b = (proto.decode(unhex(v["hex"])) for v in VECTORS["packets"][:2])
    assert proto.missing(a, b) == 2
    assert proto.missing({"count": 65535, "items": [1, 2]}, {"count": 1}) == 0         # the counter wraps


def test_refused_read_is_over():
    d = proto.Download(60000, 14)
    assert d.feed(unhex("900e04")) and d.status == "BAD_POSITION" and not d.complete


def test_newer_ring():
    """Bytes added to a reply and unknown packet types are ignored; an unknown status is kept as a number."""
    assert proto.decode(unhex("910f007c000000ffff"))["acked"] == 124
    assert proto.decode(unhex("7f0102")) is None
    assert proto.decode(unhex("b01763"))["status"] == 0x63


@pytest.mark.parametrize("raw", ["", "8101", "82020064", "0100000000", "0307008088010035c94000ff", "0202"])
def test_malformed(raw):
    with pytest.raises(ValueError): proto.decode(unhex(raw))
