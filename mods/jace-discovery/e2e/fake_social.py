"""Jace Social's Server Discovery API, faked for the in-game test (never shipped).

Answers the same shapes as /api/v1/discovery on Jace Social (server/lib/discovery.ts in the
jace-social repo). The token "test-moderator" is Jace, anything else is a player.
GET /_test/state says what the game sent: reports, decisions and servers added.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

REASONS = {
    "broken": "Doesn't work",
    "misleading": "Wrong or misleading",
    "inappropriate": "Not appropriate",
    "scam": "Scam, griefing or cheating",
    "other": "Something else",
}

servers = [
    {"id": "jace", "name": "Jace's Server", "address": "mcplay.jace.company", "description": "Jace's own server.", "popular": True, "by": "Jace", "added_at": ""},
    {"id": "hypixel", "name": "Hypixel", "address": "mc.hypixel.net", "description": "The biggest minigame server.", "popular": True, "by": "Jace", "added_at": ""},
    {"id": "wynncraft", "name": "Wynncraft", "address": "play.wynncraft.com", "description": "A big MMORPG with quests and dungeons.", "popular": True, "by": "Jace", "added_at": ""},
    {"id": "p-test", "name": "Jace Test Server", "address": "127.0.0.1:25565", "description": "The test's own Paper server.", "popular": False, "by": "Steve", "added_at": ""},
]
removed = [
    {"id": "minemen", "name": "Minemen Club", "address": "minemen.club", "description": "PvP practice.", "popular": True, "by": "Jace", "added_at": ""},
]
reports = []  # {server, name, reason, details}
edits = []  # "id:name:popular" for each change Jace saved
decisions = []
added = []
listed = {}  # token -> server id


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        sys.stderr.write("fake-social: " + fmt % args + "\n")

    def token(self):
        auth = self.headers.get("Authorization", "")
        return auth[7:] if auth.startswith("Bearer ") else None

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n) or b"{}") if n else {}

    def send(self, status, obj):
        data = json.dumps(obj).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def you(self):
        t = self.token()
        if not t:
            return None
        mod = t == "test-moderator"
        return {
            "uuid": "00000000000000000000000000000001" if mod else "00000000000000000000000000000002",
            "name": "okjacee" if mod else "Player",
            "moderator": mod,
            "listed": listed.get(t),
            "reported": [] if mod else [r["server"] for r in reports],
        }

    def shown(self, s, mod):
        out = dict(s)
        if mod:
            out["reports"] = sum(1 for r in reports if r["server"] == s["id"])
        return out

    def do_GET(self):
        you = self.you()
        mod = bool(you and you["moderator"])
        if self.path == "/_test/state":
            return self.send(200, {"reports": len(reports), "decisions": ",".join(decisions), "added": len(added), "edits": ",".join(edits)})
        if self.path == "/api/v1/discovery":
            out = {"servers": [self.shown(s, mod) for s in servers], "reasons": REASONS, "you": you}
            if mod:
                out["open_reports"] = len({r["server"] for r in reports})
                out["removed"] = removed
            return self.send(200, out)
        if self.path == "/api/v1/discovery/reports":
            if not mod:
                return self.send(403, {"error": "Only Jace can see reports"})
            rows = []
            for sid in dict.fromkeys(r["server"] for r in reports):
                s = next(x for x in servers if x["id"] == sid)
                said = [{"name": r["name"], "reason": r["reason"], "reason_text": REASONS[r["reason"]], "details": r["details"], "at": "2026-12-21T00:00:00Z"} for r in reports if r["server"] == sid]
                rows.append({"server": self.shown(s, True), "listed": True, "reports": said})
            return self.send(200, {"servers": rows})
        self.send(404, {"error": "Not found"})

    def do_POST(self):
        you = self.you()
        body = self.body()
        if self.path == "/api/v1/discovery":
            if not you:
                return self.send(401, {"error": "Sign in again from the game"})
            s = {"id": "p-new", "name": body.get("name"), "address": body.get("address"), "description": body.get("description", ""),
                 "popular": you["moderator"] and body.get("popular", True) is not False, "by": you["name"], "added_at": ""}
            servers.append(s)
            added.append(s)
            listed[self.token()] = s["id"]
            return self.send(200, {"server": s, "status": "listed"})
        parts = self.path.strip("/").split("/")
        if len(parts) == 5 and parts[:3] == ["api", "v1", "discovery"] and parts[4] == "report":
            if not you:
                return self.send(401, {"error": "Sign in again from the game"})
            if body.get("reason") not in REASONS:
                return self.send(400, {"error": "Pick why you're reporting it"})
            reports.append({"server": parts[3], "name": you["name"], "reason": body["reason"], "details": body.get("details", "")})
            return self.send(200, {"ok": True})
        if len(parts) == 5 and parts[:3] == ["api", "v1", "discovery"] and parts[4] == "decision":
            if not you or not you["moderator"]:
                return self.send(403, {"error": "Only Jace can decide that"})
            decisions.append(parts[3] + ":" + body.get("choice", ""))
            reports[:] = [r for r in reports if r["server"] != parts[3]]
            return self.send(200, {"ok": True, "status": "listed"})
        self.send(404, {"error": "Not found"})

    def do_PATCH(self):
        you = self.you()
        body = self.body()
        parts = self.path.strip("/").split("/")
        if len(parts) == 4 and parts[:3] == ["api", "v1", "discovery"]:
            if not you or not you["moderator"]:
                return self.send(403, {"error": "Only Jace can change servers"})
            s = next((x for x in servers if x["id"] == parts[3]), None)
            if not s:
                return self.send(404, {"error": "That server isn't in Server Discovery any more"})
            for k in ("name", "address", "description", "popular"):
                if k in body:
                    s[k] = body[k]
            edits.append(f'{s["id"]}:{s["name"]}:{"popular" if s["popular"] else "players"}')
            return self.send(200, {"server": s})
        self.send(404, {"error": "Not found"})

    def do_DELETE(self):
        self.send(200, {"ok": True})


ThreadingHTTPServer(("127.0.0.1", 8100), Handler).serve_forever()
