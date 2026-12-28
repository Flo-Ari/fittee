from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Event, Thread
import unittest
from unittest.mock import patch
from uuid import uuid4

from feedback_relay import Handler, Relay, github_comment


class FeedbackRelayTest(unittest.TestCase):
    def setUp(self):
        directory = self.enterContext(TemporaryDirectory())
        self.database = Path(directory) / "feedback.db"
        self.posts = []
        self.outcomes = iter((201,))

        def post(body):
            self.posts.append(body)
            outcome = next(self.outcomes)
            if isinstance(outcome, Exception):
                raise outcome
            return outcome

        self.post = post
        self.server = self.enterContext(ThreadingHTTPServer(("127.0.0.1", 0), Handler))
        self.server.relay = Relay(self.database, post)
        Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.shutdown)
        self.key = str(uuid4())

    def submit(self, payload, key=None, path="/feedback"):
        request = HTTPConnection(*self.server.server_address, timeout=3)
        try:
            request.request("POST", path, json.dumps(payload).encode("utf-8"), {
                "Content-Type": "application/json", "Idempotency-Key": key or self.key,
            })
            response = request.getresponse()
            self.assertEqual(response.getheader("X-Fittee-Feedback"), "1")
            self.assertEqual(response.read(), b"")
            return response.status
        finally:
            request.close()

    def test_exact_body_and_persisted_duplicate(self):
        body = "  # 建议 🚴\n\n第二行\t \r\n"
        self.assertEqual(self.submit({"body": body}), 204)
        self.server.relay = Relay(self.database, self.post)
        self.assertEqual(self.submit({"body": body}), 204)
        self.assertEqual(self.submit({"body": "不同内容"}), 409)
        self.assertEqual(self.posts, [body])

    def test_rejects_routing_input_and_invalid_body(self):
        self.assertEqual(self.submit({"body": "建议", "repo": "other"}), 400)
        self.assertEqual(self.submit({"body": "建议", "issue": 6}), 400)
        self.assertEqual(self.submit({"body": "建议"}, path="/feedback?issue=6"), 404)
        self.assertEqual(self.submit({"body": "建议"}, key="invalid"), 400)
        self.assertEqual(self.submit({"body": "  \n"}), 400)
        self.assertEqual(self.submit({"body": "🚴" * 5_001}), 400)
        self.assertEqual(self.posts, [])

    def test_definitively_rejected_request_can_be_retried(self):
        self.outcomes = iter((403, 201))
        self.assertEqual(self.submit({"body": "建议"}), 503)
        self.assertEqual(self.submit({"body": "建议"}), 204)
        self.assertEqual(self.submit({"body": "建议"}), 204)
        self.assertEqual(self.posts, ["建议", "建议"])

    def test_ambiguous_requests_are_never_reposted(self):
        self.outcomes = iter((TimeoutError(), 502))
        for key in (self.key, str(uuid4())):
            with self.assertLogs(level="WARNING"):
                self.assertEqual(self.submit({"body": "建议"}, key), 409)
            self.server.relay = Relay(self.database, self.post)
            self.assertEqual(self.submit({"body": "建议"}, key), 409)
        self.assertEqual(self.posts, ["建议", "建议"])

    def test_concurrent_duplicate_attempts_only_post_once(self):
        began, release = Event(), Event()

        def post(body):
            self.posts.append(body)
            began.set()
            if not release.wait(2):
                raise TimeoutError()
            return 201

        self.server.relay = Relay(self.database, post)
        with ThreadPoolExecutor() as executor:
            first = executor.submit(self.submit, {"body": "建议"})
            try:
                self.assertTrue(began.wait(2))
                self.assertEqual(self.submit({"body": "建议"}), 409)
            finally:
                release.set()
            self.assertEqual(first.result(timeout=3), 204)
        self.assertEqual(self.submit({"body": "建议"}), 204)
        self.assertEqual(self.posts, ["建议"])

    @patch("feedback_relay.HTTPSConnection")
    def test_github_request_uses_the_fixed_issue_and_exact_body(self, https):
        https.return_value.getresponse.return_value.status = 201
        body = "  第一行\n二 🚴\n "
        self.assertEqual(github_comment("fixture-token", body), 201)
        https.assert_called_once_with("api.github.com", timeout=10)
        method, path, payload, headers = https.return_value.request.call_args.args
        self.assertEqual((method, path), ("POST", "/repos/Flo-Ari/fittee/issues/5/comments"))
        self.assertEqual(json.loads(payload), {"body": body})
        self.assertEqual(headers["Authorization"], "Bearer fixture-token")
        https.return_value.close.assert_called_once()
