"""Live progress lines for the backend terminal (./run-local.sh): which model is drafting, tokens streamed, speed, verifier results.
Writes to stderr; a terminal gets an updating line while tokens stream, a log file gets plain lines. Never prints prompts or evidence."""
from __future__ import annotations

import sys
import threading
import time

_lock = threading.Lock()
_live = False
_tty = sys.stderr.isatty()
C = {"dim": "\033[2m", "cyan": "\033[36m", "green": "\033[32m", "yellow": "\033[33m", "red": "\033[31m", "bold": "\033[1m", "off": "\033[0m"} if _tty else {k: "" for k in ("dim", "cyan", "green", "yellow", "red", "bold", "off")}


def _enabled() -> bool:
    from ..config import get_settings
    return get_settings().llm_console


def say(msg: str, color: str = "") -> None:
    """A finished line."""
    global _live
    if not _enabled():
        return
    with _lock:
        if _live:
            sys.stderr.write("\r\033[K" if _tty else "\n")
        sys.stderr.write(f"{C['dim']}{time.strftime('%H:%M:%S')}{C['off']} {C.get(color, '')}{msg}{C['off']}\n")
        sys.stderr.flush()
        _live = False


def live(msg: str) -> None:
    """An updating status line (terminal only; skipped when output goes to a file)."""
    global _live
    if not _tty or not _enabled():
        return
    with _lock:
        sys.stderr.write(f"\r\033[K{C['dim']}{time.strftime('%H:%M:%S')}{C['off']} {msg}")
        sys.stderr.flush()
        _live = True
