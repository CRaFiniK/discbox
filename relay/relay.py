#!/usr/bin/env python3
"""Релей совместной прослушки Discbox.

Почему релей: раньше хост поднимал HTTP-сервер у себя и гость шёл на его
IP:порт, поэтому сеанс работал только в одной локальной сети или через VPN.
Здесь хост сам выкладывает состояние и байты трека, а гость читает их с этого
адреса — нужен только код приглашения.

Протокол (совпадает по полям с прежним /sync мода):

    POST /state?code=CODE   JSON состояния от хоста, ответ {"listeners": N}
    POST /audio?code=CODE&provider=P&id=I   тело — MP3, ответ {"bytes": N}
    GET  /sync?code=CODE    состояние сеанса
    GET  /audio?code=CODE&provider=P&id=I   MP3 текущего трека
    POST /end?code=CODE     хост закрыл сеанс
    GET  /health            проверка живости

Сеанс живёт, пока хост присылает /state (раз в секунду). Без обновлений
дольше ROOM_TTL комната и её файл удаляются.
"""

import json
import os
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LISTEN = os.environ.get("LISTEN", "10.200.1.2")
PORT = int(os.environ.get("PORT", "8610"))
HERE = os.path.dirname(os.path.abspath(__file__))
ROOMS_DIR = os.path.join(HERE, "rooms")

# Сколько хост может молчать, прежде чем сеанс считается брошенным.
ROOM_TTL = 60.0
# Слушатель считается активным столько секунд после последнего запроса.
LISTENER_TTL = 12.0
# Больше одного запроса не примет прокси хостинга (лимит 12 МБ на загрузку).
MAX_AUDIO = 12 * 1024 * 1024
CODE_LEN = 6
CHUNK = 64 * 1024

_lock = threading.Lock()
_rooms = {}


def _valid_code(code):
    return bool(code) and len(code) == CODE_LEN and code.isalnum()


class Room:
    def __init__(self, code):
        self.code = code
        self.host = ""
        self.version = ""
        self.playing = False
        self.position = 0.0
        self.track = None
        self.audio_path = None
        self.audio_key = ""
        self.updated = time.time()
        self.listeners = {}

    def touch(self):
        self.updated = time.time()

    def expired(self):
        return time.time() - self.updated > ROOM_TTL

    def see_listener(self, ip):
        now = time.time()
        self.listeners = {k: v for k, v in self.listeners.items() if now - v <= LISTENER_TTL}
        self.listeners[ip] = now

    def listener_count(self):
        now = time.time()
        return sum(1 for seen in self.listeners.values() if now - seen <= LISTENER_TTL)

    def drop_audio(self):
        if self.audio_path:
            try:
                os.remove(self.audio_path)
            except OSError:
                pass
        self.audio_path = None
        self.audio_key = ""

    def state_json(self):
        return {
            "host": self.host,
            "version": self.version,
            "playing": self.playing,
            "position": self.position,
            "track": self.track,
            "listeners": self.listener_count(),
        }


def _room(code, create=False):
    with _lock:
        room = _rooms.get(code)
        if room is not None and room.expired():
            room.drop_audio()
            del _rooms[code]
            room = None
        if room is None and create:
            room = Room(code)
            _rooms[code] = room
        return room


def _drop(code):
    with _lock:
        room = _rooms.pop(code, None)
    if room is not None:
        room.drop_audio()


def _sweep():
    while True:
        time.sleep(15)
        for code in list(_rooms):
            if _rooms[code].expired():
                _drop(code)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "discbox-relay/1"

    # ------------------------------------------------------------ ответы

    def _json(self, status, body):
        payload = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(payload)

    def _text(self, status, text):
        payload = text.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def _query(self):
        raw = urllib.parse.urlparse(self.path).query
        return {k: v[0] for k, v in urllib.parse.parse_qs(raw).items()}

    def _body_length(self):
        try:
            return int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return 0

    def _read_body(self, limit):
        length = self._body_length()
        if length > limit:
            return None
        chunks = []
        left = length
        while left > 0:
            piece = self.rfile.read(min(CHUNK, left))
            if not piece:
                break
            chunks.append(piece)
            left -= len(piece)
        return b"".join(chunks)

    def log_message(self, fmt, *args):
        # Прокси хостинга и так знает про запросы; в логи пишем только сбои.
        pass

    # ------------------------------------------------------------ маршруты

    def do_GET(self):
        path = urllib.parse.urlparse(self.path).path
        query = self._query()
        code = (query.get("code") or "").upper()

        if path == "/health":
            with _lock:
                live = len(_rooms)
            return self._json(200, {"ok": True, "rooms": live})

        if path == "/sync":
            if not _valid_code(code):
                return self._text(403, "wrong code")
            room = _room(code)
            if room is None:
                return self._text(404, "no session")
            room.see_listener(self.client_address[0])
            return self._json(200, room.state_json())

        if path == "/audio":
            if not _valid_code(code):
                return self._text(403, "wrong code")
            room = _room(code)
            if room is None or not room.audio_path:
                return self._text(404, "no audio")
            key = (query.get("provider") or "") + "-" + (query.get("id") or "")
            if key != room.audio_key:
                # хост уже переключил трек: гость опросит состояние заново
                return self._text(409, "track changed")
            room.see_listener(self.client_address[0])
            try:
                size = os.path.getsize(room.audio_path)
                with open(room.audio_path, "rb") as audio:
                    self.send_response(200)
                    self.send_header("Content-Type", "audio/mpeg")
                    self.send_header("Content-Length", str(size))
                    self.send_header("Cache-Control", "no-store")
                    self.end_headers()
                    while True:
                        piece = audio.read(CHUNK)
                        if not piece:
                            break
                        self.wfile.write(piece)
            except (OSError, BrokenPipeError):
                return
            return

        return self._text(404, "not found")

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
        query = self._query()
        code = (query.get("code") or "").upper()

        if path == "/state":
            if not _valid_code(code):
                return self._text(403, "wrong code")
            body = self._read_body(64 * 1024)
            if body is None:
                return self._text(413, "state too large")
            try:
                state = json.loads(body.decode("utf-8"))
            except (ValueError, UnicodeDecodeError):
                return self._text(400, "bad json")
            room = _room(code, create=True)
            with _lock:
                room.host = str(state.get("host") or "")[:48]
                room.version = str(state.get("version") or "")[:32]
                room.playing = bool(state.get("playing"))
                try:
                    room.position = float(state.get("position") or 0.0)
                except (TypeError, ValueError):
                    room.position = 0.0
                track = state.get("track")
                room.track = track if isinstance(track, dict) else None
                room.touch()
                listeners = room.listener_count()
            return self._json(200, {"listeners": listeners})

        if path == "/audio":
            if not _valid_code(code):
                return self._text(403, "wrong code")
            provider = query.get("provider") or ""
            track_id = query.get("id") or ""
            if not provider or not track_id:
                return self._text(400, "need provider and id")
            if self._body_length() > MAX_AUDIO:
                return self._text(413, "audio too large")
            room = _room(code, create=True)
            target = os.path.join(ROOMS_DIR, code + ".mp3")
            temp = target + ".part"
            try:
                with open(temp, "wb") as out:
                    left = self._body_length()
                    while left > 0:
                        piece = self.rfile.read(min(CHUNK, left))
                        if not piece:
                            break
                        out.write(piece)
                        left -= len(piece)
                if self._body_length() == 0 or left > 0:
                    os.remove(temp)
                    return self._text(400, "empty audio")
                os.replace(temp, target)
            except OSError:
                return self._text(500, "cannot store audio")
            with _lock:
                if room.audio_path and room.audio_path != target:
                    room.drop_audio()
                room.audio_path = target
                room.audio_key = provider + "-" + track_id
                room.touch()
            return self._json(200, {"bytes": self._body_length()})

        if path == "/end":
            if _valid_code(code):
                _drop(code)
            return self._json(200, {"ok": True})

        return self._text(404, "not found")


def main():
    os.makedirs(ROOMS_DIR, exist_ok=True)
    threading.Thread(target=_sweep, name="rooms-sweep", daemon=True).start()
    server = ThreadingHTTPServer((LISTEN, PORT), Handler)
    server.daemon_threads = True
    print(f"discbox-relay: слушаю http://{LISTEN}:{PORT}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
