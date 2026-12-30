"""Loopback-only, in-memory Android UI fixtures. Never imports production data or credentials.

Build :androidApp:assembleFixture (com.wcwdfu.cannect.fixture) and run this script.
POST /__test__/state from the host to reset state or switch error/search/deletion scenarios.
Member APIs require a fixture WEASEL_SESSION issued by the PKCE exchange, never a state flag.
The fixture service is not packaged in the app and does not authenticate real users.
"""
import argparse
import copy
import json
import base64
import hashlib
import secrets
import math
import re
import threading
import time
import uuid
from email import policy
from email.parser import BytesParser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from http.cookies import SimpleCookie, CookieError
from urllib.parse import parse_qs, urlsplit, urlencode

LOCK = threading.RLock()
STATE = {"authenticated": False, "error": False, "search": "SUCCEEDED", "requests": [], "blocks": [], "comments": [], "deletionStatus": "PENDING", "journalConnection": "ACTIVE", "nextPostId": 202, "nextCommentId": 800}
LOGIN = {}
SESSIONS = {}
DELETIONS = {}
ATTACHMENTS = {}
MAX_BODY_BYTES = 9 * 1024 * 1024
CALLBACK = "com.wcwdfu.cannect://auth/callback"
USER = {"userId": "7", "email": "qa@example.invalid", "nickname": "QA Trader", "name": "QA Trader", "role": "USER", "accountTier": "FREE"}
LISTING = {"id": "binance-perp-btcusdt", "symbol": "BTCUSDT", "displayName": "BTC/USDT Perp", "exchange": "BINANCE", "currency": "USDT", "status": "TRADING", "supportedTimeframes": ["5m", "15m", "1h", "4h", "1d"]}


def document(text):
    return {"type": "doc", "content": [{"type": "paragraph", "content": [{"type": "text", "text": line}]} for line in text.split("\n")]}


def post(identity, title, author="8"):
    text = "A controlled local fixture. No production content."
    return {"id": str(identity), "category": "free", "title": title, "author": {"id": author, "name": "QA Author"}, "contentDocument": document(text), "contentText": text, "contentSchemaVersion": 1, "imageAttachments": [], "createdAt": "2026-11-15T10:00:00Z", "viewCount": 10, "commentCount": 0, "likeCount": 2, "dislikeCount": 0, "isAuthor": author == "7", "isBookmarked": False}


STATE["posts"] = [post(101, "Market discussion fixture"), post(102, "My editable fixture", "7")]
EPISODE = {"id": 301, "symbol": "BTCUSDT", "positionSide": "LONG", "direction": "LONG", "status": "CLOSED", "openedAt": "2026-11-14T03:00:00Z", "closedAt": "2026-11-14T05:00:00Z", "averageEntryPrice": "60000.00000000", "averageExitPrice": "61000.00000000", "entryQuantity": "0.01000000", "exitQuantity": "0.01000000", "fillCount": 2, "realizedPnl": "10.00000000", "commission": "0.48400000", "fundingFee": "0", "netPnl": "9.51600000", "pnlAsset": "USDT", "financialsComplete": True, "outcome": "PROFIT", "memo": "Fixture memo", "important": False, "hidden": False}
INITIAL_STATE = copy.deepcopy(STATE)
INITIAL_USER = copy.deepcopy(USER)
INITIAL_EPISODE = copy.deepcopy(EPISODE)


def reset_fixture():
    for mapping in (LOGIN, SESSIONS, DELETIONS, ATTACHMENTS, STATE, USER, EPISODE): mapping.clear()
    STATE.update(copy.deepcopy(INITIAL_STATE))
    USER.update(copy.deepcopy(INITIAL_USER))
    EPISODE.update(copy.deepcopy(INITIAL_EPISODE))


def valid_proof(body, purpose):
    fields = ("code", "state", "redirectUri", "codeVerifier")
    if not LOGIN or any(not isinstance(body.get(field), str) or not body[field].isascii() for field in fields): return False
    verifier = body["codeVerifier"]
    if not re.fullmatch(r"[A-Za-z0-9._~-]{43,128}", verifier): return False
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
    return (LOGIN.get("purpose") == purpose and time.time() <= LOGIN.get("expires", 0)
            and secrets.compare_digest(body["code"], LOGIN.get("code", ""))
            and secrets.compare_digest(body["state"], LOGIN.get("state", ""))
            and body["redirectUri"] == LOGIN.get("redirect")
            and secrets.compare_digest(challenge, LOGIN.get("challenge", "")))


def multipart_file(raw, content_type):
    message = BytesParser(policy=policy.default).parsebytes(b"Content-Type: " + content_type.encode("ascii") + b"\r\nMIME-Version: 1.0\r\n\r\n" + raw)
    if not message.is_multipart(): raise ValueError("Expected multipart/form-data")
    files = [part for part in message.iter_parts() if part.get_filename() is not None]
    if len(files) != 1 or files[0].get_param("name", header="content-disposition") != "file": raise ValueError("Upload one file part")
    part = files[0]
    content = part.get_payload(decode=True) or b""
    mime = part.get_content_type()
    png = content.startswith(b"\x89PNG\r\n\x1a\n")
    jpeg = content.startswith(b"\xff\xd8\xff")
    if not ((mime == "image/png" and png) or (mime == "image/jpeg" and jpeg)): raise ValueError("Expected PNG or JPEG bytes")
    if not content or len(content) > 8 * 1024 * 1024: raise ValueError("Image exceeds fixture upload limit")
    filename = part.get_filename().replace("\\", "/").rsplit("/", 1)[-1][:200] or "chart.png"
    return filename, mime, content


def attachment_metadata(item):
    return {key: item[key] for key in ("id", "fileName", "url", "contentType", "size")}


def bind_attachments(item, body):
    ids = body.get("attachmentIds", [attachment["id"] for attachment in item.get("imageAttachments", [])])
    if not isinstance(ids, list) or len(ids) > 5 or any(not isinstance(identity, str) for identity in ids) or len(set(ids)) != len(ids): return "COMMUNITY_ATTACHMENT_INVALID", 400
    if any(identity not in ATTACHMENTS for identity in ids): return "COMMUNITY_ATTACHMENT_NOT_FOUND", 404
    if any(ATTACHMENTS[identity]["postId"] not in (None, item["id"]) for identity in ids): return "COMMUNITY_ATTACHMENT_ALREADY_ATTACHED", 409
    if sum(ATTACHMENTS[identity]["size"] for identity in ids) > 10 * 1024 * 1024: return "COMMUNITY_ATTACHMENT_TOTAL_TOO_LARGE", 400
    for attachment in ATTACHMENTS.values():
        if attachment["postId"] == item["id"] and attachment["id"] not in ids: attachment["postId"] = None
    for identity in ids: ATTACHMENTS[identity]["postId"] = item["id"]
    item["imageAttachments"] = [attachment_metadata(ATTACHMENTS[identity]) for identity in ids]
    return None


def document_text(value):
    if not isinstance(value, dict): return ""
    if value.get("type") == "text": return str(value.get("text", ""))
    separator = "\n" if value.get("type") == "doc" else ""
    return separator.join(document_text(child) for child in value.get("content", []) if isinstance(child, dict))


def page(items, query):
    current = max(1, int(query.get("page", ["1"])[0]))
    size = max(1, int(query.get("size", ["15"])[0]))
    return {"items": items[(current - 1) * size:current * size], "page": current, "pageSize": size, "totalItems": len(items), "totalPages": math.ceil(len(items) / size), "hasPrevious": current > 1, "hasNext": current * size < len(items)}


def search_result():
    status = STATE["search"]
    matches = [{"rank": 1, "similarityScore": 0.912, "candidateListing": {"listingId": LISTING["id"], "symbol": "BTCUSDT", "exchange": "BINANCE"}, "chartTarget": {"listingId": LISTING["id"], "timeframe": "1h", "startTime": 1794528000, "endTime": 1794700800}}] if status == "SUCCEEDED" else []
    pattern = {"symbol": "MAGMAUSDT", "exchange": None, "timeframe": "1d", "extractionMethod": "database_with_image_tail"} if matches else None
    return {"requestId": 501, "status": status, "inputPattern": pattern, "resultSet": {"chartPreviewLimit": 4, "resultCount": len(matches), "results": matches}, "missingFields": ["symbol"] if status == "NEEDS_INPUT" else [], "warnings": []}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *args): pass

    def reply(self, payload=None, status=200, cookie=False, cookies=()):
        data = b"" if status == 204 else json.dumps(payload, ensure_ascii=False).encode()
        self.reply_bytes(data, "application/json; charset=utf-8", status, (("XSRF-TOKEN=fixture-csrf; Path=/; SameSite=Lax",) if cookie else ()) + tuple(cookies))

    def reply_bytes(self, data, content_type, status=200, cookies=()):
        # Short-lived loopback connections avoid emulator NAT idle-connection reuse across browser handoffs.
        self.close_connection = True
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        if self.close_connection: self.send_header("Connection", "close")
        for cookie in cookies: self.send_header("Set-Cookie", cookie)
        self.end_headers()
        self.wfile.write(data)

    def session_id(self):
        cookies = SimpleCookie()
        try: cookies.load(self.headers.get("Cookie", ""))
        except CookieError: return None
        cookie = cookies.get("WEASEL_SESSION")
        if cookie is None: return None
        session = SESSIONS.get(cookie.value)
        if session is None or session["expires"] < time.time(): return None
        return cookie.value

    def read_body(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            chunks, total = [], 0
            while True:
                line = self.rfile.readline(128)
                size = int(line.split(b";", 1)[0].strip(), 16)
                if size == 0:
                    while self.rfile.readline(8192) not in (b"\r\n", b"\n", b""): pass
                    return b"".join(chunks)
                total += size
                if size < 0 or total > MAX_BODY_BYTES: raise ValueError("Body too large")
                chunk = self.rfile.read(size)
                if len(chunk) != size or self.rfile.read(2) != b"\r\n": raise ValueError("Invalid chunk")
                chunks.append(chunk)
        size = int(self.headers.get("Content-Length", "0"))
        if size < 0 or size > MAX_BODY_BYTES: raise ValueError("Body too large")
        return self.rfile.read(size)

    def do_GET(self): self.route()
    def do_POST(self): self.route()
    def do_PATCH(self): self.route()
    def do_PUT(self): self.route()
    def do_DELETE(self): self.route()

    def route(self):
        parsed = urlsplit(self.path)
        path, query = parsed.path, parse_qs(parsed.query)
        method = self.command
        print(f"fixture request {method} {path}", flush=True)
        try:
            raw = self.read_body()
            body = json.loads(raw) if raw and "application/json" in self.headers.get("Content-Type", "") else {}
            if not isinstance(body, dict): raise ValueError("Expected JSON object")
        except (ValueError, UnicodeDecodeError):
            self.close_connection = True
            return self.reply({"code": "FIXTURE_INVALID_REQUEST"}, 400)
        with LOCK:
            if path == "/__test__/state":
                if method == "POST":
                    if body.get("reset") is True: reset_fixture()
                    if body.get("authenticated") is False: SESSIONS.clear()
                    if isinstance(body.get("error"), bool): STATE["error"] = body["error"]
                    if body.get("search") in {"SUCCEEDED", "NOT_FOUND", "NEEDS_INPUT"}: STATE["search"] = body["search"]
                    if body.get("deletionStatus") in {"PENDING", "COMPLETED"}:
                        STATE["deletionStatus"] = body["deletionStatus"]
                        for receipt in DELETIONS: DELETIONS[receipt] = body["deletionStatus"]
                STATE["authenticated"] = bool(SESSIONS)
                snapshot = {key: value for key, value in STATE.items() if key not in {"posts", "comments"}}
                return self.reply({**snapshot, "fixture": "cannect-mobile-fixture-v1", "sessions": len(SESSIONS), "attachments": [{**attachment_metadata(item), "postId": item["postId"]} for item in ATTACHMENTS.values()]})
            if path == "/__test__/callback": return self.reply({"url": LOGIN.get("callback")})
            STATE["requests"].append({"method": method, "path": path})
            STATE["requests"] = STATE["requests"][-500:]
            if STATE["error"]: return self.reply({"code": "QA_UNAVAILABLE", "message": "Fixture server temporarily unavailable"}, 503)
            if method != "GET" and self.headers.get("X-XSRF-TOKEN") != "fixture-csrf": return self.reply({"code": "CSRF_INVALID", "message": "Missing fixture CSRF"}, 403)
            if path == "/api/v1/public/ping": return self.reply({"status": "ok"}, cookie=True)
            if path == "/api/v1/auth/mobile/authorize":
                if method != "GET": return self.reply({"code": "METHOD_NOT_ALLOWED"}, 405)
                code = secrets.token_urlsafe(32)
                state = query.get("state", [""])[0]
                redirect = query.get("redirect_uri", [""])[0]
                challenge = query.get("code_challenge", [""])[0]
                purpose = query.get("purpose", ["login"])[0]
                if redirect != CALLBACK or not state or not state.isascii() or len(state) > 512 or purpose not in {"login", "account_deletion"} or query.get("code_challenge_method") != ["S256"] or not re.fullmatch(r"[A-Za-z0-9_-]{43}", challenge): return self.reply({"code": "MOBILE_AUTH_INVALID_REQUEST"}, 400)
                LOGIN.update(code=code, state=state, redirect=redirect, challenge=challenge, purpose=purpose, expires=time.time() + 600, callback=f"{redirect}?{urlencode({'code': code, 'state': state})}")
                return self.reply({"fixture": "Local OAuth provider substitute. Use the test callback to return to Cannect."})
            if path == "/api/v1/auth/mobile/exchange":
                if method != "POST": return self.reply({"code": "METHOD_NOT_ALLOWED"}, 405)
                if not valid_proof(body, "login"): return self.reply({"code": "MOBILE_AUTH_INVALID_EXCHANGE"}, 400)
                LOGIN.clear()
                session = secrets.token_urlsafe(32)
                SESSIONS[session] = {"userId": USER["userId"], "expires": time.time() + 3600}
                STATE["authenticated"] = True
                return self.reply(status=204, cookies=(f"WEASEL_SESSION={session}; Path=/; Max-Age=3600; HttpOnly; SameSite=Lax",))
            if path == "/api/v1/auth/account-deletion/status":
                if method != "GET": return self.reply({"code": "METHOD_NOT_ALLOWED"}, 405)
                receipt = self.headers.get("X-Account-Deletion-Receipt", "")
                if receipt not in DELETIONS: return self.reply({"code": "ACCOUNT_DELETION_RECEIPT_NOT_FOUND"}, 404)
                return self.reply({"status": DELETIONS[receipt]})
            if path == "/api/v1/auth/me":
                if self.session_id() is None: return self.reply({"code": "UNAUTHORIZED"}, 401)
                if method == "DELETE":
                    if body.get("confirmation") != "DELETE_MY_ACCOUNT" or not valid_proof(body, "account_deletion"): return self.reply({"code": "ACCOUNT_DELETION_INVALID_PROOF"}, 400)
                    LOGIN.clear()
                    receipt = secrets.token_urlsafe(32)
                    DELETIONS[receipt] = "PENDING"
                    STATE["deletionStatus"] = "PENDING"
                    SESSIONS.clear()
                    STATE["authenticated"] = False
                    return self.reply({"status": "PENDING", "receipt": receipt}, 202, cookies=("WEASEL_SESSION=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax",))
                if method == "PATCH": USER.update({key: value for key, value in body.items() if key in {"nickname", "phoneNumber"}})
                return self.reply(USER)
            if path == "/api/v1/auth/logout":
                if method != "POST": return self.reply({"code": "METHOD_NOT_ALLOWED"}, 405)
                SESSIONS.pop(self.session_id(), None)
                STATE["authenticated"] = bool(SESSIONS)
                return self.reply(status=204, cookies=("WEASEL_SESSION=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax",))
            if path == "/api/v1/market/catalog": return self.reply({"defaultListingId": LISTING["id"], "assetClasses": [], "symbols": [LISTING, {**LISTING, "id": "binance-perp-ethusdt", "symbol": "ETHUSDT", "displayName": "ETH/USDT Perp"}]})
            if path.startswith("/api/v1/market/candles"):
                candles = []
                for i in range(200):
                    value = 60000 + math.sin(i / 7) * 900 + i * 10
                    candles.append({"time": 1794000000 + i * 3600, "open": str(value), "close": str(value + 130 * math.sin(i)), "high": str(value + 210), "low": str(value - 210), "volume": str(100 + i)})
                return self.reply({"listingId": query.get("listingId", [LISTING["id"]])[0], "symbol": "BTCUSDT", "timeframe": query.get("timeframe", ["1h"])[0], "candles": candles})
            if path == "/api/v1/public/chart-search/session": return self.reply({"cookieMaxRequests": 10, "ipMaxRequests": 30, "windowSeconds": 3600, "maxImageBytes": 8388608, "maxPixelCount": 16000000, "timeoutSeconds": 120})
            if path == "/api/v1/public/chart-search": return self.reply(search_result())
            if path.startswith("/api/v1/trading-journal") or path.startswith("/api/v1/chat"):
                if self.session_id() is None: return self.reply({"code": "UNAUTHORIZED"}, 401)
            if path == "/api/v1/trading-journal/connection":
                if method == "DELETE":
                    STATE["journalConnection"] = "DISCONNECTED"
                    return self.reply(status=204)
                if method == "POST": STATE["journalConnection"] = "ACTIVE"
                return self.reply({"status": STATE["journalConnection"], "apiKeyFingerprint": "fixture-only", "journalTier": "FREE", "limits": {"historyYears": 3, "maxFills": 50000, "maxLedgerEvents": 100000}, "storedFills": 2, "storedFinancialEvents": 0})
            if path == "/api/v1/trading-journal/episodes": return self.reply(page([EPISODE], query))
            if path == "/api/v1/trading-journal/episodes/301/memo":
                EPISODE["memo"] = body.get("memo", "")
                return self.reply(EPISODE)
            if path == "/api/v1/trading-journal/episodes/301":
                if method == "PATCH": EPISODE.update(body)
                return self.reply({"episode": EPISODE, "events": [], "actions": []})
            if path == "/api/v1/trading-journal/summary":
                stats = {"tradeCount": 1, "winningTradeCount": 1, "losingTradeCount": 0, "winRate": "100", "incompleteFinancialTradeCount": 0}
                return self.reply({"realizedPnl": "10", "commission": "0.484", "fundingFee": "0", "deposits": "0", "withdrawals": "0", "netChange": "9.516", "tradeStatistics": {"total": stats, "longTrades": stats, "shortTrades": {**stats, "tradeCount": 0, "winningTradeCount": 0, "winRate": None}}})
            if path.startswith("/api/v1/trading-journal/sync"): return self.reply({"syncId": "fixture-sync", "status": "SUCCEEDED", "completedWindows": 1, "totalWindows": 1, "importedFills": 0, "importedLedgerEvents": 0})
            if path == "/api/v1/chat/threads":
                if method == "POST": return self.reply({"id": 601, "title": "Fixture search"}, 201)
                return self.reply({"threads": [{"id": 601, "title": "Fixture search", "messageCount": 2}]})
            if path == "/api/v1/chat/threads/601/messages": return self.reply({"messages": [{"id": 701, "role": "USER", "content": "Local chart fixture"}, {"id": 702, "role": "ASSISTANT", "contentJson": search_result()}]})
            prefix = "/api/v1/community"
            if path.startswith(prefix):
                route = path[len(prefix):]
                if (method != "GET" or route.startswith("/me/")) and self.session_id() is None: return self.reply({"code": "UNAUTHORIZED"}, 401)
                if route == "/attachments/images" and method == "POST":
                    try: filename, mime, content = multipart_file(raw, self.headers.get("Content-Type", ""))
                    except (ValueError, UnicodeError): return self.reply({"code": "COMMUNITY_ATTACHMENT_INVALID_IMAGE"}, 400)
                    identity = str(uuid.uuid4())
                    image = {"id": identity, "fileName": filename, "contentType": mime, "size": len(content), "url": f"http://10.0.2.2:{self.server.server_port}/api/v1/community/attachments/images/{identity}/content", "bytes": content, "postId": None}
                    ATTACHMENTS[identity] = image
                    return self.reply(attachment_metadata(image), 201)
                attachment_route = re.fullmatch(r"/attachments/images/([0-9a-fA-F-]{36})(/content)?", route)
                if attachment_route:
                    attachment = ATTACHMENTS.get(attachment_route[1])
                    if attachment is None: return self.reply({"code": "COMMUNITY_ATTACHMENT_NOT_FOUND"}, 404)
                    if method == "GET" and attachment_route[2] == "/content": return self.reply_bytes(attachment["bytes"], attachment["contentType"])
                    if method == "DELETE" and attachment_route[2] is None:
                        if attachment["postId"] is not None: return self.reply({"code": "COMMUNITY_ATTACHMENT_ALREADY_ATTACHED"}, 409)
                        del ATTACHMENTS[attachment["id"]]
                        return self.reply(status=204)
                    return self.reply({"code": "METHOD_NOT_ALLOWED"}, 405)
                if route == "/me/blocks": return self.reply(page([{"user": {"id": identity, "name": "QA Author", "role": "member"}, "createdAt": "2026-11-15T00:00:00Z"} for identity in STATE["blocks"]], query))
                if route.startswith("/blocks/"):
                    identity = route.rsplit("/", 1)[1]
                    if method == "PUT" and identity not in STATE["blocks"]: STATE["blocks"].append(identity)
                    if method == "DELETE" and identity in STATE["blocks"]: STATE["blocks"].remove(identity)
                    return self.reply(status=204)
                if route.endswith("/reports"): return self.reply({"id": "1", "status": "OPEN"})
                comment_route = re.fullmatch(r"/comments/(\d+)(/reaction)?", route)
                if comment_route:
                    comment = next((entry for entry in STATE["comments"] if entry["id"] == comment_route[1]), None)
                    if comment is None: return self.reply({"code": "COMMUNITY_COMMENT_NOT_FOUND"}, 404)
                    if comment_route[2] == "/reaction":
                        comment["myReaction"] = body.get("reaction") if method != "DELETE" else None
                        return self.reply(comment)
                    if method == "PATCH": comment["content"] = body.get("content", "")
                    if method == "DELETE":
                        STATE["comments"].remove(comment)
                        parent = next((item for item in STATE["posts"] if item["id"] == comment["postId"]), None)
                        if parent: parent["commentCount"] = max(0, parent["commentCount"] - 1)
                        return self.reply(status=204)
                    return self.reply(comment)
                if route == "/posts" and method == "POST":
                    if not isinstance(body.get("title"), str) or not body["title"].strip(): return self.reply({"code": "COMMUNITY_INVALID_TITLE"}, 400)
                    item = post(STATE["nextPostId"], body["title"], "7")
                    problem = bind_attachments(item, body)
                    if problem: return self.reply({"code": problem[0]}, problem[1])
                    item.update(body)
                    item["contentText"] = document_text(item.get("contentDocument"))
                    STATE["posts"].insert(0, item)
                    STATE["nextPostId"] += 1
                    return self.reply(item, 201)
                if route == "/posts" or route.startswith("/me/"):
                    items = [item for item in STATE["posts"] if item["author"]["id"] not in STATE["blocks"]]
                    if route == "/me/posts": items = [item for item in items if item["author"]["id"] == "7"]
                    if route == "/me/bookmarks": items = [item for item in items if item["isBookmarked"]]
                    if route == "/me/comments": items = STATE["comments"]
                    if query.get("category"): items = [item for item in items if item.get("category") == query["category"][0]]
                    return self.reply(page(items, query))
                match = re.fullmatch(r"/posts/(\d+)(/.*)?", route)
                if match:
                    item = next((item for item in STATE["posts"] if item["id"] == match[1]), None)
                    if item is None: return self.reply({"code": "COMMUNITY_POST_NOT_FOUND"}, 404)
                    suffix = match[2]
                    if not suffix and method in {"PATCH", "DELETE"} and item["author"]["id"] != "7": return self.reply({"code": "COMMUNITY_FORBIDDEN"}, 403)
                    if suffix == "/comments":
                        if method == "POST":
                            STATE["comments"].append({"id": str(STATE["nextCommentId"]), "postId": item["id"], "author": {"id": "7", "name": "QA Trader"}, "content": body["content"], "parentCommentId": body.get("parentCommentId"), "isAuthor": True, "createdAt": "2026-11-15T10:00:00Z"})
                            STATE["nextCommentId"] += 1
                            item["commentCount"] += 1
                        return self.reply([comment for comment in STATE["comments"] if comment["postId"] == item["id"]])
                    if suffix == "/bookmark": item["isBookmarked"] = method != "DELETE"
                    if suffix == "/reaction": item["myReaction"] = body.get("reaction")
                    if method == "PATCH":
                        problem = bind_attachments(item, body)
                        if problem: return self.reply({"code": problem[0]}, problem[1])
                        item.update(body)
                        item["contentText"] = document_text(item.get("contentDocument"))
                    if method == "DELETE" and not suffix:
                        for attachment in ATTACHMENTS.values():
                            if attachment["postId"] == item["id"]: attachment["postId"] = None
                        STATE["posts"].remove(item)
                        return self.reply(status=204)
                    return self.reply(item)
            self.reply({"code": "FIXTURE_ROUTE_MISSING", "message": path}, 404)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=18080)
    args = parser.parse_args()
    print(f"Cannect local fixtures: http://127.0.0.1:{args.port}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()
