"""A stand-in BookOrbit server for measuring the app (issues #707 and #710).

It serves the same invented books every time, over a connection as slow as you ask for, so two
runs can be compared and no real server is touched. Any username and password signs in. Python's
standard library only, so it runs the same on Windows, macOS and Linux:

    python tools/perf/book_server.py --port 8707 --latency-ms 60 --mbit 40

GET /perf/requests lists the requests since the last POST /perf/reset, with how long after it each
came. POST /perf/network?latency=60&mbit=40 changes the connection without a restart, and POST
/perf/expire makes every sign-in so far run out.
"""
import argparse
import datetime
import functools
import io
import json
import os
import random
import re
import struct
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import wave
import zipfile
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

EPOCH = (2026, 1, 1, 0, 0, 0)
WORDS = (
    "harbour lantern river winter morning window letter garden quiet stone paper candle market "
    "bridge orchard evening voice silver field road weather table story under above before after "
    "between slowly carried found turned opened remembered answered waited the a of and to in "
    "with from over near every another small old bright"
).split()


# ---- The books --------------------------------------------------------------------------------

def paragraph(rng, words):
    text = " ".join(rng.choice(WORDS) for _ in range(words))
    return text[0].upper() + text[1:] + "."


def png(width, height, seed):
    """A page-sized picture that compresses about as badly as a scanned comic page."""
    rng = random.Random(seed)
    stride = width * 3
    base = bytes((40 + (x // 3 * 160) // width) for x in range(stride))
    noise = int.from_bytes(b"\x03\x00\x01" * width, "big")
    rows = []
    for y in range(height):
        shade = int.from_bytes(bytes([(y // 300) * 12]) * stride, "big")
        row = int.from_bytes(base, "big") + shade + (int.from_bytes(rng.randbytes(stride), "big") & noise)
        rows.append(b"\x00" + row.to_bytes(stride, "big"))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    head = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", head) + chunk(b"IDAT", zlib.compress(b"".join(rows), 6)) + chunk(b"IEND", b"")


def put(z, name, data, method=zipfile.ZIP_DEFLATED):
    z.writestr(zipfile.ZipInfo(name, EPOCH), data, compress_type=method)


def make_epub(title):
    """40 chapters of about 5,000 words and eight pictures: a longish illustrated novel."""
    rng = random.Random(707)
    chapters, pictures = 40, 8
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        put(z, "mimetype", "application/epub+zip", zipfile.ZIP_STORED)
        put(z, "META-INF/container.xml",
            '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        items = "".join(f'<item id="c{i}" href="text/c{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(1, chapters + 1))
        items += "".join(f'<item id="p{i}" href="images/p{i}.png" media-type="image/png"/>' for i in range(1, pictures + 1))
        spine = "".join(f'<itemref idref="c{i}"/>' for i in range(1, chapters + 1))
        put(z, "OEBPS/book.opf",
            '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">'
            f'<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:perf:{title}</dc:identifier>'
            f'<dc:title>{title}</dc:title><dc:language>en</dc:language><dc:creator>Invented Writer</dc:creator></metadata>'
            '<manifest><item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/>'
            f'<item id="css" href="book.css" media-type="text/css"/>{items}</manifest><spine>{spine}</spine></package>')
        put(z, "OEBPS/nav.xhtml",
            '<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head>'
            '<body><nav epub:type="toc"><ol>'
            + "".join(f'<li><a href="text/c{i}.xhtml">Chapter {i}</a></li>' for i in range(1, chapters + 1))
            + "</ol></nav></body></html>")
        put(z, "OEBPS/book.css", "h1{margin:2em 0 1em}p{margin:0;text-indent:1.2em}img{max-width:100%}")
        for i in range(1, chapters + 1):
            body = "".join(f"<p>{paragraph(rng, 80)}</p>" for _ in range(62))
            if i <= pictures * 2 and i % 2 == 0:
                body = f'<p><img alt="" src="../images/p{i // 2}.png"/></p>' + body
            put(z, f"OEBPS/text/c{i}.xhtml",
                f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter {i}</title>'
                f'<link rel="stylesheet" href="../book.css"/></head><body><h1>Chapter {i}</h1>{body}</body></html>')
        for i in range(1, pictures + 1):
            put(z, f"OEBPS/images/p{i}.png", png(600, 400, i), zipfile.ZIP_STORED)
    return buf.getvalue()


COMIC_PAGES, PDF_PAGES = 24, 300


def make_comic(_title):
    """Pages of 1200 x 1800."""
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        for i in range(1, COMIC_PAGES + 1):
            put(z, f"page{i:02d}.png", png(1200, 1800, 100 + i), zipfile.ZIP_STORED)
    return buf.getvalue()


def make_pdf(title):
    """Pages of text."""
    rng, pages = random.Random(112), PDF_PAGES
    objects = [b"<</Type/Catalog/Pages 2 0 R>>",
               ("<</Type/Pages/Count %d/Kids[%s]>>" % (pages, " ".join(f"{4 + 2 * i} 0 R" for i in range(pages)))).encode(),
               b"<</Type/Font/Subtype/Type1/BaseFont/Times-Roman>>"]
    for i in range(pages):
        lines = [f"{title} - page {i + 1}", ""] + [paragraph(rng, 12) for _ in range(44)]
        stream = zlib.compress(("BT /F1 11 Tf 50 740 Td 15 TL " + " ".join(f"({t}) Tj T*" for t in lines) + " ET").encode())
        objects.append(f"<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Resources<</Font<</F1 3 0 R>>>>/Contents {5 + 2 * i} 0 R>>".encode())
        objects.append(b"<</Length %d/Filter/FlateDecode>>stream\n" % len(stream) + stream + b"\nendstream")
    out, offsets = io.BytesIO(), []
    out.write(b"%PDF-1.5\n")
    for number, data in enumerate(objects, 1):
        offsets.append(out.tell())
        out.write(b"%d 0 obj\n" % number + data + b"\nendobj\n")
    start = out.tell()
    out.write(b"xref\n0 %d\n0000000000 65535 f \n" % (len(objects) + 1))
    out.write(b"".join(b"%010d 00000 n \n" % o for o in offsets))
    out.write(b"trailer<</Size %d/Root 1 0 R>>\nstartxref\n%d\n%%%%EOF" % (len(objects) + 1, start))
    return out.getvalue()


AUDIO_MINUTES = 20
MP3_FRAME = b"\xff\xfb\x90\x00" + bytes(413)  # One silent frame: 128 kbit/s, 44.1 kHz, 26.12 ms.


def make_audio(_title):
    return MP3_FRAME * int(AUDIO_MINUTES * 60 * 44100 / 1152)


def make_m4b(_title):
    """The usual kind of audiobook, which needs a Mac to make: quiet noise, as AAC."""
    rate, rng = 22050, random.Random(740)
    with tempfile.TemporaryDirectory() as folder:
        wav, m4b = os.path.join(folder, "a.wav"), os.path.join(folder, "a.m4b")
        with wave.open(wav, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(1)
            w.setframerate(rate)
            for _ in range(AUDIO_MINUTES * 60):
                w.writeframes(bytes(120 + b % 16 for b in rng.randbytes(rate)))
        subprocess.run(["afconvert", "-f", "m4bf", "-d", "aac", "-b", "48000", wav, m4b], check=True)
        with open(m4b, "rb") as f:
            return f.read()


KINDS = {
    "EPUB": ("epub", "application/epub+zip", make_epub),
    "PDF": ("pdf", "application/pdf", make_pdf),
    "Comic": ("cbz", "application/vnd.comicbook+zip", make_comic),
    "Audiobook": ("mp3", "audio/mpeg", make_audio),
}
# One of each to read from the server, and one of each to download first.
BOOKS = {}
for _n, _kind in enumerate(KINDS, 1):
    BOOKS[_n] = dict(kind=_kind, title=f"Perf {_kind} online")
    BOOKS[_n + 10] = dict(kind=_kind, title=f"Perf {_kind} offline")


def content(book_id, folder):
    """The book's file, made once and kept in [folder]."""
    book = BOOKS[book_id]
    ext, _, make = KINDS[book["kind"]]
    path = os.path.join(folder, f"v1-{book['title'].replace(' ', '-')}.{ext}")
    if not os.path.exists(path):
        with open(path + ".part", "wb") as f:
            f.write(make(book["title"]))
        os.replace(path + ".part", path)
    return path


# More books on the shelf, with covers only, so that the Library is long enough to scroll.
SHELF = range(101, 221)


# ---- The server -------------------------------------------------------------------------------

class State:
    folder = None
    latency = 0.0
    bytes_per_second = 0.0
    token = "perf"
    log = []
    since = time.monotonic()
    lock = threading.Lock()


@functools.lru_cache(maxsize=None)
def cover(book_id):
    return png(200, 300, book_id)


def body_of(raw):
    """A JSON request body, or None for anything else."""
    try:
        body = json.loads(raw)
    except ValueError:
        return None
    return body if isinstance(body, dict) else None


def file_id(book_id):
    return 1000 + book_id


def book_json(book_id):
    if book_id in SHELF:
        return {
            "id": book_id, "title": f"Shelf book {book_id - 100:03d}", "authors": ["Invented Writer"], "hasCover": True,
            "libraryId": 1, "libraryName": "Perf",
            "files": [{"id": file_id(book_id), "format": "epub", "role": "primary", "sizeBytes": 1_000_000,
                       "filename": f"shelf{book_id}.epub"}],
        }
    book = BOOKS[book_id]
    ext = KINDS[book["kind"]][0]
    audio = book["kind"] == "Audiobook"
    item = {
        "id": file_id(book_id), "format": ext, "role": "primary",
        "sizeBytes": os.path.getsize(content(book_id, State.folder)), "filename": f"{book['title']}.{ext}",
    }
    data = {
        "id": book_id, "title": book["title"], "authors": ["Invented Writer"], "hasCover": True,
        "libraryId": 1, "libraryName": "Perf", "genres": ["Test"], "description": "An invented book for measuring the app.",
        "files": [item],
    }
    if audio:
        item["durationSeconds"] = AUDIO_MINUTES * 60
        data["audioMetadata"] = {
            "durationSeconds": AUDIO_MINUTES * 60,
            "chapters": [{"title": f"Chapter {i + 1}", "startMs": i * 120_000} for i in range(AUDIO_MINUTES // 2)],
        }
    return data


def shelf_page(wanted):
    """The page of the whole shelf that the request's body asks for; the test books come first."""
    paging = (wanted or {}).get("pagination") or {}
    page, size = int(paging.get("page", 0)), int(paging.get("size", 50))
    ids = [*BOOKS, *SHELF]
    return {"items": [book_json(i) for i in ids[page * size:(page + 1) * size]], "total": len(ids), "page": page, "size": size}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_args):
        pass

    def answer(self, path, body):
        """(status, data or ("file", path), content type, cookies)"""
        js = "application/json"
        if path in ("/api/v1/auth/login", "/api/v1/auth/refresh"):
            until = (datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(hours=12)).strftime("%Y-%m-%dT%H:%M:%SZ")
            return 200, {"accessToken": State.token, "accessTokenExpiresAt": until, "sessionId": 1,
                         "user": {"id": 1, "username": "perf", "name": "Perf"}}, js, [
                "refresh_token=perf; Max-Age=2592000; Path=/api/v1/auth; HttpOnly; SameSite=Strict"]
        if path == "/api/v1/auth/me":
            return 200, {"id": 1, "username": "perf", "name": "Perf"}, js, []
        if path == "/api/v1/libraries":
            return 200, [{"id": 1, "name": "Perf", "bookCount": len(BOOKS) + len(SHELF)}], js, []
        if path in ("/api/v1/books/query", "/api/v1/libraries/1/books"):
            return 200, shelf_page(body), js, []
        if path.startswith("/api/v1/dashboard/scrollers/"):
            return 200, [], js, []
        match = re.fullmatch(r"/api/v1/books/(\d+)/(cover|thumbnail)", path)
        if match and int(match.group(1)) in (*BOOKS, *SHELF):
            return 200, cover(int(match.group(1))), "image/png", []
        match = re.fullmatch(r"/api/v1/(books|audiobooks)/(\d+)(?:/([a-z/-]+?)(?:/(a\d+)/content)?)?", path)
        if match and int(match.group(2)) in BOOKS:
            kind, book_id, rest = match.group(1), int(match.group(2)), match.group(3)
            if kind == "books" and rest is None:
                return 200, book_json(book_id), js, []
            if BOOKS[book_id]["kind"] == "Audiobook":
                asset = f"a{book_id}"
                if rest == "manifest":
                    return 200, {"revision": "r1", "totalDurationMs": AUDIO_MINUTES * 60_000, "chapters": [], "assets": [
                        {"assetId": asset, "sequence": 0, "fileId": file_id(book_id), "format": KINDS["Audiobook"][0],
                         "durationMs": AUDIO_MINUTES * 60_000, "sizeBytes": os.path.getsize(content(book_id, State.folder))}]}, js, []
                if rest == "playback-state":
                    return 200, {"assetId": asset, "positionMs": 0, "percentage": 0.0, "revision": 1, "manifestRevision": "r1"}, js, []
                if rest == "assets":
                    return 200, ("file", content(book_id, State.folder)), KINDS["Audiobook"][1], []
        match = re.fullmatch(r"/api/v1/books/files/(\d+)/(progress|serve|download)", path)
        if match and int(match.group(1)) - 1000 in BOOKS:
            book_id = int(match.group(1)) - 1000
            if match.group(2) == "progress":
                # The place never moves, so every run opens the book at the same spot.
                place = {"percentage": 30.0}
                pages = {"Comic": COMIC_PAGES, "PDF": PDF_PAGES}.get(BOOKS[book_id]["kind"])
                if pages:
                    place["pageNumber"] = pages * 3 // 10
                return 200, place if self.command == "GET" else {}, js, []
            return 200, ("file", content(book_id, State.folder)), KINDS[BOOKS[book_id]["kind"]][1], []
        return 404, {"message": "not in the stand-in server"}, js, []

    def handle_any(self):
        length = int(self.headers.get("Content-Length") or 0)
        sent_in = self.rfile.read(length) if length else b""
        url = urllib.parse.urlsplit(self.path)
        query = dict(urllib.parse.parse_qsl(url.query))
        if url.path == "/perf/requests":
            return self.send(200, json.dumps(State.log, indent=1).encode(), "application/json")
        if url.path == "/perf/reset":
            with State.lock:
                State.log, State.since = [], time.monotonic()
            return self.send(200, b"{}", "application/json")
        if url.path == "/perf/network":
            State.latency = float(query.get("latency", State.latency * 1000)) / 1000
            State.bytes_per_second = float(query.get("mbit", State.bytes_per_second * 8 / 1e6)) * 1e6 / 8
            return self.send(200, b"{}", "application/json")

        if url.path == "/perf/expire":
            State.token = f"perf{time.monotonic_ns()}"
            return self.send(200, b"{}", "application/json")

        came = time.monotonic()
        time.sleep(State.latency)
        signed = self.headers.get("Authorization")
        if signed and signed != f"Bearer {State.token}" and not url.path.startswith("/api/v1/auth/"):
            status, data, content_type, cookies = 401, {"message": "the sign-in has run out"}, "application/json", []
        else:
            status, data, content_type, cookies = self.answer(url.path, body_of(sent_in))
        headers = [("Set-Cookie", c) for c in cookies]
        start, end = 0, None
        if isinstance(data, tuple):
            size = os.path.getsize(data[1])
            end = size - 1
            headers.append(("Accept-Ranges", "bytes"))
            wanted = re.fullmatch(r"bytes=(\d*)-(\d*)", self.headers.get("Range") or "")
            if wanted and (wanted.group(1) or wanted.group(2)):
                if wanted.group(1):
                    start = int(wanted.group(1))
                    end = min(int(wanted.group(2) or end), end)
                else:
                    start = max(0, size - int(wanted.group(2)))
                if start > end:
                    return self.send(416, b"", content_type, [("Content-Range", f"bytes */{size}")])
                status = 206
                headers.append(("Content-Range", f"bytes {start}-{end}/{size}"))
            with open(data[1], "rb") as f:
                f.seek(start)
                body = f.read(end - start + 1)
        else:
            body = data if isinstance(data, bytes) else json.dumps(data).encode()
        sent = self.send(status, body, content_type, headers)
        with State.lock:
            State.log.append({"at_ms": round((came - State.since) * 1000), "took_ms": round((time.monotonic() - came) * 1000),
                              "request": f"{self.command} {self.path}", "range": self.headers.get("Range"), "status": status, "sent": sent})

    def send(self, status, body, content_type, headers=()):
        """Sends at the speed asked for; gives how much went out before the app hung up."""
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        for name, value in headers:
            self.send_header(name, value)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command == "HEAD":
            return 0
        sent, piece, began = 0, 32 * 1024, time.monotonic()
        try:
            while sent < len(body):
                self.wfile.write(body[sent:sent + piece])
                sent = min(len(body), sent + piece)
                if State.bytes_per_second:
                    time.sleep(max(0.0, began + sent / State.bytes_per_second - time.monotonic()))
        except OSError:
            self.close_connection = True
        return sent

    do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = do_HEAD = handle_any


def main():
    parser = argparse.ArgumentParser(description="A stand-in BookOrbit server with fixed test books.")
    parser.add_argument("--port", type=int, default=8707)
    parser.add_argument("--latency-ms", type=float, default=0.0, help="added before every answer")
    parser.add_argument("--mbit", type=float, default=0.0, help="download speed of each connection; 0 for no limit")
    parser.add_argument("--books", default=os.path.join(tempfile.gettempdir(), "dexxicon-perf-books"), help="where the books are kept")
    parser.add_argument("--audio", choices=("mp3", "m4b"), default="mp3", help="the audiobooks' format; m4b needs a Mac")
    args = parser.parse_args()
    if args.audio == "m4b":
        KINDS["Audiobook"] = ("m4b", "audio/mp4", make_m4b)
    State.folder, State.latency, State.bytes_per_second = args.books, args.latency_ms / 1000, args.mbit * 1e6 / 8
    os.makedirs(args.books, exist_ok=True)
    for book_id in BOOKS:
        path = content(book_id, args.books)
        print(f"{BOOKS[book_id]['title']}: {os.path.getsize(path) / 1e6:.1f} MB")
    print(f"Serving on http://127.0.0.1:{args.port}")
    sys.stdout.flush()
    ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
