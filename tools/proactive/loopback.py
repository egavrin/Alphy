#!/usr/bin/env python3
"""A scripted model server for device checks that outlive the app process. It listens on 127.0.0.1 only.

    python3 tools/proactive/loopback.py --script answers.json --requests requests.jsonl [--port 8765]
    adb -s SERIAL reverse tcp:8765 tcp:8765

It prints its address. answers.json is a list with one entry for each request, in order:
    {"status": 200, "headers": {"Content-Type": "text/event-stream"}, "body": "data: ...", "hold": 2.5, "drop": false}
Each field is optional. "body" is a text, or a JSON value that the server writes as JSON. "hold" is the seconds before the answer.
"drop" closes the connection with no answer, after the hold. A request after the last entry gets status 500.
Each request is one JSON line in the requests file, written before the hold, with its time in milliseconds and with no header that carries a key.
"""
import argparse
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

KEY_HEADERS = {"authorization", "x-api-key"}


def server(script, requests, port=0):
    """The server for the answers of [script]. It writes to the file [requests]. The caller runs serve_forever."""
    answers = iter(script)
    lock = threading.Lock()

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode("utf-8")
            headers = {name.lower(): value for name, value in self.headers.items() if name.lower() not in KEY_HEADERS}
            line = json.dumps({"method": self.command, "path": self.path, "headers": headers, "body": body, "at": int(time.time() * 1000)}, ensure_ascii=False)
            with lock:
                with open(requests, "a", encoding="utf-8") as file:
                    file.write(line + "\n")
                answer = next(answers, {"status": 500, "body": "The script has no more answers."})
            time.sleep(answer.get("hold", 0))
            if answer.get("drop"):
                return
            content = answer.get("body", "")
            content = (content if isinstance(content, str) else json.dumps(content, ensure_ascii=False)).encode("utf-8")
            self.send_response(answer.get("status", 200))
            for name, value in {"Content-Type": "application/json", **answer.get("headers", {})}.items():
                self.send_header(name, value)
            self.send_header("Content-Length", str(len(content)))
            self.end_headers()
            self.wfile.write(content)

        do_GET = do_POST

        def log_message(self, *args):
            pass

    return ThreadingHTTPServer(("127.0.0.1", port), Handler)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--script", type=Path, required=True)
    parser.add_argument("--requests", type=Path, required=True)
    parser.add_argument("--port", type=int, default=0)
    options = parser.parse_args()
    running = server(json.loads(options.script.read_text(encoding="utf-8")), options.requests, options.port)
    print(f"http://127.0.0.1:{running.server_port}", flush=True)
    running.serve_forever()
