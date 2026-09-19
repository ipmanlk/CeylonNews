"""Tests for the browser fetch service.

Chrome is never started here; the queue and the HTTP surface are exercised
directly so the resource-control behaviour is covered without a browser.
"""

import threading
import time
import unittest
from unittest import mock

import app as browser_api
from app import BrowserGate, QueueFullError


class BrowserGateTests(unittest.TestCase):
    def test_second_acquire_waits_for_release(self):
        gate = BrowserGate(concurrency=1, max_queue=5)

        self.assertTrue(gate.acquire(timeout=1))
        # While the slot is held, a short wait must time out rather than pass.
        self.assertFalse(gate.acquire(timeout=0.05))

        gate.release()
        self.assertTrue(gate.acquire(timeout=1))
        gate.release()

    def test_full_queue_is_rejected_immediately(self):
        gate = BrowserGate(concurrency=1, max_queue=0)
        self.assertTrue(gate.acquire(timeout=1))
        try:
            with self.assertRaises(QueueFullError):
                gate.acquire(timeout=1)
        finally:
            gate.release()

    def test_snapshot_reports_active_and_waiting(self):
        gate = BrowserGate(concurrency=1, max_queue=5)
        self.assertTrue(gate.acquire(timeout=1))
        started = threading.Event()

        def waiter():
            started.set()
            gate.acquire(timeout=1)
            gate.release()

        thread = threading.Thread(target=waiter)
        thread.start()
        started.wait(1)
        deadline = time.monotonic() + 1
        while gate.snapshot()["waiting"] == 0 and time.monotonic() < deadline:
            time.sleep(0.01)

        snapshot = gate.snapshot()
        self.assertEqual(snapshot["active"], 1)
        self.assertEqual(snapshot["waiting"], 1)

        gate.release()
        thread.join(1)
        self.assertFalse(thread.is_alive())


class ScrapeRouteTests(unittest.TestCase):
    def setUp(self):
        self.client = browser_api.app.test_client()

    def test_missing_url_is_rejected(self):
        response = self.client.get("/scrape")
        self.assertEqual(response.status_code, 400)
        self.assertFalse(response.get_json()["success"])

    def test_success_shape_matches_the_go_client(self):
        with mock.patch.object(
            browser_api.scraper,
            "scrape",
            return_value={"success": True, "html": "<html></html>", "url": "https://x.test"},
        ):
            response = self.client.get("/scrape?url=https://x.test&wait_time=5")

        self.assertEqual(response.status_code, 200)
        body = response.get_json()
        self.assertTrue(body["success"])
        self.assertEqual(body["html"], "<html></html>")

    def test_full_queue_returns_503_with_retry_after(self):
        with mock.patch.object(
            browser_api.scraper, "scrape", side_effect=QueueFullError("queue is full")
        ):
            response = self.client.get("/scrape?url=https://x.test")

        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.headers["Retry-After"], "30")

    def test_scrape_failure_returns_500(self):
        with mock.patch.object(
            browser_api.scraper, "scrape", side_effect=browser_api.ScrapeError("boom")
        ):
            response = self.client.get("/scrape?url=https://x.test")

        self.assertEqual(response.status_code, 500)
        self.assertFalse(response.get_json()["success"])

    def test_wait_time_is_forwarded(self):
        scrape = mock.Mock(return_value={"success": True, "html": "x", "url": "x"})
        with mock.patch.object(browser_api.scraper, "scrape", scrape):
            self.client.get("/scrape?url=https://x.test&wait_time=5")

        scrape.assert_called_once_with("https://x.test", "5")

    def test_health_reports_queue_state(self):
        response = self.client.get("/health")
        self.assertEqual(response.status_code, 200)
        body = response.get_json()
        for key in ("status", "browser_ready", "active", "waiting", "max_queue"):
            self.assertIn(key, body)


class FeedDetectionTests(unittest.TestCase):
    def test_detects_common_feed_urls(self):
        for url in ("https://x.test/rss", "https://x.test/feed/", "https://x.test/a.xml"):
            self.assertTrue(browser_api._looks_like_feed(url), url)

    def test_ignores_article_urls(self):
        self.assertFalse(browser_api._looks_like_feed("https://x.test/news/some-story"))


if __name__ == "__main__":
    unittest.main()
