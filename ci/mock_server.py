#!/usr/bin/env python3
"""Test-Server für den Emulator-Test: spielt einen Xtream-Anbieter und einen M3U-Hoster nach.

Absichtlich mit sehr großen Listen (zehntausende Einträge), damit Speicher und Tempo
der App unter realistischer Last geprüft werden.
"""
import base64
import json
import os
import re
import struct
import sys
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

MEDIA = sys.argv[1] if len(sys.argv) > 1 else "ci-media"
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8899
HOST = "http://10.0.2.2:%d" % PORT  # so erreicht der Emulator den Rechner

N_LIVE, N_VOD, N_SERIES = 4000, 25000, 3000
M3U_LIVE, M3U_VOD, M3U_SERIES = 30000, 25000, 5000

LIVE_CATS = ["Deutschland", "Österreich", "Schweiz", "Sport", "Nachrichten", "Kinder", "Musik", "Doku"] + \
            ["Region %d" % i for i in range(1, 33)]
VOD_CATS = ["Action", "Komödie", "Drama", "Thriller", "Familie", "Sci-Fi", "Horror", "Doku"] + \
           ["Sammlung %d" % i for i in range(1, 53)]
SERIES_CATS = ["Drama", "Krimi", "Comedy", "Anime"] + ["Serienpaket %d" % i for i in range(1, 17)]

_cache = {}


def png(w, h, top, bottom):
    rows = []
    for y in range(h):
        t = y / max(1, h - 1)
        rgb = bytes(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
        rows.append(b"\x00" + rgb * w)
    raw = b"".join(rows)

    def chunk(kind, data):
        c = kind + data
        return struct.pack(">I", len(data)) + c + struct.pack(">I", zlib.crc32(c) & 0xFFFFFFFF)

    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + \
        chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b"")


PALETTE = [(34, 211, 238), (139, 92, 246), (244, 114, 182), (251, 191, 36), (52, 211, 153), (248, 113, 113),
           (96, 165, 250), (163, 230, 53)]


def image(kind, n):
    key = (kind, n % 16)
    if key not in _cache:
        a = PALETTE[n % len(PALETTE)]
        b = PALETTE[(n // 2 + 3) % len(PALETTE)]
        dark = tuple(int(c * 0.25) for c in b)
        if kind == "logo":
            _cache[key] = png(96, 64, a, dark)
        elif kind == "backdrop":
            _cache[key] = png(640, 360, a, dark)
        else:
            _cache[key] = png(200, 300, a, dark)
    return _cache[key]


def cats(names):
    return [{"category_id": str(i + 1), "category_name": n, "parent_id": 0} for i, n in enumerate(names)]


def build(action):
    if action == "get_live_categories":
        return cats(LIVE_CATS)
    if action == "get_vod_categories":
        return cats(VOD_CATS)
    if action == "get_series_categories":
        return cats(SERIES_CATS)
    if action == "get_live_streams":
        return [{"num": i, "name": "Sender %d" % i, "stream_type": "live", "stream_id": i,
                 "stream_icon": "%s/img/logo/%d.png" % (HOST, i), "epg_channel_id": "ch%d" % i,
                 "added": "1700000000", "category_id": str(1 + (i - 1) % len(LIVE_CATS)), "custom_sid": "",
                 "tv_archive": 0, "direct_source": "", "tv_archive_duration": 0} for i in range(1, N_LIVE + 1)]
    if action == "get_vod_streams":
        return [{"num": i, "name": "Film %d (20%02d)" % (i, i % 24), "stream_type": "movie",
                 "stream_id": 100000 + i, "stream_icon": "%s/img/poster/%d.png" % (HOST, i),
                 "rating": "%.1f" % (5 + (i % 50) / 10.0), "rating_5based": 3.5, "added": "1700000000",
                 "category_id": str(1 + (i - 1) % len(VOD_CATS)), "container_extension": "mp4",
                 "custom_sid": None, "direct_source": ""} for i in range(1, N_VOD + 1)]
    if action == "get_series":
        return [{"num": i, "name": "Serie %d" % i, "series_id": i, "cover": "%s/img/poster/%d.png" % (HOST, i + 7),
                 "plot": "Eine Testserie.", "cast": "A, B", "director": "", "genre": "Drama",
                 "releaseDate": "2019-05-01", "last_modified": "1700000000", "rating": "8", "rating_5based": 4,
                 "backdrop_path": ["%s/img/backdrop/%d.png" % (HOST, i)], "youtube_trailer": "",
                 "episode_run_time": "45", "category_id": str(1 + (i - 1) % len(SERIES_CATS))}
                for i in range(1, N_SERIES + 1)]
    return []


def big_json(action):
    if action not in _cache:
        _cache[action] = json.dumps(build(action)).encode("utf-8")
    return _cache[action]


def big_m3u():
    if "m3u" not in _cache:
        out = ["#EXTM3U"]
        for i in range(1, M3U_LIVE + 1):
            out.append('#EXTINF:-1 tvg-id="ch%d" tvg-name="Kanal %d" tvg-logo="%s/img/logo/%d.png" group-title="Gruppe %02d",Kanal %d HD'
                       % (i, i, HOST, i, 1 + i % 60, i))
            out.append("%s/media/live.ts?c=%d" % (HOST, i) if i % 2 else "%s/media/hls/index.m3u8?c=%d" % (HOST, i))
        for i in range(1, M3U_VOD + 1):
            out.append('#EXTINF:-1 tvg-logo="%s/img/poster/%d.png" group-title="Kino %02d",Spielfilm %d' % (HOST, i, 1 + i % 40, i))
            out.append("%s/movie/test/test/%d.mp4" % (HOST, i))
        for i in range(1, M3U_SERIES + 1):
            out.append('#EXTINF:-1 tvg-logo="%s/img/poster/%d.png" group-title="Serien %02d",Show %d S01 E%02d' % (HOST, i, 1 + i % 20, i // 10, 1 + i % 10))
            out.append("%s/series/test/test/%d.mp4" % (HOST, i))
        _cache["m3u"] = ("\n".join(out) + "\n").encode("utf-8")
    return _cache["m3u"]


def small_m3u():
    out = ["#EXTM3U"]
    for i in range(1, 9):
        out.append('#EXTINF:-1 tvg-logo="%s/img/logo/%d.png" group-title="Upload",Upload-Sender %d' % (HOST, i, i))
        out.append("%s/media/hls/index.m3u8?u=%d" % (HOST, i))
    for i in range(1, 4):
        out.append('#EXTINF:-1 group-title="Upload-Filme",Upload-Film %d' % i)
        out.append("%s/movie/test/test/%d.mp4" % (HOST, i))
    return ("\n".join(out) + "\n").encode("utf-8")


def b64(s):
    return base64.b64encode(s.encode("utf-8")).decode("ascii")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def send_bytes(self, data, ctype, status=200):
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def send_json(self, obj):
        self.send_bytes(json.dumps(obj).encode("utf-8"), "application/json")

    def send_file(self, path, ctype):
        if not os.path.isfile(path):
            return self.send_bytes(b"not found", "text/plain", 404)
        size = os.path.getsize(path)
        start, end = 0, size - 1
        m = re.match(r"bytes=(\d*)-(\d*)", self.headers.get("Range", ""))
        status = 200
        if m and (m.group(1) or m.group(2)):
            if m.group(1):
                start = int(m.group(1))
                if m.group(2):
                    end = min(int(m.group(2)), size - 1)
            else:
                start = max(0, size - int(m.group(2)))
            if start >= size:
                self.send_response(416)
                self.send_header("Content-Range", "bytes */%d" % size)
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            status = 206
        length = end - start + 1
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(length))
        if status == 206:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.end_headers()
        if self.command == "HEAD":
            return
        with open(path, "rb") as f:
            f.seek(start)
            left = length
            while left > 0:
                buf = f.read(min(64 * 1024, left))
                if not buf:
                    break
                self.wfile.write(buf)
                left -= len(buf)

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        try:
            self.route()
        except (BrokenPipeError, ConnectionResetError):
            pass

    def route(self):
        u = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        path = u.path

        if path == "/player_api.php":
            return self.api(q)
        if path == "/big.m3u":
            return self.send_bytes(big_m3u(), "audio/x-mpegurl")
        if path == "/small.m3u":
            return self.send_bytes(small_m3u(), "audio/x-mpegurl")
        m = re.match(r"^/img/(logo|poster|backdrop)/(\d+)\.png$", path)
        if m:
            return self.send_bytes(image(m.group(1), int(m.group(2))), "image/png")
        m = re.match(r"^/live/test/test/(\d+)\.(ts|m3u8)$", path)
        if m:
            if m.group(2) == "ts":
                return self.send_file(os.path.join(MEDIA, "live.ts"), "video/mp2t")
            self.send_response(302)
            self.send_header("Location", HOST + "/media/hls/index.m3u8")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if re.match(r"^/(movie|series)/test/test/\d+\.\w+$", path):
            return self.send_file(os.path.join(MEDIA, "movie.mp4"), "video/mp4")
        if path.startswith("/media/"):
            rel = os.path.normpath(path[len("/media/"):])
            if rel.startswith(".."):
                return self.send_bytes(b"nope", "text/plain", 403)
            ctype = {"m3u8": "application/vnd.apple.mpegurl", "ts": "video/mp2t", "mp4": "video/mp4"}.get(
                rel.rsplit(".", 1)[-1], "application/octet-stream")
            return self.send_file(os.path.join(MEDIA, rel), ctype)
        return self.send_bytes(b"not found", "text/plain", 404)

    def api(self, q):
        if q.get("username") != "test" or q.get("password") != "test":
            return self.send_json({"user_info": {"auth": 0}})
        action = q.get("action")
        now = int(time.time())
        if not action:
            return self.send_json({
                "user_info": {"username": "test", "auth": 1, "status": "Active", "exp_date": "1893456000",
                              "is_trial": "0", "active_cons": "0", "max_connections": "2"},
                "server_info": {"url": "10.0.2.2", "port": str(PORT), "server_protocol": "http"}})
        if action == "get_vod_info":
            return self.send_json({
                "info": {"plot": "Ein Testfilm, der nur aus einem Testbild besteht. Er prüft, ob Detailseite, "
                                 "Wiedergabe, Spulen und Fortsetzen funktionieren.",
                         "genre": "Action, Test", "cast": "Anna Beispiel, Bernd Muster", "director": "C. Regie",
                         "rating": "7.3", "duration": "00:03:00", "releasedate": "2021-03-04",
                         "backdrop_path": ["%s/img/backdrop/%s.png" % (HOST, q.get("vod_id", "1")[-2:])]},
                "movie_data": {"stream_id": q.get("vod_id"), "container_extension": "mp4"}})
        if action == "get_series_info":
            sid = int(q.get("series_id", "1"))
            eps = {}
            for season in (1, 2):
                eps[str(season)] = [{
                    "id": str(500000 + sid * 100 + season * 10 + e), "episode_num": e,
                    "title": "Folge %d" % e, "container_extension": "mp4", "season": season,
                    "info": {"plot": "Was in Folge %d passiert." % e, "duration": "00:03:00",
                             "movie_image": "%s/img/backdrop/%d.png" % (HOST, e + season)}} for e in range(1, 9)]
            return self.send_json({
                "seasons": [],
                "info": {"name": "Serie %d" % sid, "plot": "Eine Testserie mit zwei Staffeln.", "genre": "Drama",
                         "cast": "Anna Beispiel", "rating": "8", "releaseDate": "2019-05-01",
                         "backdrop_path": ["%s/img/backdrop/%d.png" % (HOST, sid)]},
                "episodes": eps})
        if action == "get_short_epg":
            listings = []
            t = now - 1500
            for n, title in enumerate(["Tagesmagazin", "Wetter", "Der große Testfilm", "Nachtjournal", "Sport kompakt"]):
                dur = [3000, 600, 5400, 1800, 2700][n]
                listings.append({"id": str(n), "title": b64(title), "description": b64("Beschreibung " + title),
                                 "start_timestamp": str(t), "stop_timestamp": str(t + dur)})
                t += dur
            return self.send_json({"epg_listings": listings[:int(q.get("limit", "4"))]})
        return self.send_bytes(big_json(action), "application/json")


if __name__ == "__main__":
    ThreadingHTTPServer.daemon_threads = True
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    print("mock server on", PORT, flush=True)
    srv.serve_forever()
