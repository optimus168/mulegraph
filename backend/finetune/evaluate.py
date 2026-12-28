"""Score Ollama models on the held-out examples with the backend's own parser and strict verifier.

  . .venv/bin/activate
  python -m finetune.evaluate mulehunter-qwen qwen3:4b-instruct      # fine-tuned vs base (pull the base first: ollama pull qwen3:4b-instruct)
For each held-out alert the model gets the exact Copilot prompt; we report: valid JSON in the required shape, drafts where every claim
passes the verifier on the first try, share of claims supported, claim types covered, and speed. Results → finetune/out/eval-<time>.json.
"""
from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
from mulehunter.agents.investigate import verify  # noqa: E402
from mulehunter.llm.drafter import parse  # noqa: E402

HERE = Path(__file__).parent


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("models", nargs="+")
    ap.add_argument("--n", type=int, default=40)
    ap.add_argument("--url", default="http://127.0.0.1:11434")
    args = ap.parse_args()
    rows = [json.loads(line) for line in open(HERE / "data" / "eval.jsonl")][: args.n]
    results = {}
    for model in args.models:
        ok_json = all_ok = claims = supported = toks = 0
        secs, kinds = 0.0, set()
        for i, r in enumerate(rows):
            sysm, user = r["messages"][0]["content"], r["messages"][1]["content"]
            t0 = time.time()
            try:
                j = httpx.post(args.url + "/api/chat", timeout=180, json={"model": model, "stream": False, "format": "json", "keep_alive": "30m",
                               "messages": [{"role": "system", "content": sysm}, {"role": "user", "content": user}], "options": {"temperature": 0.2, "num_ctx": 8192}}).json()
                text = j["message"]["content"]; toks += j.get("eval_count") or 0
            except Exception as e:  # noqa: BLE001
                print(f"  {model}: request failed: {e}"); text = ""
            secs += time.time() - t0
            try:
                draft = parse(text)
            except Exception:  # noqa: BLE001
                print(f"\r{model}: {i + 1}/{len(rows)}", end="", flush=True); continue
            ok_json += 1
            v = verify(draft, r["check"]["bundle"], r["check"]["passages"], strict_text=True)
            claims += len(draft); supported += sum(c["ok"] for c in v["checks"]); all_ok += v["ok"]
            kinds |= {c["kind"] for c, k in zip(draft, v["checks"]) if k["ok"]}
            print(f"\r{model}: {i + 1}/{len(rows)} · valid {ok_json} · fully verified {all_ok}", end="", flush=True)
        print()
        results[model] = {"examples": len(rows), "valid_json": ok_json / len(rows), "fully_verified_first_try": all_ok / len(rows),
                          "claims_supported": supported / claims if claims else 0, "claim_kinds": sorted(kinds), "avg_seconds": secs / len(rows), "tokens_per_s": toks / secs if secs else 0}
    print(json.dumps(results, indent=1))
    out = HERE / "out"; out.mkdir(exist_ok=True)
    (out / f"eval-{time.strftime('%Y%m%d-%H%M')}.json").write_text(json.dumps(results, indent=1))


if __name__ == "__main__":
    main()
