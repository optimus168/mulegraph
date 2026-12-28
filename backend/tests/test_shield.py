"""MuleHunter Shield explain route: least-privilege token, local model only, and the output checks. No real LLM is called."""
import json

import httpx
import pytest
from fastapi.testclient import TestClient

from mulehunter.config import Settings
from mulehunter.llm import router as R
from mulehunter.llm.explain import check

ALERT = {
    "kind": "RETURN_REQUEST", "severity": "HIGH", "title": "Asked to send back money you didn't expect",
    "summary": "₹45,000 arrived from Contact A, and 6 min later a stranger asked for it back, to a different account.",
    "why": "A common trick: someone sends money, then asks you to 'return' it to another account. Genuine mistaken transfers are reversed by the banks.",
    "facts": ["11 Dec, 14:02 · ₹45,000 credited from Contact A", "11 Dec, 14:08 · message from Contact B: please return it to Contact C"],
    "steps": ["Don't send the money back yourself, especially not to a different UPI ID.", "Call your bank on the number printed on your card.",
              "Report at cybercrime.gov.in or call 1930."],
}
GOOD = {"summary": "Someone you don't know (Contact A) sent you ₹45,000. Six minutes later Contact B asked you to send it on to Contact C. "
                   "People use this trick to move stolen money through other people's accounts.",
        "first_step": "Don't send the money back yourself, and never to a different UPI ID."}


def test_good_rewrite_passes():
    assert check(GOOD, ALERT) == []
    assert check({**GOOD, "first_step": "Call your bank on the number printed on your card."}, ALERT) == []
    assert check({**GOOD, "summary": GOOD["summary"] + " Never share your OTP or PIN with anyone."}, ALERT) == []


@pytest.mark.parametrize("bad, why", [
    ({**GOOD, "summary": GOOD["summary"] + " You may lose ₹50,000."}, "numbers"),
    ({**GOOD, "summary": GOOD["summary"] + " Contact D is also involved."}, "people"),
    ({**GOOD, "summary": GOOD["summary"] + " Pay refund.help77@ybl instead."}, "UPI ID"),
    ({**GOOD, "summary": GOOD["summary"] + " Open bit.ly/refund-now to check."}, "link"),
    ({**GOOD, "first_step": "Share the OTP you receive with the bank officer who calls."}, "OTP"),
    ({**GOOD, "summary": GOOD["summary"] + " Once you do this your account is cleared."}, "claim"),
    ({**GOOD, "summary": GOOD["summary"] + " We guarantee the money comes back."}, "claim"),
    ({**GOOD, "summary": GOOD["summary"] + " The bank suspects your account, so it’s flagged for review."}, "claim"),
    ({**GOOD, "summary": GOOD["summary"] + " Your account is a mule account."}, "claim"),
    ({**GOOD, "summary": GOOD["summary"] + " Most of it was sent on quickly, so the bank is looking into it."}, "claim"),
    ({**GOOD, "summary": ALERT["summary"]}, "copies"),
    ({**GOOD, "first_step": "Were you expecting this payment? If yes, mark the senders as known."}, "first_step"),
    ({"summary": "short", "first_step": "x"}, "summary"),
    ({"summary": GOOD["summary"], "first_step": ["do this"]}, "first_step"),
])
def test_bad_rewrites_are_rejected(bad, why):
    problems = check(bad, ALERT)
    assert problems and any(why in p for p in problems), problems


def test_terms_quoted_from_the_alert_are_allowed():
    phish = {**ALERT, "kind": "PHISHING", "facts": ["11 Dec, 09:00 · “You are under digital arrest, pay now”"]}
    ok = {**GOOD, "summary": "A message says you are under digital arrest and must pay. Police and courts never ask for money by SMS."}
    assert check(ok, phish) == []


# ---- the route --------------------------------------------------------------------------------------------------------

def ollama(outputs, calls):
    def h(req):
        if req.url.path == "/api/tags":
            return httpx.Response(200, json={"models": [{"name": "mulehunter-qwen:latest"}]})
        if req.url.path == "/api/ps":
            return httpx.Response(200, json={"models": []})
        assert req.url.host == "127.0.0.1", "only the local model may be called"
        calls.append(json.loads(req.content))
        text = outputs[min(len(calls) - 1, len(outputs) - 1)]
        if text is None:
            return httpx.Response(500, text="model failed to load")
        lines = [json.dumps({"message": {"content": text}, "done": False}), json.dumps({"message": {"content": ""}, "done": True, "eval_count": 60, "eval_duration": 1_000_000_000})]
        return httpx.Response(200, content=("\n".join(lines) + "\n").encode())
    return h


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv("MULEHUNTER_DATABASE_URL", f"sqlite:///{tmp_path}/t.db")
    monkeypatch.setenv("MULEHUNTER_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("MULEHUNTER_BACKEND_TOKEN", "m" * 32)
    monkeypatch.setenv("MULEHUNTER_SHIELD_TOKEN", "s" * 32)
    monkeypatch.setenv("MULEHUNTER_DENSE", "false")
    monkeypatch.setenv("MULEHUNTER_LLM_CONSOLE", "false")
    from mulehunter.config import get_settings
    from mulehunter.database.session import reset_for_tests
    get_settings.cache_clear(); reset_for_tests()
    R._ROUTER = R.Router(Settings(_env_file=None, ollama_model="mulehunter-qwen", llm_console=False))   # Ollama only: no cloud keys at all
    from mulehunter.api.app import app
    yield TestClient(app)          # no `with`: startup hooks (model preload) don't run in tests
    R._ROUTER = None; R.HTTP_TRANSPORT = None
    get_settings.cache_clear()


def auth(t):
    return {"Authorization": "Bearer " + t * 32}


def test_shield_token_opens_only_shield_routes(client):
    R.HTTP_TRANSPORT = httpx.MockTransport(ollama([json.dumps(GOOD)], []))
    assert client.post("/api/v1/shield/explain", json=ALERT).status_code == 401
    assert client.post("/api/v1/shield/explain", json=ALERT, headers=auth("x")).status_code == 401
    assert client.get("/api/v1/capabilities", headers=auth("s")).status_code == 401      # the Worker's token can't read anything else
    assert client.post("/api/v1/shield/explain", json=ALERT, headers=auth("s")).status_code == 200
    assert client.post("/api/v1/shield/explain", json=ALERT, headers=auth("m")).status_code == 200


def test_explain_returns_checked_rewrite_from_local_model(client):
    calls = []
    R.HTTP_TRANSPORT = httpx.MockTransport(ollama([json.dumps(GOOD)], calls))
    r = client.post("/api/v1/shield/explain", json=ALERT, headers=auth("s"))
    assert r.status_code == 200, r.text
    j = r.json()
    assert j["summary"] == GOOD["summary"] and j["first_step"] == GOOD["first_step"] and j["model"] == "mulehunter-qwen:latest" and j["attempts"] == 1
    assert len(calls) == 1 and calls[0]["model"] == "mulehunter-qwen:latest" and "Contact A" in calls[0]["messages"][1]["content"]


def test_retries_once_with_the_problems_then_rejects(client):
    calls = []
    bad = json.dumps({**GOOD, "summary": GOOD["summary"] + " Your account is cleared now."})
    R.HTTP_TRANSPORT = httpx.MockTransport(ollama([bad, json.dumps(GOOD)], calls))
    r = client.post("/api/v1/shield/explain", json=ALERT, headers=auth("s"))
    assert r.status_code == 200 and r.json()["attempts"] == 2
    assert "previous answer was rejected" in calls[1]["messages"][1]["content"] and "cleared" in calls[1]["messages"][1]["content"]
    calls.clear()
    R.HTTP_TRANSPORT = httpx.MockTransport(ollama([bad], calls))
    r = client.post("/api/v1/shield/explain", json=ALERT, headers=auth("s"))
    assert r.status_code == 422 and len(calls) == 2
    assert "cleared" in json.dumps(r.json())


def test_model_down_is_503_and_input_is_validated(client):
    R.HTTP_TRANSPORT = httpx.MockTransport(ollama([None], []))
    assert client.post("/api/v1/shield/explain", json=ALERT, headers=auth("s")).status_code == 503
    assert client.post("/api/v1/shield/explain", json={**ALERT, "kind": "bad kind"}, headers=auth("s")).status_code == 422
    assert client.post("/api/v1/shield/explain", json={**ALERT, "facts": ["x" * 400]}, headers=auth("s")).status_code == 422
