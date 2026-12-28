#!/usr/bin/env python3
"""Loopback relay for Fittee's fixed GitHub feedback issue."""

import argparse
from contextlib import closing
from hashlib import sha256
from http.client import HTTPException, HTTPSConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import logging
import os
from pathlib import Path
import sqlite3
from uuid import UUID


GITHUB_HOST = "api.github.com"
GITHUB_PATH = "/repos/Flo-Ari/fittee/issues/5/comments"
GITHUB_REJECTIONS = {400, 401, 403, 404, 410, 422, 429}
MAX_REQUEST_BYTES = 65_536
MAX_BODY_LENGTH = 10_000  # UTF-16 code units, matching Android's editor.


def github_comment(token, body):
    request = HTTPSConnection(GITHUB_HOST, timeout=10)
    try:
        request.request("POST", GITHUB_PATH, json.dumps({"body": body}).encode("utf-8"), {
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json; charset=utf-8",
            "User-Agent": "Fittee-Feedback",
            "X-GitHub-Api-Version": "2026-03-10",
        })
        return request.getresponse().status
    finally:
        request.close()


class Relay:
    def __init__(self, database, post):
        self.database = database
        self.post = post
        with closing(sqlite3.connect(database)) as db, db:
            db.execute("""CREATE TABLE IF NOT EXISTS submissions (
                id TEXT PRIMARY KEY,
                digest TEXT NOT NULL,
                sent INTEGER NOT NULL DEFAULT 0,
                started_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
            )""")

    def submit(self, key, body):
        digest = sha256(body.encode("utf-8")).hexdigest()
        with closing(sqlite3.connect(self.database)) as db, db:
            inserted = db.execute(
                "INSERT INTO submissions (id, digest) VALUES (?, ?) ON CONFLICT(id) DO NOTHING",
                (key, digest),
            ).rowcount
            if not inserted:
                stored_digest, sent = db.execute(
                    "SELECT digest, sent FROM submissions WHERE id = ?", (key,),
                ).fetchone()
                return 204 if digest == stored_digest and sent else 409

        try:
            result = self.post(body)
        except (OSError, HTTPException):
            logging.warning("GitHub result unknown for %s", key)
            return 409

        with closing(sqlite3.connect(self.database)) as db, db:
            if result == 201:
                db.execute("UPDATE submissions SET sent = 1 WHERE id = ?", (key,))
                return 204
            if result in GITHUB_REJECTIONS:
                db.execute("DELETE FROM submissions WHERE id = ?", (key,))
                logging.warning("GitHub rejected %s (HTTP %d)", key, result)
                return 503
        logging.warning("GitHub result unknown for %s (HTTP %d)", key, result)
        return 409


class Handler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(10)

    def do_POST(self):
        if self.path != "/feedback":
            self.result(404)
            return
        try:
            key, body = self.submission()
        except (ValueError, OSError, RecursionError):
            self.result(400)
            return
        try:
            self.result(self.server.relay.submit(key, body))
        except sqlite3.Error:
            logging.error("Could not persist feedback state for %s", key)
            self.result(409)

    def submission(self):
        if self.headers.get("Transfer-Encoding") or self.headers.get_content_type() != "application/json":
            raise ValueError("invalid encoding")
        size, = self.headers.get_all("Content-Length", [])
        if not size.isascii() or not size.isdecimal() or not 0 < int(size) <= MAX_REQUEST_BYTES:
            raise ValueError("invalid size")
        key, = self.headers.get_all("Idempotency-Key", [])
        parsed_key = UUID(key)
        if parsed_key.version != 4 or str(parsed_key) != key:
            raise ValueError("invalid idempotency key")
        raw = self.rfile.read(int(size))
        if len(raw) != int(size):
            raise ValueError("incomplete request")
        data = json.loads(raw.decode("utf-8"))
        if not isinstance(data, dict) or data.keys() != {"body"}:
            raise ValueError("invalid fields")
        body = data["body"]
        if not isinstance(body, str) or not body.strip() or len(body.encode("utf-16-le")) > 2 * MAX_BODY_LENGTH:
            raise ValueError("invalid body")
        return key, body

    def result(self, status):
        self.send_response(status)
        self.send_header("X-Fittee-Feedback", "1")
        self.send_header("Cache-Control", "no-store")
        if status != 204:
            self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, *args):
        pass  # The proxy owns access logs. Do not log client-supplied request lines here.


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--database", type=Path, required=True)
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    token = os.environ.get("FITTEE_FEEDBACK_GITHUB_TOKEN")
    if not token:
        parser.error("the server requires FITTEE_FEEDBACK_GITHUB_TOKEN")
    os.umask(0o077)
    with ThreadingHTTPServer(("127.0.0.1", args.port), Handler) as server:
        server.relay = Relay(args.database, lambda body: github_comment(token, body))
        server.serve_forever()


if __name__ == "__main__":
    main()
