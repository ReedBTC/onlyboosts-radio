#!/usr/bin/env python3
"""A silent WAV served over HTTP with Range support (206), for listener tests on the emulator.

Debug builds launched with `--es debug_audio http://127.0.0.1:8737/silent.wav` (after
`adb reverse tcp:8737 tcp:8737`) play this file in place of every song, so tests never fetch a real
enclosure: OP3 and podtrac count those as downloads.

    python3 tools/silent-audio/serve.py [port] [seconds]
"""
import http.server, io, re, struct, sys, wave

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8737
SECONDS = int(sys.argv[2]) if len(sys.argv) > 2 else 45

buf = io.BytesIO()
with wave.open(buf, "wb") as w:
    w.setnchannels(1); w.setsampwidth(2); w.setframerate(8000)
    w.writeframes(b"\x00\x00" * 8000 * SECONDS)
DATA = buf.getvalue()


class H(http.server.BaseHTTPRequestHandler):
    def do_HEAD(self): self.respond(head=True)
    def do_GET(self): self.respond(head=False)

    def respond(self, head):
        if not self.path.split("?")[0].endswith("/silent.wav"):
            self.send_error(404); return
        start, end = 0, len(DATA) - 1
        m = re.match(r"bytes=(\d*)-(\d*)$", self.headers.get("Range", ""))
        if m:
            if m.group(1): start = int(m.group(1))
            if m.group(2): end = min(int(m.group(2)), end)
            if start > end:
                self.send_response(416); self.send_header("Content-Range", f"bytes */{len(DATA)}"); self.end_headers(); return
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(DATA)}")
        else:
            self.send_response(200)
        self.send_header("Content-Type", "audio/wav")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        if not head: self.wfile.write(DATA[start:end + 1])

    def log_message(self, *a): pass


http.server.ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
