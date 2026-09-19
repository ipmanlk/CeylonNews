"""Headless-browser fetch service for Ceylon News.

The API calls this service for pages that need JavaScript to render. Chrome is
by far the most expensive part of the scraping pipeline, so access to it is
deliberately narrow:

* one process owns one browser,
* a semaphore allows `BROWSER_MAX_CONCURRENCY` scrapes at a time,
* requests wait in a bounded queue and get a 503 rather than piling up forever,
* the browser is closed again after `BROWSER_IDLE_SHUTDOWN_SECONDS` of quiet.

That keeps a stray burst from turning into several Chrome processes competing
for memory on a small host.
"""

from __future__ import annotations

import atexit
import logging
import os
import re
import subprocess
import threading
import time
from dataclasses import dataclass

from flask import Flask, jsonify, request

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s %(name)s %(message)s",
)
logger = logging.getLogger("browser-api")

app = Flask(__name__)


class QueueFullError(Exception):
    """Raised when the wait list is already at its limit."""


class QueueTimeoutError(Exception):
    """Raised when a request waited for a browser slot for too long."""


class ScrapeError(Exception):
    """Raised when a page could not be fetched."""


@dataclass(frozen=True)
class Config:
    max_concurrency: int = 1
    max_queue: int = 8
    queue_timeout: float = 60.0
    idle_shutdown_seconds: float = 300.0
    max_wait_time: float = 30.0
    default_wait_time: float = 10.0
    chrome_version: str | None = None
    chrome_major_version: int | None = None
    chromedriver_path: str | None = "/usr/local/bin/chromedriver"
    user_agent: str | None = None

    @classmethod
    def from_env(cls) -> "Config":
        raw_major = os.environ.get("CHROME_MAJOR_VERSION", "").strip()
        chrome_version = _detect_chrome_version()
        major = int(raw_major) if raw_major.isdigit() else _major_of(chrome_version)
        return cls(
            max_concurrency=max(1, _env_int("BROWSER_MAX_CONCURRENCY", 1)),
            max_queue=max(0, _env_int("BROWSER_MAX_QUEUE", 8)),
            queue_timeout=max(1.0, _env_float("BROWSER_QUEUE_TIMEOUT", 60.0)),
            idle_shutdown_seconds=_env_float("BROWSER_IDLE_SHUTDOWN_SECONDS", 300.0),
            max_wait_time=max(1.0, _env_float("BROWSER_WAIT_TIME_MAX", 30.0)),
            default_wait_time=max(1.0, _env_float("BROWSER_WAIT_TIME_DEFAULT", 10.0)),
            chrome_version=chrome_version,
            chrome_major_version=major,
            chromedriver_path=os.environ.get(
                "BROWSER_CHROMEDRIVER_PATH", "/usr/local/bin/chromedriver"
            ).strip()
            or None,
            user_agent=os.environ.get("BROWSER_USER_AGENT", "").strip()
            or _browser_user_agent(chrome_version),
        )


def _env_int(name: str, default: int) -> int:
    raw = os.environ.get(name, "").strip()
    try:
        return int(raw)
    except ValueError:
        return default


def _env_float(name: str, default: float) -> float:
    raw = os.environ.get(name, "").strip()
    try:
        return float(raw)
    except ValueError:
        return default


def _detect_chrome_version() -> str | None:
    # The User-Agent must carry the real Chrome version, so it is read once at
    # startup instead of pinned to a number that goes stale between builds.
    try:
        output = subprocess.check_output(
            ["google-chrome", "--version"], text=True, stderr=subprocess.DEVNULL
        )
    except (OSError, subprocess.SubprocessError):
        return None
    match = re.search(r"(\d+\.\d+\.\d+\.\d+)", output)
    return match.group(1) if match else None


def _major_of(version: str | None) -> int | None:
    if not version:
        return None
    head = version.split(".", 1)[0]
    return int(head) if head.isdigit() else None


def _browser_user_agent(version: str | None) -> str | None:
    # Headless Chrome advertises "HeadlessChrome" in its User-Agent, which is a
    # reliable bot signal. The override replaces it with the same build's normal
    # identity.
    if not version:
        return None
    return (
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
        f"(KHTML, like Gecko) Chrome/{version} Safari/537.36"
    )


class BrowserGate:
    """Limits how many scrapes use the browser and how many wait for it.

    `acquire` raises `QueueFullError` straight away when the wait list is full,
    and returns False when waiting would exceed the caller's timeout, so a
    saturated service sheds load instead of holding threads open.
    """

    def __init__(self, concurrency: int, max_queue: int):
        self._concurrency = concurrency
        self._max_queue = max_queue
        self._condition = threading.Condition()
        self._active = 0
        self._waiting = 0

    def acquire(self, timeout: float) -> bool:
        deadline = time.monotonic() + timeout
        with self._condition:
            if self._active < self._concurrency:
                self._active += 1
                return True

            if self._waiting >= self._max_queue:
                raise QueueFullError(f"queue is full ({self._max_queue} waiting)")

            self._waiting += 1
            try:
                while self._active >= self._concurrency:
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        return False
                    self._condition.wait(remaining)

                self._active += 1
                return True
            finally:
                self._waiting -= 1

    def release(self) -> None:
        with self._condition:
            self._active = max(0, self._active - 1)
            self._condition.notify()

    def snapshot(self) -> dict[str, int]:
        with self._condition:
            return {
                "active": self._active,
                "waiting": self._waiting,
                "concurrency": self._concurrency,
                "max_queue": self._max_queue,
            }


# URL patterns whose download we skip. Images and media are the bulk of the
# bytes and none of the text. Stylesheets, fonts and scripts are left alone so
# the request profile still resembles a normal browser.
BLOCKED_RESOURCE_PATTERNS = [
    "*.png",
    "*.jpg",
    "*.jpeg",
    "*.gif",
    "*.webp",
    "*.svg",
    "*.ico",
    "*.mp4",
    "*.webm",
    "*.mp3",
    "*.avi",
    "*.flv",
]

# Bot-protection interstitials report `document.readyState` complete before the
# real page exists. The scraper waits for these to clear rather than returning
# the challenge markup as the article.
CHALLENGE_TITLE_MARKERS = (
    "just a moment",
    "checking your browser",
    "attention required",
)
CHALLENGE_BODY_MARKERS = (
    "cf-chl",
    "_cf_chl_opt",
    "cf-challenge",
    "challenge-platform",
)

# Installed before each page's own scripts. undetected-chromedriver removes the
# driver-level automation hooks; this fills the remaining browser-surface gaps.
# The software renderer and the small default screen are the two tells headless
# Chrome leaves behind, and some pages read the runtime object Chrome exposes.
STEALTH_SCRIPT = """
(() => {
    const vendor = 'Google Inc. (Intel)';
    const renderer =
        'ANGLE (Intel, Mesa Intel(R) UHD Graphics 620 (KBL GT2), ' +
        'OpenGL 4.6 (Core Profile) Mesa 23.0.4)';
    const contexts = [window.WebGLRenderingContext, window.WebGL2RenderingContext].filter(Boolean);
    const originals = contexts.map((ctor) => ctor.prototype.getParameter);
    contexts.forEach((ctor, index) => {
        const original = originals[index];
        ctor.prototype.getParameter = function getParameter(parameter) {
            if (parameter === 37445) return vendor;
            if (parameter === 37446) return renderer;
            return original.apply(this, [parameter]);
        };
    });
    if (window.chrome && !window.chrome.runtime) {
        window.chrome.runtime = {
            id: undefined,
            connect: () => ({
                onDisconnect: { addListener() {} },
                onMessage: { addListener() {} },
                postMessage() {},
            }),
            sendMessage: () => {},
        };
    }
    const screenProto = Object.getPrototypeOf(window.screen);
    const pin = (name, value) => {
        Object.defineProperty(screenProto, name, {
            configurable: true,
            get: () => value,
        });
    };
    pin('width', window.outerWidth || 1920);
    pin('availWidth', window.outerWidth || 1920);
    pin('height', window.outerHeight || 1080);
    pin('availHeight', window.outerHeight || 1080);
})();
"""

# Fetched from inside the page so the request carries the browser's cookies
# (some feeds sit behind a challenge) and returns the raw body.
RAW_FETCH_SCRIPT = """
const url = arguments[0];
const done = arguments[arguments.length - 1];
fetch(url, {
    credentials: 'include',
    headers: { 'Accept': 'application/rss+xml, application/xml, text/xml, */*' },
})
    .then((response) => response.text())
    .then((text) => done({ ok: true, text }))
    .catch((error) => done({ ok: false, error: String(error) }));
"""


class BrowserScraper:
    def __init__(self, config: Config):
        self._config = config
        self._gate = BrowserGate(config.max_concurrency, config.max_queue)
        self._driver = None
        self._driver_lock = threading.Lock()
        self._last_used = time.monotonic()
        self._started_at = time.monotonic()
        self._pages_fetched = 0
        self._stop = threading.Event()
        self._idle_thread = threading.Thread(
            target=self._watch_idle, name="browser-idle-watch", daemon=True
        )
        self._idle_thread.start()
        atexit.register(self.shutdown)

    # -- public API -------------------------------------------------------

    def scrape(self, url: str, wait_time: float) -> dict:
        if not self._gate.acquire(self._config.queue_timeout):
            raise QueueTimeoutError("timed out waiting for a browser slot")

        try:
            self._last_used = time.monotonic()
            self._pages_fetched += 1
            return self._scrape_with_retry(url, self._clamp_wait(wait_time))
        finally:
            self._last_used = time.monotonic()
            self._gate.release()

    def health(self) -> dict:
        gate = self._gate.snapshot()
        return {
            "status": "healthy",
            "browser_ready": self._driver_is_alive(),
            "pages_fetched": self._pages_fetched,
            "uptime_seconds": round(time.monotonic() - self._started_at, 1),
            **gate,
        }

    def shutdown(self) -> None:
        self._stop.set()
        self._quit_driver()

    # -- scraping ---------------------------------------------------------

    def _clamp_wait(self, wait_time: float) -> float:
        try:
            value = float(wait_time)
        except (TypeError, ValueError):
            value = self._config.default_wait_time
        return min(self._config.max_wait_time, max(1.0, value))

    def _scrape_with_retry(self, url: str, wait_time: float) -> dict:
        result = self._scrape_once(url, wait_time)
        if result["success"]:
            return result

        # A dead session is the usual cause of a failed fetch, so retry once
        # on a fresh browser before reporting the failure.
        logger.warning("scrape of %s failed, retrying with a new browser", url)
        self._quit_driver()
        return self._scrape_once(url, wait_time)

    def _scrape_once(self, url: str, wait_time: float) -> dict:
        driver = self._get_driver()
        try:
            logger.info("fetching %s (wait_time=%ss)", url, wait_time)
            self._prepare_driver(driver)
            driver.get(url)
            self._wait_for_ready(driver, wait_time)

            if _looks_like_feed(url):
                html = self._fetch_raw(driver, url) or driver.page_source
            else:
                html = driver.page_source

            if not html:
                raise ScrapeError("empty page source")

            return {"success": True, "html": html, "url": url}
        except ScrapeError:
            raise
        except Exception as error:  # noqa: BLE001 - reported to the caller as-is
            logger.error("error scraping %s: %s", url, error)
            if not self._driver_is_alive():
                self._quit_driver()
            raise ScrapeError(str(error)) from error

    def _prepare_driver(self, driver) -> None:
        # The stealth patch and the blocking rules have to be armed before
        # navigation, otherwise the first paint runs without them and pays for
        # every blocked asset.
        driver.execute_cdp_cmd(
            "Page.addScriptToEvaluateOnNewDocument", {"source": STEALTH_SCRIPT}
        )
        driver.execute_cdp_cmd("Network.enable", {})
        driver.execute_cdp_cmd("Network.setBlockedURLs", {"urls": BLOCKED_RESOURCE_PATTERNS})

    def _wait_for_ready(self, driver, wait_time: float) -> None:
        from selenium.webdriver.support.ui import WebDriverWait

        def document_ready(d) -> bool:
            try:
                return d.execute_script("return document.readyState") == "complete"
            except Exception:  # noqa: BLE001 - the page may still be navigating
                return False

        try:
            WebDriverWait(driver, wait_time, poll_frequency=0.25).until(document_ready)
        except Exception as error:  # noqa: BLE001 - timeout is not fatal on its own
            logger.warning("page did not report ready within %ss: %s", wait_time, error)

        self._wait_for_challenge(driver, wait_time)

        # Give scripts that render after load a brief window, without paying a
        # fixed multi-second sleep on every page.
        time.sleep(0.5)

    def _wait_for_challenge(self, driver, wait_time: float) -> None:
        # A bot-protection interstitial reports ready before the real page
        # exists. Waiting lets the browser solve the challenge and hand back
        # the page instead of the challenge markup.
        deadline = time.monotonic() + wait_time
        while time.monotonic() < deadline:
            if not self._looks_like_challenge(driver):
                return
            time.sleep(0.5)
        logger.warning("page still looks like a challenge after %.0fs", wait_time)

    def _looks_like_challenge(self, driver) -> bool:
        try:
            title = (driver.title or "").lower()
            body = driver.page_source[:4096].lower()
        except Exception:  # noqa: BLE001 - navigation may still be settling
            return True
        if any(marker in title for marker in CHALLENGE_TITLE_MARKERS):
            return True
        return any(marker in body for marker in CHALLENGE_BODY_MARKERS)

    def _fetch_raw(self, driver, url: str) -> str | None:
        try:
            driver.set_script_timeout(self._config.max_wait_time)
            result = driver.execute_async_script(RAW_FETCH_SCRIPT, url)
        except Exception as error:  # noqa: BLE001 - fall back to page source
            logger.warning("raw fetch of %s failed: %s", url, error)
            return None

        if isinstance(result, dict) and result.get("ok") and result.get("text"):
            return result["text"]
        return None

    # -- driver lifecycle -------------------------------------------------

    def _get_driver(self):
        with self._driver_lock:
            if self._driver is not None and self._driver_is_alive():
                return self._driver

            self._quit_driver_locked()
            self._driver = self._create_driver()
            return self._driver

    def _create_driver(self):
        import undetected_chromedriver as uc

        options = uc.ChromeOptions()
        # The container runs an unprivileged user without its own PID or
        # /dev/shm, so these two are required rather than cosmetic.
        options.add_argument("--no-sandbox")
        options.add_argument("--disable-dev-shm-usage")
        options.add_argument("--disable-gpu")
        # New headless keeps the automation surface closer to a real window
        # than the legacy headless mode.
        options.add_argument("--headless=new")
        options.add_argument("--window-size=1920,1080")
        options.add_argument("--lang=en-US")
        options.add_argument("--disable-blink-features=AutomationControlled")
        # Trim background work a page cannot observe.
        options.add_argument("--disable-background-networking")
        options.add_argument("--disable-background-timer-throttling")
        options.add_argument("--disable-component-update")
        options.add_argument("--disable-default-apps")
        options.add_argument("--disable-extensions")
        options.add_argument("--disable-features=Translate,MediaRouter")
        options.add_argument("--disable-popup-blocking")
        options.add_argument("--disable-sync")
        options.add_argument("--metrics-recording-only")
        options.add_argument("--mute-audio")
        options.add_argument("--no-first-run")
        options.add_argument("--renderer-process-limit=1")
        if self._config.user_agent:
            options.add_argument("--user-agent=" + self._config.user_agent)

        # Images and media are skipped; stylesheets, fonts and scripts load so
        # the request profile still resembles a normal browser.
        prefs = {
            "profile.managed_default_content_settings.images": 2,
            "profile.default_content_setting_values.images": 2,
            "profile.managed_default_content_settings.media_stream": 2,
            "profile.default_content_setting_values.media_stream": 2,
            # Deny prompts without removing the Notification API, which the
            # command-line flag would do.
            "profile.default_content_setting_values.notifications": 2,
        }
        options.add_experimental_option("prefs", prefs)

        driver_path = self._config.chromedriver_path
        if driver_path and not os.path.exists(driver_path):
            logger.warning("chromedriver %s is missing; falling back to download", driver_path)
            driver_path = None

        logger.info("starting browser")
        driver = uc.Chrome(
            options=options,
            version_main=self._config.chrome_major_version,
            driver_executable_path=driver_path,
        )
        driver.implicitly_wait(0)
        return driver

    def _driver_is_alive(self) -> bool:
        if self._driver is None:
            return False
        try:
            self._driver.title
            return True
        except Exception:  # noqa: BLE001 - any command failing means it is gone
            return False

    def _quit_driver(self) -> None:
        with self._driver_lock:
            self._quit_driver_locked()

    def _quit_driver_locked(self) -> None:
        if self._driver is None:
            return
        logger.info("closing browser")
        try:
            self._driver.quit()
        except Exception:  # noqa: BLE001 - already gone is fine
            pass
        self._driver = None

    def _watch_idle(self) -> None:
        # Idle shutdown keeps the container's memory near zero between scrape
        # runs instead of holding a browser open for the whole hour.
        while not self._stop.wait(5.0):
            if self._config.idle_shutdown_seconds <= 0:
                continue
            if self._gate.snapshot()["active"] > 0:
                continue
            if time.monotonic() - self._last_used < self._config.idle_shutdown_seconds:
                continue
            self._quit_driver()


def _looks_like_feed(url: str) -> bool:
    lowered = url.lower()
    return any(marker in lowered for marker in ("rss", "feed", "xml"))


CONFIG = Config.from_env()
scraper = BrowserScraper(CONFIG)


@app.get("/")
def home():
    return jsonify(
        {
            "message": "Headless browser fetch API",
            "endpoint": "/scrape",
            "method": "GET",
            "params": {
                "url": "URL to fetch (required)",
                "wait_time": "Maximum seconds to wait for the page to settle",
            },
            "example": "/scrape?url=https://example.com&wait_time=10",
        }
    )


@app.get("/scrape")
def scrape():
    url = request.args.get("url")
    if not url:
        return jsonify({"success": False, "error": "URL parameter is required"}), 400

    wait_time = request.args.get("wait_time", CONFIG.default_wait_time)

    try:
        result = scraper.scrape(url, wait_time)
    except QueueFullError as error:
        return _retry_later(str(error), 30)
    except QueueTimeoutError as error:
        return _retry_later(str(error), 30)
    except ScrapeError as error:
        return jsonify({"success": False, "error": str(error), "url": url}), 500
    except Exception as error:  # noqa: BLE001 - last line of defence
        logger.exception("unexpected error scraping %s", url)
        return jsonify({"success": False, "error": str(error), "url": url}), 500

    return jsonify(result)


@app.get("/health")
def health():
    return jsonify(scraper.health())


def _retry_later(message: str, seconds: int):
    response = jsonify({"success": False, "error": message})
    response.status_code = 503
    response.headers["Retry-After"] = str(seconds)
    return response


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=8000, debug=False)
