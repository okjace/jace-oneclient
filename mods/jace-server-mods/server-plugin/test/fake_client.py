#!/usr/bin/env python3
"""
A small stand-in for a player's game, for testing the Jace Server Mods plugin on a real Paper
server without running Minecraft. It joins (offline mode), registers jace:mods, says hello the way
the mod does, takes the offer, downloads each jar the server sends, and checks it against the
offer's sha256 (and against the file the server was given, when --expect is passed).

Packet ids come from the vanilla server's own reports (java -DbundlerMainClass=net.minecraft.data.Main
-jar server.jar --reports), so this follows whatever version the server runs.

  fake_client.py --packets generated/reports/packets.json --protocol 775 --minecraft 26.4 \
      [--expect jace-e2e-testmod=<sha256>] [--host 127.0.0.1] [--port 25565]
Exit code 0 means every check passed.
"""
import argparse, hashlib, io, json, socket, struct, sys, time, uuid, zlib

def varint(n):
    out = b""
    n &= 0xFFFFFFFF
    while True:
        b = n & 0x7F
        n >>= 7
        out += bytes([b | (0x80 if n else 0)])
        if not n:
            return out

def read_varint(read):
    n = shift = 0
    while True:
        b = read(1)[0]
        n |= (b & 0x7F) << shift
        if not b & 0x80:
            break
        shift += 7
    return n - (1 << 32) if n & (1 << 31) else n

def string(s):
    b = s.encode("utf-8")
    return varint(len(b)) + b

def inflate(raw, size):
    for wbits in (15, -15, 31):
        try:
            return zlib.decompress(raw, wbits)
        except zlib.error:
            pass
    raise ValueError("can't read a compressed packet (%d bytes, should become %d): starts %s" % (len(raw), size, raw[:16].hex()))

class Buf:
    def __init__(self, data):
        self.b = io.BytesIO(data)
    def read(self, n):
        d = self.b.read(n)
        if len(d) < n:
            raise EOFError
        return d
    def varint(self):
        return read_varint(self.read)
    def string(self):
        return self.read(self.varint()).decode("utf-8")
    def rest(self):
        return self.b.read()

class Conn:
    def __init__(self, host, port, ids):
        self.s = socket.create_connection((host, port), timeout=30)
        self.f = self.s.makefile("rb")
        self.threshold = -1
        self.pending = -1
        self.ids = ids
        self.state = "handshake"

    def _read(self, n):
        d = self.f.read(n)
        if len(d) < n:
            raise EOFError("the server closed the connection")
        return d

    def send(self, name, body=b""):
        pid = self.ids[self.state]["serverbound"][name]["protocol_id"]
        data = varint(pid) + body
        if self.threshold >= 0:
            if len(data) >= self.threshold:
                data = varint(len(data)) + zlib.compress(data)
            else:
                data = varint(0) + data
        self.s.sendall(varint(len(data)) + data)

    def recv(self):
        length = read_varint(self._read)
        data = self._read(length)
        if self.threshold < 0 and self.pending >= 0 and data[:1] == b"\x00":
            # some servers (Purpur 26.3) compress from login_finished on, others only after
            # login_acknowledged: a frame starting with 0 (uncompressed size) means compression is on
            self.threshold = self.pending
        if self.threshold >= 0:
            b = Buf(data)
            size = b.varint()
            raw = b.rest()
            data = inflate(raw, size) if size else raw
        b = Buf(data)
        pid = b.varint()
        names = self.ids[self.state]["clientbound"]
        name = next((k for k, v in names.items() if v["protocol_id"] == pid), "id %d" % pid)
        return name, b

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--packets", required=True)
    ap.add_argument("--protocol", type=int, required=True)
    ap.add_argument("--minecraft", required=True)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=25565)
    ap.add_argument("--name", default="JaceTester")
    ap.add_argument("--expect", action="append", default=[], help="id=sha256 of a jar the server should send")
    ap.add_argument("--seconds", type=int, default=90)
    ap.add_argument("--no-register", action="store_true",
                    help="say hello without minecraft:register in play, like a real Fabric game")
    a = ap.parse_args()
    ids = json.load(open(a.packets))
    expect = dict(e.split("=", 1) for e in a.expect)
    checks = []

    def check(ok, what):
        checks.append(ok)
        print(("PASS " if ok else "FAIL ") + what, flush=True)

    c = Conn(a.host, a.port, ids)
    c.send("minecraft:intention", varint(a.protocol) + string(a.host) + struct.pack(">H", a.port) + varint(2))
    c.state = "login"
    c.send("minecraft:hello", string(a.name) + uuid.uuid3(uuid.NAMESPACE_OID, "OfflinePlayer:" + a.name).bytes)

    offer = None
    jars = {}       # id -> bytearray
    totals = {}
    asked = set()
    errors = []
    pack_pushed = False
    deadline = time.time() + a.seconds
    said_hello = False
    play_since = None
    seen = 0
    pending_threshold = -1

    def jace(payload):
        c.send("minecraft:custom_payload", string("jace:mods") + payload)

    def jace_json(obj):
        jace(b"\x01" + json.dumps(obj).encode("utf-8"))

    while time.time() < deadline:
        if c.state == "play" and not said_hello and time.time() - play_since > 1.5:
            if not a.no_register:
                c.send("minecraft:custom_payload", string("minecraft:register") + b"jace:mods")
            jace_json({"type": "hello", "protocol": 1, "minecraft": a.minecraft, "mod": "fake-client", "hotwire": True})
            said_hello = True
            print("sent hello", flush=True)
        try:
            name, b = c.recv()
        except socket.timeout:
            continue
        seen += 1
        if seen <= 60 or (name not in ("minecraft:level_chunk_with_light", "minecraft:keep_alive") and seen <= 400):
            print("<", c.state, name, flush=True)
        if name in ("minecraft:login_compression", "minecraft:setup_compression"):
            # 26.x turns compression on only once the game says login_acknowledged
            pending_threshold = b.varint()
            c.pending = pending_threshold
        elif name == "minecraft:login_finished":
            c.send("minecraft:login_acknowledged")
            c.threshold = pending_threshold
            c.pending = -1
            c.state = "configuration"
            c.send("minecraft:custom_payload", string("minecraft:brand") + string("vanilla"))
            print("logged in", flush=True)
        elif name == "minecraft:custom_query":
            c.send("minecraft:custom_query_answer", varint(b.varint()) + b"\x00")
        elif name in ("minecraft:login_disconnect", "minecraft:disconnect"):
            print("disconnected by the server:", b.rest()[:300], flush=True)
            break
        elif name == "minecraft:select_known_packs":
            c.send("minecraft:select_known_packs", b.rest())
        elif name == "minecraft:keep_alive":
            c.send("minecraft:keep_alive", b.rest())
        elif name == "minecraft:ping":
            c.send("minecraft:pong", b.rest())
        elif name == "minecraft:resource_pack_push":
            pack = b.read(16)
            url = b.string()
            pack_pushed = True
            print("the server sent a resource pack:", url, flush=True)
            c.send("minecraft:resource_pack", pack + varint(3))  # accepted
            c.send("minecraft:resource_pack", pack + varint(0))  # loaded
        elif name == "minecraft:finish_configuration":
            c.send("minecraft:finish_configuration")
            c.state = "play"
            play_since = time.time()
            print("in the game", flush=True)
        elif name == "minecraft:start_configuration":
            c.send("minecraft:configuration_acknowledged")
            c.state = "configuration"
        elif name == "minecraft:custom_payload":
            channel = b.string()
            data = b.rest()
            if channel != "jace:mods":
                continue
            if data[:1] == b"\x01":
                msg = json.loads(data[1:].decode("utf-8"))
                if msg.get("type") == "offer":
                    offer = msg
                    print("offer:", json.dumps(msg, indent=1), flush=True)
                    for m in msg["mods"]:
                        if "url" not in m:
                            asked.add(m["id"])
                            jace_json({"type": "get", "id": m["id"]})
                    jace_json({"type": "get", "id": "no-such-mod"})
                elif msg.get("type") == "error":
                    errors.append(msg)
                    print("error from the server:", msg, flush=True)
            elif data[:1] == b"\x02":
                d = Buf(data[1:])
                mid = d.read(struct.unpack(">H", d.read(2))[0]).decode("utf-8")
                offset, total = struct.unpack(">qq", d.read(16))
                piece = d.rest()
                got = jars.setdefault(mid, bytearray())
                if offset != len(got):
                    check(False, "%s: piece at %d, expected %d" % (mid, offset, len(got)))
                got += piece
                totals[mid] = total
            if offer is not None and asked and all(len(jars.get(i, b"")) >= totals.get(i, 1 << 62) for i in asked) \
                    and any(e.get("id") == "no-such-mod" for e in errors):
                break

    check(offer is not None, "the server offered mods after hello")
    if offer:
        check(bool(offer.get("server")), "the offer names the server (%r)" % offer.get("server"))
        check(offer.get("pack") is not None, "the offer describes the resource pack (%r)" % offer.get("pack"))
        offered = [m["id"] for m in offer["mods"]]
        check("old-mod" not in offered, "a mod listed only for another Minecraft version isn't offered (%s)" % offered)
        check(any("url" in m for m in offer["mods"]), "a mod offered by link is in the offer")
        for m in offer["mods"]:
            check(bool(m.get("description")), "%s has a description" % m["id"])
            check(len(m.get("sha256", "")) == 64, "%s has a sha256" % m["id"])
            if "url" in m:
                check(m["url"].startswith("https://"), "%s is offered by an https link" % m["id"])
        for mid in asked:
            data = bytes(jars.get(mid, b""))
            want = next(m for m in offer["mods"] if m["id"] == mid)
            sha = hashlib.sha256(data).hexdigest()
            check(len(data) == totals.get(mid) == want.get("size"), "%s arrived whole (%d bytes)" % (mid, len(data)))
            check(sha == want["sha256"], "%s matches the offer's sha256" % mid)
            if mid in expect:
                check(sha == expect[mid], "%s is the file the server was given" % mid)
            jace_json({"type": "status", "id": mid, "result": "installed"})
        for mid in expect:
            check(mid in jars, "%s was sent" % mid)
    check(any(e.get("id") == "no-such-mod" for e in errors), "asking for a mod that isn't offered gets an error")
    check(pack_pushed, "the server's resource pack still reaches the game")
    time.sleep(1)
    c.s.close()
    print("ALL PASSED" if checks and all(checks) else "SOME CHECKS FAILED", flush=True)
    sys.exit(0 if checks and all(checks) else 1)

if __name__ == "__main__":
    main()
