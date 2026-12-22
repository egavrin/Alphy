"""Run: python3 tools/proactive/test_loopback.py"""
import http.client
import json
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from loopback import server  # noqa: E402


class LoopbackTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.requests = Path(directory.name) / "requests.jsonl"

    def start(self, script):
        running = server(script, self.requests)
        self.addCleanup(running.server_close)
        self.addCleanup(running.shutdown)
        threading.Thread(target=running.serve_forever, daemon=True).start()
        self.assertEqual("127.0.0.1", running.server_address[0])
        self.port = running.server_port

    def post(self, body="{}"):
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        self.addCleanup(connection.close)
        connection.request("POST", "/v1/responses", body.encode("utf-8"),
                           {"Authorization": "Bearer synthetic-key", "X-Api-Key": "synthetic-key", "Accept": "text/event-stream"})
        answer = connection.getresponse()
        return answer.status, answer.getheader("Content-Type"), answer.read().decode("utf-8")

    def rows(self):
        return [json.loads(line) for line in self.requests.read_text(encoding="utf-8").splitlines()]

    def test_answers_come_in_order_and_each_request_is_written_without_a_key(self):
        self.start([{"headers": {"Content-Type": "text/event-stream"}, "body": "data: «да»\n\n"}, {"status": 429, "body": {"error": "busy"}}])
        self.assertEqual((200, "text/event-stream", "data: «да»\n\n"), self.post('{"input":"привет"}'))
        self.assertEqual((429, "application/json", '{"error": "busy"}'), self.post())
        self.assertEqual(500, self.post()[0])
        rows = self.rows()
        self.assertEqual(3, len(rows))
        self.assertEqual(("POST", "/v1/responses", '{"input":"привет"}'), tuple(rows[0][key] for key in ("method", "path", "body")))
        self.assertEqual("text/event-stream", rows[0]["headers"]["accept"])
        self.assertNotIn("synthetic-key", self.requests.read_text(encoding="utf-8"))

    def test_a_dropped_answer_leaves_its_request(self):
        self.start([{"drop": True}])
        with self.assertRaises(http.client.RemoteDisconnected):
            self.post()
        self.assertEqual(1, len(self.rows()))

    def test_a_held_answer_comes_late_and_its_request_is_written_first(self):
        self.start([{"hold": 1, "body": "late"}])
        answers = []
        begin = time.monotonic()
        client = threading.Thread(target=lambda: answers.append(self.post()))
        client.start()
        while not self.requests.exists() and time.monotonic() - begin < 0.9:
            time.sleep(0.01)
        self.assertEqual(1, len(self.rows()))
        self.assertEqual([], answers)
        client.join(5)
        self.assertGreaterEqual(time.monotonic() - begin, 1)
        self.assertEqual("late", answers[0][2])


if __name__ == "__main__":
    unittest.main()
