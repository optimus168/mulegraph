"""Build the fine-tuning set for the Copilot drafter (chat JSONL: system / user / assistant).

Every example uses the backend's real prompt (llm/drafter.py: SYSTEM + build_prompt) on alerts from synthetic datasets made by the
project generator (standard and hard mode, several sizes and seeds), with passages from the real retriever. The target answer is
written from the evidence bundle with varied phrasing, and EVERY target claim must pass the same strict verifier that checks live
LLM drafts (agents/investigate.verify, strict_text=True). Claims that fail are dropped, never "fixed" by hand.
~15 % are repair examples: the prompt carries verifier errors from a deliberately broken draft and the target is the corrected answer.
No LLM is called; synthetic data only. Run from backend/:  python -m finetune.build_dataset --n 900
"""
from __future__ import annotations

import argparse
import json
import random
import re
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
from mulehunter.agents.investigate import build_evidence, dur, query_for, usd, verify  # noqa: E402
from mulehunter.graph.features import compute_features  # noqa: E402
from mulehunter.graph.index import build_index  # noqa: E402
from mulehunter.graph.paths import find_paths, timeline_of  # noqa: E402
from mulehunter.ingestion.generator import generate_dataset, to_csv  # noqa: E402
from mulehunter.ingestion.validator import validate_csv  # noqa: E402
from mulehunter.llm.drafter import SYSTEM, build_prompt, parse  # noqa: E402
from mulehunter.rag.retrieval import CAVEAT, retrieve  # noqa: E402
from mulehunter.scoring.e1 import band_of, score_all  # noqa: E402

QUESTIONS = ["Summarize why this account was flagged.", "Who received the funds?", "How fast did the funds move?", "What are the limitations of this alert?",
             "Give me a short analyst note on this alert.", "Where did the money go after it arrived?", "Describe the flow of funds through this account.",
             "What does the evidence show about holding time?", "Which accounts were the main recipients?", "Explain the score and what it does not mean.",
             "Write the case summary for the reviewer.", "How much came in and how much went out?"]
SENT = re.compile(r"(?<=[.!?])\s+")


def passages_for(b: dict, question: str) -> list[dict]:
    """Same retrieval as agents/investigate.run_workflow."""
    ps = retrieve(query_for(b, question), 4)
    extra = retrieve("no single red flag is conclusive consider context and multiple indicators before reporting suspicious activity", 1, must=CAVEAT)
    if extra and extra[0]["chunk"]["chunk_id"] not in {p["chunk"]["chunk_id"] for p in ps}:
        ps.append({**extra[0], "role": "limits"})
    elif extra:
        ps = [{**p, "role": "limits"} if p["chunk"]["chunk_id"] == extra[0]["chunk"]["chunk_id"] else p for p in ps]
    return ps


def target(b: dict, ps: list[dict], question: str, rng: random.Random) -> list[dict]:
    a, acc, q, c = b["activity"], b["target_account"], question.lower(), []
    fast = 0 <= a["median_hold_s"] <= 3600
    c.append({"kind": "activity", "text": rng.choice([
        f"Account {acc} received {a['inbound_count']} inbound transfers totalling {usd(a['inbound_usd'])} from {a['unique_in']} unique accounts and sent {a['outbound_count']} outbound transfers totalling {usd(a['outbound_usd'])} to {a['unique_out']} unique accounts at the evaluation time.",
        f"At the evaluation time, {acc} had {a['inbound_count']} incoming transfers ({usd(a['inbound_usd'])}) from {a['unique_in']} distinct senders and {a['outbound_count']} outgoing transfers ({usd(a['outbound_usd'])}) to {a['unique_out']} distinct recipients.",
        f"{acc} took in {usd(a['inbound_usd'])} across {a['inbound_count']} transfers from {a['unique_in']} accounts and paid out {usd(a['outbound_usd'])} across {a['outbound_count']} transfers to {a['unique_out']} accounts."]),
        "numbers": [{"key": k, "value": a[k]} for k in ("inbound_count", "inbound_usd", "outbound_count", "outbound_usd", "unique_in", "unique_out")]})
    hold = dur(a["median_hold_s"])
    c.append({"kind": "timing", "text": rng.choice([
        f"For {acc}, the pass-through ratio is {a['pass_through_ratio']:.2f} and the median holding time is {hold}.",
        f"{acc} forwarded funds with a pass-through ratio of {a['pass_through_ratio']:.2f}; the median time between receiving and sending was {hold}.",
        f"The median holding time at {acc} is {hold}, with a pass-through ratio of {a['pass_through_ratio']:.2f}" + (", so received funds were sent on quickly." if fast and a["pass_through_ratio"] >= 0.8 else ".")]),
        "numbers": [{"key": "pass_through_ratio", "value": a["pass_through_ratio"]}, {"key": "median_hold_s", "value": a["median_hold_s"]}]})
    if b["paths"]:
        p = b["paths"][0]
        c.append({"kind": "path", "text": rng.choice([
            f"A chronologically valid path {' → '.join(p['accounts'])} ({', '.join(h['tx'] for h in p['hops'])}) moved funds within {dur(p['elapsedS'])} with a flow-conservation ratio of {p['flowConservation']:.2f}.",
            f"Funds followed the time-ordered path {' → '.join(p['accounts'])} via {', '.join(h['tx'] for h in p['hops'])} in {dur(p['elapsedS'])}, keeping a flow-conservation ratio of {p['flowConservation']:.2f}."]),
            "numbers": [{"key": "flow_conservation", "value": round(p["flowConservation"], 2)}]})
    if re.search(r"who|receiv|where|recipient|destination|beneficiar|go after", q) and b["counterparties_out"]:
        cps = b["counterparties_out"][:3]
        lst = ", ".join(f"{x['account']} ({usd(x['usd'])})" for x in cps)
        c.append({"kind": "recipients", "text": rng.choice([f"The largest outbound recipients of {acc} were {lst}.", f"Most of the money leaving {acc} went to {lst}."]),
                  "numbers": [{"key": f"out_usd_{i}", "value": x["usd"]} for i, x in enumerate(cps)]})
    ctx = [p for p in ps if p.get("role", "context") != "limits"]
    rng.shuffle(ctx)
    for p in ctx:                                          # typology: one sentence of a context passage, in its own words
        sents = [s.strip().rstrip(".") for s in SENT.split(p["chunk"]["text"]) if 8 <= len(s.split()) <= 32 and not re.search(r"\d{4}|http|\(|\)|;", s)]
        rng.shuffle(sents)
        done = False
        for s in sents[:6]:
            cand = {"kind": "typology", "text": f"Public guidance states that {s[0].lower() + s[1:]} [{p['chunk']['chunk_id']}].", "numbers": []}
            if verify([cand], b, ps, strict_text=True)["ok"]:
                c.append(cand); done = True; break
        if done:
            break
    c.append({"kind": "score", "text": rng.choice([
        f"The E1 rule score is {b['score']:.2f} ({band_of(b['score'])} band); it is an anomaly indicator, not a finding about the account holder.",
        f"The rule-based anomaly score is {b['score']:.2f}, in the {band_of(b['score'])} band; it ranks the pattern for review and is not a probability of wrongdoing."]),
        "numbers": [{"key": "score", "value": b["score"]}]})
    lim = next((p for p in ps if p.get("role") == "limits"), None)
    if lim:
        cid = lim["chunk"]["chunk_id"]
        c.append({"kind": "limits", "text": rng.choice([
            f"No single red flag is conclusive [{cid}]; business context and human analyst review are needed before any decision.",
            f"No single indicator is conclusive on its own [{cid}], so the business context of these transfers needs human analyst review."]), "numbers": []})
    ver = verify(c, b, ps, strict_text=True)
    return [x for x, k in zip(c, ver["checks"]) if k["ok"]]


def broken(claims: list[dict], b: dict, rng: random.Random) -> list[dict]:
    """A flawed first draft of the kinds the verifier catches: a wrong figure, an invented account, interpretive or trend wording."""
    d = json.loads(json.dumps(claims))
    a, acc = b["activity"], b["target_account"]
    pick = rng.choice(["number", "account", "wording", "trend"])
    if pick == "number":
        d[0]["text"] = d[0]["text"].replace(usd(a["inbound_usd"]), usd(a["inbound_usd"] * 1.37 + 11), 1)
        d[0]["numbers"] = [{**n, "value": round(n["value"] * 1.37 + 11, 2)} if n["key"] == "inbound_usd" else n for n in d[0]["numbers"]]
    elif pick == "account":
        d.insert(2, {"kind": "recipients", "text": f"{acc} also sent funds to ACC{rng.randint(90000, 99999)} in TX{rng.randint(9000000, 9999999)}.", "numbers": []})
    elif pick == "wording":
        d[1]["text"] = d[1]["text"].rstrip(".") + ", indicating deliberate layering."
    else:
        d[0]["text"] = d[0]["text"].rstrip(".") + " during a sudden recent burst."
    return d


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--n", type=int, default=900)
    ap.add_argument("--out", default=str(Path(__file__).parent / "data"))
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()
    rng, rows, seen = random.Random(args.seed), [], set()
    configs = [(s, acc, days, diff) for s in range(1, 400) for acc, days, diff in [(rng.choice([300, 500, 800, 1200]), rng.choice([7, 10, 14, 21]), rng.choice(["standard", "standard", "hard"]))]]
    for seed, accounts, days, diff in configs:
        if len(rows) >= args.n:
            break
        g = generate_dataset(seed * 101, accounts, days, difficulty=diff)
        clean, _, err = validate_csv(to_csv(g.rows))
        if err:
            continue
        ix = build_index(pd.DataFrame(clean))
        ft = compute_features(ix, ix.t1)
        sc = score_all(ft)
        flagged = [i for i, s in enumerate(sc) if s.score >= 0.6]
        rng.shuffle(flagged)
        for i in flagged[:6]:
            acc = ft.ids[i]
            b = build_evidence(ft, sc[i], f"synthetic-{seed}", find_paths(ix, acc, ix.t1), timeline_of(ix, acc, ix.t1), "E1")
            question = rng.choice(QUESTIONS)
            ps = passages_for(b, question)
            claims = target(b, ps, question, rng)
            if len(claims) < 4 or (b["target_account"], seed) in seen:
                continue
            seen.add((b["target_account"], seed))
            answer = json.dumps({"claims": claims}, ensure_ascii=False)
            parse(answer)                                                  # the backend parser must accept it
            prior: list[str] = []
            if rng.random() < 0.15:
                bad = broken(claims, b, rng)
                prior = verify(bad, b, ps, strict_text=True)["errors"]
                if not prior:
                    continue
            rows.append({"messages": [{"role": "system", "content": SYSTEM}, {"role": "user", "content": build_prompt(b, ps, question, prior)}, {"role": "assistant", "content": answer}],
                         "meta": {"seed": seed, "accounts": accounts, "days": days, "difficulty": diff, "account": acc, "repair": bool(prior), "question": question},
                         "check": {"bundle": b, "passages": ps}})                 # lets finetune/evaluate.py re-verify model output
        print(f"\r{len(rows)}/{args.n} examples (dataset seed {seed})", end="", flush=True)
    print()
    out = Path(args.out); out.mkdir(parents=True, exist_ok=True)
    rng.shuffle(rows)
    cut = max(30, len(rows) // 12)
    for name, part in (("eval.jsonl", rows[:cut]), ("train.jsonl", rows[cut:])):
        with open(out / name, "w") as f:
            for r in part:
                f.write(json.dumps(r, ensure_ascii=False) + "\n")
    kinds: dict[str, int] = {}
    for r in rows:
        for c in json.loads(r["messages"][2]["content"])["claims"]:
            kinds[c["kind"]] = kinds.get(c["kind"], 0) + 1
    print(f"wrote {len(rows) - cut} train + {cut} eval to {out} · repair examples {sum(r['meta']['repair'] for r in rows)} · claim kinds {kinds}")


if __name__ == "__main__":
    main()
