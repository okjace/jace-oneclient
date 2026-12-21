#!/usr/bin/env python3
"""A stand-in player for testing Jace Trolls without running Minecraft.

It joins like a game does, answers keep-alives, and walks back and forth one step per game tick,
like a player holding a movement key. Like 26.3's game it sends at most one position per tick,
ends each tick with client_tick_end, and answers a teleport on the next tick with
accept_teleportation (which carries the position). It counts every packet it sends, so the test can show how close a
troll gets to Paper's packet limit (by default 500 packets in 7 seconds).

usage: fake_player.py --packets packets.json --protocol N [--seconds 90] [--log server.log]
With --log it reports the packets sent while Freeze ran (between the TROLLTEST FREEZE lines).
"""
import argparse, json, os, socket, struct, sys, threading, time, uuid

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "jace-server-mods", "server-plugin", "test"))
from fake_client import Conn, varint, string  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--packets", required=True)
    ap.add_argument("--protocol", type=int, required=True)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=25565)
    ap.add_argument("--name", default="JaceTester")
    ap.add_argument("--seconds", type=int, default=90)
    ap.add_argument("--log", help="the server log, to line up Freeze with the packet counts")
    ap.add_argument("--out", help="write the per-second counts here as JSON")
    ap.add_argument("--late-compression", action="store_true", help="for 26.4 and newer")
    ap.add_argument("--say-file", help="commands to type: each new line starting with / is sent like the game sends a typed command")
    a = ap.parse_args()
    ids = json.load(open(a.packets))

    c = Conn(a.host, a.port, ids)
    lock = threading.Lock()
    sent = []            # time of every packet sent while playing
    teleports = []       # time of every teleport the server sent
    state = {"pos": None, "yaw": 0.0, "pitch": 0.0, "play": False, "closed": None}

    def send(name, body=b"", count=True):
        with lock:
            c.send(name, body)
            if count and state["play"]:
                sent.append(time.time())

    def move_body():
        x, y, z = state["pos"]
        return struct.pack(">dddff", x, y, z, state["yaw"], state["pitch"]) + b"\x01"

    send("minecraft:intention", varint(a.protocol) + string(a.host) + struct.pack(">H", a.port) + varint(2), False)
    c.state = "login"
    send("minecraft:hello", string(a.name) + uuid.uuid3(uuid.NAMESPACE_OID, "OfflinePlayer:" + a.name).bytes, False)
    pending = [-1]
    seen = []
    queue = []  # teleports to answer on the next game tick, like the game does

    def reader():
        try:
            while True:
                try:
                    name, b = c.recv()
                except socket.timeout:
                    continue
                if state["play"] and len(seen) < 60 and name not in ("minecraft:level_chunk_with_light",):
                    seen.append(name)
                    print("<", name, flush=True)
                if name == "minecraft:system_chat":
                    raw = b.rest()
                    txt = "".join(ch if 32 <= ord(ch) < 127 else " " for ch in raw.decode("utf-8", "replace"))
                    print("CHAT>", " ".join(txt.split())[:300], flush=True)
                if name in ("minecraft:login_compression", "minecraft:setup_compression"):
                    # 26.3 turns compression on at once (newer versions wait for login_acknowledged)
                    pending[0] = b.varint()
                    if not a.late_compression:
                        c.threshold = pending[0]
                elif name == "minecraft:login_finished":
                    send("minecraft:login_acknowledged", b"", False)
                    c.threshold = pending[0]
                    c.state = "configuration"
                    send("minecraft:custom_payload", string("minecraft:brand") + string("vanilla"), False)
                elif name == "minecraft:custom_query":
                    send("minecraft:custom_query_answer", varint(b.varint()) + b"\x00", False)
                elif name in ("minecraft:login_disconnect", "minecraft:disconnect"):
                    state["closed"] = "disconnected by the server: %r" % b.rest()[:300]
                    return
                elif name == "minecraft:select_known_packs":
                    send("minecraft:select_known_packs", b.rest(), False)
                elif name == "minecraft:keep_alive":
                    send("minecraft:keep_alive", b.rest())
                elif name == "minecraft:ping":
                    send("minecraft:pong", b.rest())
                elif name == "minecraft:resource_pack_push":
                    pack = b.read(16)
                    send("minecraft:resource_pack", pack + varint(3), False)
                    send("minecraft:resource_pack", pack + varint(0), False)
                elif name == "minecraft:finish_configuration":
                    send("minecraft:finish_configuration", b"", False)
                    c.state = "play"
                    state["play"] = True
                    print("in the game", flush=True)
                elif name == "minecraft:start_configuration":
                    state["play"] = False
                    send("minecraft:configuration_acknowledged", b"", False)
                    c.state = "configuration"
                elif name == "minecraft:respawn":
                    state["pos"] = None  # wait for the server to say where we are in the new world
                elif name == "minecraft:player_position":
                    tid = b.varint()
                    x, y, z, dx, dy, dz = struct.unpack(">dddddd", b.read(48))
                    yaw, pitch = struct.unpack(">ff", b.read(8))
                    flags = struct.unpack(">i", b.read(4))[0]
                    teleports.append(time.time())
                    with lock:
                        queue.append((tid, x, y, z, yaw, pitch, flags))
        except Exception as e:  # noqa: BLE001
            state["closed"] = "connection ended: %s" % e

    threading.Thread(target=reader, daemon=True).start()
    deadline = time.time() + a.seconds
    tick = 0
    next_tick = time.time()
    said = os.path.getsize(a.say_file) if a.say_file and os.path.exists(a.say_file) else 0
    # One loop is one game tick (50 ms). Since 26.3 the server allows one position per tick, and
    # the game ends every tick with client_tick_end. A teleport is answered on the next tick with
    # accept_teleportation, which carries the position, so that tick sends no move of its own.
    while time.time() < deadline and not state["closed"]:
        next_tick += 0.05
        time.sleep(max(0, next_tick - time.time()))
        if not state["play"]:
            continue
        try:
            with lock:
                tp = queue.pop(0) if queue else None
            if tp:
                tid, x, y, z, yaw, pitch, flags = tp
                old = state["pos"] or (0.0, 0.0, 0.0)
                state["pos"] = (old[0] + x if flags & 1 else x, old[1] + y if flags & 2 else y, old[2] + z if flags & 4 else z)
                state["yaw"] = state["yaw"] + yaw if flags & 8 else yaw
                state["pitch"] = state["pitch"] + pitch if flags & 16 else pitch
                if len(teleports) <= 3:
                    print("teleport", tid, state["pos"], flush=True)
                send("minecraft:accept_teleportation", varint(tid) + struct.pack(">dddff", *state["pos"], state["yaw"], state["pitch"]))
                state.setdefault("load_at", time.time() + 2)
            if a.say_file and state.get("loaded") and os.path.exists(a.say_file) and os.path.getsize(a.say_file) > said:
                with open(a.say_file) as fh:
                    fh.seek(said)
                    new = fh.read()
                said += len(new.encode())
                for line in new.splitlines():
                    if line.startswith("/"):
                        print("typed", line, flush=True)
                        send("minecraft:chat_command", string(line[1:]))
            if tp is None and state["pos"] is not None and state.get("loaded"):
                tick += 1
                # Walk 0.2 blocks a tick (normal walking speed), 20 ticks one way and 20 back.
                x, y, z = state["pos"]
                step = 0.2 if (tick // 20) % 2 == 0 else -0.2
                state["pos"] = (x + step, y, z)
                send("minecraft:move_player_pos_rot", move_body())
            elif tp is None and state["pos"] is not None and time.time() >= state.get("load_at", 1e18):
                state["loaded"] = True
                send("minecraft:player_loaded")
            send("minecraft:client_tick_end")
        except OSError as e:
            state["closed"] = "send failed: %s" % e
    print(state["closed"] or "stayed connected for %d seconds" % a.seconds, flush=True)

    start = sent[0] if sent else time.time()
    per_sec = {}
    for t in sent:
        per_sec[int(t - start)] = per_sec.get(int(t - start), 0) + 1
    tps = {}
    for t in teleports:
        tps[int(t - start)] = tps.get(int(t - start), 0) + 1
    secs = range(0, (max(per_sec) + 1) if per_sec else 0)
    worst7 = max((sum(per_sec.get(s + i, 0) for i in range(7)) for s in secs), default=0)
    print("packets sent per second:", [per_sec.get(s, 0) for s in secs], flush=True)
    print("teleports received per second:", [tps.get(s, 0) for s in secs], flush=True)
    print("most packets sent in any 7 seconds: %d (Paper kicks at 500)" % worst7, flush=True)
    if a.out:
        json.dump({"per_sec": [per_sec.get(s, 0) for s in secs], "teleports": [tps.get(s, 0) for s in secs], "worst7": worst7,
                   "start": start, "closed": state["closed"]}, open(a.out, "w"))
    sys.exit(1 if state["closed"] and "stayed" not in state["closed"] else 0)


if __name__ == "__main__":
    main()
