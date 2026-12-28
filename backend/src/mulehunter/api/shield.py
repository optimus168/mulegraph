"""Routes for the MuleHunter Shield Android app (reached through the shield Worker, never directly by phones).

Authorised by MULEHUNTER_SHIELD_TOKEN, which opens only these routes (the main backend token also works here). Keeping it separate means
the Worker that phones talk to cannot read runs, alerts or uploads.
"""
from __future__ import annotations

import hmac
import time
from typing import Annotated

from fastapi import APIRouter, Depends, Header, HTTPException
from pydantic import BaseModel, Field, StringConstraints

from ..config import get_settings
from ..llm import explain as X
from ..llm.console import say

Line = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=320)]


def require_shield_token(authorization: str = Header(default="")) -> None:
    st = get_settings()
    tokens = [t for t in (st.shield_token, st.backend_token) if t]
    if not tokens:
        if st.allow_no_auth:
            return
        raise HTTPException(503, "server misconfigured: MULEHUNTER_SHIELD_TOKEN is not set")
    if not any(hmac.compare_digest(authorization.encode(), f"Bearer {t}".encode()) for t in tokens):
        raise HTTPException(401, "invalid or missing bearer token")


router = APIRouter(prefix="/api/v1/shield", dependencies=[Depends(require_shield_token)])


class ExplainBody(BaseModel):
    kind: str = Field(pattern=r"^[A-Z_]{3,32}$")
    severity: str = Field(pattern=r"^(LOW|MEDIUM|HIGH)$")
    title: Line
    summary: Annotated[str, StringConstraints(strip_whitespace=True, max_length=700)] = ""
    why: Annotated[str, StringConstraints(strip_whitespace=True, max_length=700)] = ""
    facts: list[Line] = Field(default_factory=list, max_length=10)
    steps: list[Line] = Field(default_factory=list, max_length=8)


@router.post("/explain")
def explain(body: ExplainBody) -> dict:
    """Explain one alert (or one simulator comparison) in plain words with the local model: a short summary and the first step to take.
    503 when the model isn't running; 422 when its answers fail the checks twice. The app then keeps its own wording, so failing is safe."""
    from ..llm.router import LLMError, get_router
    r = get_router()
    if not r.available():
        raise HTTPException(503, "local model not configured")
    if not any(p == "ollama" for p, _ in r.candidates()) and not any(p == "ollama" for p, _ in r.candidates(force=True)):
        raise HTTPException(503, "local model not available")       # (re-checked here: Ollama may have started after the backend)
    alert = body.model_dump()
    say(f"[shield] explain {body.kind} · {len(body.facts)} facts · {len(body.steps)} steps", "cyan")
    t0, problems, tried = time.time(), None, 0
    for _ in range(2):
        tried += 1
        try:
            res = r.run(X.system_for(body.kind), X.build(alert, problems), X.parser(alert), budget_s=100, pick="local")
        except LLMError as e:
            msg = str(e)
            if "no local model" in msg or "cooling down" in msg:
                raise HTTPException(503, "local model not available") from None
            problems = [p for a in msg.split("; ") for p in [a.split("unusable output: ", 1)[-1]] if p][:6]
            if "network:" in msg or "server error" in msg:
                raise HTTPException(503, "local model not available") from None
            continue
        say(f"[shield] explanation passed the checks · {time.time() - t0:.1f} s", "green")
        return {**res.value, "model": res.model, "checked": ["numbers", "contacts", "links", "no credential requests", "no clearance claims", "own words", "step from the alert"],
                "attempts": tried, "elapsed_ms": round((time.time() - t0) * 1000)}
    say(f"[shield] explanation rejected twice ({'; '.join(problems or [])[:160]}) · the app keeps its own text", "yellow")
    raise HTTPException(422, {"error": "the explanation failed the safety checks", "problems": problems or []})
