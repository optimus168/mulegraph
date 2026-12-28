"""Plain-language rewrites of a MuleHunter Shield (Android app) alert, by the local model only.

The phone's rules decide what is flagged and which steps to take; this only rewrites the explanation for someone who is not an expert:
a short summary and the single most important first step. The app keeps showing its own full list of steps.
* Local Ollama only (pick="local"): the alert is personal data and never goes to a cloud LLM.
* The phone replaces names, UPI IDs and phone numbers with "Contact A", "Contact B"... before sending, and puts them back afterwards.
* The output is checked against the input. It may not add a number, contact, handle or link that isn't in the alert, ask for an OTP, PIN or
  password, claim the account is cleared, safe or guaranteed, copy the alert instead of explaining it, or give a first step that isn't one of
  the alert's own steps. A rejected output is never shown; the app keeps its own text.
"""
from __future__ import annotations

import difflib
import json
import re

_RULES = """You are a kind helper explaining a bank-safety alert to a worried person in India who is not a banking expert.
Explain it in your own simple, everyday words, the way you would talk to a friend. Do not copy sentences from ALERT; rephrase them.
"summary": 2 or 3 short sentences: what happened, and why it can be a problem (use ALERT.why).
"first_step": the single most important step from ALERT.steps, said simply in under 20 words.
Use only information in ALERT. Do not add any number, amount, time, name, UPI ID, phone number or link that is not in ALERT. Refer to people exactly as ALERT does (for example "Contact A").
Never say or suggest the account is cleared, safe, unfrozen or no longer flagged, or that anything is guaranteed: only the bank decides that.
You don't know what the bank, the police or anyone else is doing or thinks. Never say the bank is looking into it, suspects the reader, or has flagged, frozen or blocked anything. Say what CAN happen instead (for example "an account used like this can be frozen").
Never ask for an OTP, PIN, password, CVV or card number. You may tell the reader never to share them.
Do not blame the reader.
Return JSON only: {"summary": "...", "first_step": "..."}"""

# Style examples. The one shown is never the same kind as the alert, so its content can't be copied into the answer.
_EXAMPLES = [
    ("FAN_IN",
     {"kind": "FAN_IN", "title": "Payments from 3 people you don't know", "summary": "3 unfamiliar senders paid ₹36,500 into your account within 8 min.",
      "facts": ["10 Dec, 11:00 · received ₹9,800 from Contact A", "10 Dec, 11:04 · received ₹12,500 from Contact B", "10 Dec, 11:08 · received ₹14,200 from Contact C"],
      "why": "Scam money is often split across several victims and paid into one account before being moved again.",
      "steps": ["Check whether you expected each of these payments. If you did, mark the senders as known.", "If you didn't, don't move or withdraw the money: call your bank on the number printed on your card."]},
     {"summary": "Three people you don't seem to know (Contact A, Contact B and Contact C) sent you ₹36,500 in total within a few minutes. "
                 "Money taken from scam victims is often collected in one person's account like this before it is moved on.",
      "first_step": "If you didn't expect this money, don't move or withdraw it, and call your bank."}),
    ("PHISHING",
     {"kind": "PHISHING", "title": "Message asking for details or threatening your account", "summary": "A mobile number ending 3344 sent a message that pressures you about your KYC.",
      "facts": ["9 Dec, 18:30 · “Your KYC has expired, account will be blocked today. Update now: hxxp://kyc-upd[.]top”"],
      "why": "Banks never ask for an OTP, PIN, password or a payment through an SMS link. These messages are used to take over accounts.",
      "steps": ["Don't open the link or call back the number in the message.", "Never share an OTP, PIN or password with anyone."]},
     {"summary": "Someone texted you saying your KYC has expired and your account will be blocked unless you open a link. "
                 "Real banks don't do this by SMS; messages like this are used to get into people's accounts.",
      "first_step": "Don't open the link or call the number back."}),
]


def system_for(kind: str) -> str:
    ex_in, ex_out = next((i, o) for k, i, o in _EXAMPLES if k != kind)
    return _RULES + "\n\nExample (a different alert, only to show the style):\nALERT: " + json.dumps(ex_in, ensure_ascii=False) + "\nAnswer: " + json.dumps(ex_out, ensure_ascii=False)


# Repeated in the user turn: the fine-tuned model tends to restate evidence verbatim unless the task is spelled out next to the alert.
TASK = ("TASK: Explain this alert to a 12-year-old in 2 or 3 short sentences, using everyday words that are different from the alert's wording. "
        "Do not reuse any sentence from the alert. Then give the first thing to do, from ALERT.steps, in under 15 simple words. "
        'Return JSON only: {"summary": "...", "first_step": "..."}')


def build(alert: dict, problems: list[str] | None = None) -> str:
    fix = ("\nYour previous answer was rejected. Fix these problems:\n- " + "\n- ".join(problems[:6])) if problems else ""
    return "ALERT:\n" + json.dumps(alert, ensure_ascii=False, separators=(",", ":")) + "\n\n" + TASK + fix


ALLOWED_NUMBERS = {"1930"}
SAFE_HOSTS = {"cybercrime.gov.in", "sancharsaathi.gov.in"}
NUM = re.compile(r"\d[\d,]*(?:\.\d+)?")
CONTACT = re.compile(r"\bContact [A-Z]\b")
HANDLE = re.compile(r"[\w.+-]+@[\w.-]+")
HOST = re.compile(r"\b(?:https?://|www\.)\S+|\b[a-z0-9-]{2,}(?:\.[a-z0-9-]{2,})*\.(?:ly|in|com|net|org|xyz|top|info|co|me|link|site|online|app|io|gl|cc|tk|click|live|shop|ru|cn)\b", re.I)
CREDENTIAL = re.compile(r"\b(otp|one[- ]time password|pin|mpin|password|passcode|cvv|card number|card details)\b", re.I)
HAND_OVER = re.compile(r"\b(share|send|tell|give|provide|enter|type|reply|forward|read out|disclose|confirm|say)\b", re.I)   # "change your UPI PIN" is fine
NEGATION = re.compile(r"\b(never|not|don't|do not|dont|no one|nobody|won't|will not|without)\b", re.I)
# Claims the app must never make. A term that the alert itself contains (e.g. a "digital arrest" scam message) is allowed.
FORBIDDEN = re.compile(
    r"\b(cleared|clean chit|no longer (?:flagged|at risk|a risk|suspicious)|(?:is|are|now|completely|totally|100%) safe|safe now|guarantee[ds]?|"
    r"risk[- ]free|no risk|unfreez\w*|unfrozen|(?:has|have) been (?:reversed|refunded|blocked|frozen|resolved)|we (?:have )?(?:blocked|frozen|reported|reversed)|"
    r"guilty|(?:you are|you're|you were) (?:a )?criminal|arrest\w*|"
    # what the bank, police or anyone else has decided or done: the app only sees messages, so it can't know
    r"(?:bank|police|they|it|account)\s+(?:suspects?|has flagged|flagged|is investigating|has (?:frozen|blocked|reported|reversed))|"
    r"(?:bank|police)\s+(?:is|are|has|have|will|already)\s+(?:\w+\s+)?(?:looking|checking|reviewing|investigating|watching|monitoring|aware|tracking|suspect\w*|flagg\w*|froz\w*|block\w*)|"
    r"(?:is|are|was|were|has been|have been|'s) (?:now )?(?:flagged|frozen|blocked|under review|under investigation|being investigated|reported to)|"
    r"(?:you are|you're|your account is|this is) (?:a |being used as a )?(?:money )?mule(?: account)?)\b", re.I)
STOP = set("that this with from your have will they them their there what when which about into than then just only also been were very must should could "
           "would each other some more most such like over before after where while does dont don't".split())


def _numbers(text: str) -> set[str]:
    out = set()
    for m in NUM.findall(text):
        v = re.sub(r"\.0+$", "", m.replace(",", ""))
        out.add(v.lstrip("0") or "0")
    return out


def _stem(w: str) -> str:
    for suf in ("ing", "ed", "es", "s"):
        if w.endswith(suf) and len(w) - len(suf) >= 3:
            return w[: -len(suf)]
    return w


def _words(text: str) -> set[str]:
    return {_stem(w) for w in re.findall(r"[a-z']+", text.lower()) if len(w) >= 4 and w not in STOP}


def grounded(step: str, steps: list[str]) -> float:
    """Share of the step's content words found in the closest of the alert's own steps (0..1)."""
    w = _words(step)
    return max((len(w & _words(s)) / len(w) for s in steps), default=0.0) if w else 0.0


def _plain(s: str) -> str:
    return s.replace("\u2019", "'").replace("\u2018", "'").replace("\u201c", '"').replace("\u201d", '"')


def _source(alert: dict) -> str:
    return " ".join([alert.get("title", ""), alert.get("summary", ""), alert.get("why", ""), *alert.get("facts", []), *alert.get("steps", [])])


def check(out: dict, alert: dict) -> list[str]:
    """Problems with a rewrite, compared with the alert it came from. Empty list: it may be shown."""
    src = _source(alert)
    src_l = _plain(src).lower()
    summary, first = out.get("summary"), out.get("first_step")
    if not isinstance(summary, str) or not 30 <= len(summary.strip()) <= 600:
        return ["summary must be 30-600 characters"]
    if not isinstance(first, str) or not 8 <= len(first.strip()) <= 220:
        return ["first_step must be one short sentence"]
    text = _plain(summary + " " + first)
    problems = []
    new_nums = sorted(_numbers(text) - _numbers(src) - ALLOWED_NUMBERS)
    if new_nums:
        problems.append("uses numbers that are not in the alert: " + ", ".join(new_nums[:5]))
    new_contacts = sorted(set(CONTACT.findall(text)) - set(CONTACT.findall(src)))
    if new_contacts:
        problems.append("mentions people not in the alert: " + ", ".join(new_contacts))
    if any(h.lower() not in src_l for h in HANDLE.findall(text)):
        problems.append("contains a UPI ID or email address")
    if [h for h in HOST.findall(text) if h.lower().rstrip("/.") not in SAFE_HOSTS and h.lower() not in src_l]:
        problems.append("contains a link that is not in the alert")
    for sentence in re.split(r"(?<=[.!?])\s+|\n", text):
        if CREDENTIAL.search(sentence) and HAND_OVER.search(sentence) and not NEGATION.search(sentence):
            problems.append("seems to ask for an OTP, PIN, password or card details"); break
    bad = sorted({m.group(0).lower() for m in FORBIDDEN.finditer(text) if m.group(0).lower() not in src_l})
    if bad:
        problems.append("makes a claim the app can't make: " + ", ".join(bad[:4]))
    if alert.get("summary") and difflib.SequenceMatcher(None, summary.lower(), alert["summary"].lower()).ratio() >= 0.9:
        problems.append("copies the alert's summary instead of explaining it in simple words")
    if alert.get("steps") and grounded(first, alert["steps"]) < 0.4:
        problems.append("first_step must be one of ALERT.steps, said simply")
    return problems


def parser(alert: dict):
    """Router parse function: JSON in, checked dict out (raises ValueError so the router records the attempt as unusable)."""
    def parse(text: str) -> dict:
        t = re.sub(r"^```(?:json)?|```$", "", text.strip(), flags=re.M).strip()
        if not t.startswith("{"):
            m = re.search(r"\{.*\}", t, re.S)
            t = m.group(0) if m else t
        j = json.loads(t)
        if not isinstance(j, dict):
            raise ValueError("not a JSON object")
        problems = check(j, alert)
        if problems:
            raise ValueError("; ".join(problems))
        return {"summary": j["summary"].strip(), "first_step": j["first_step"].strip()}
    return parse
