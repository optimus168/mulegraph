"""Merge a trained LoRA adapter into its base model and register it with Ollama as a Q8_0 GGUF (~4.3 GB, runs fully on an 8 GB GPU).

  . .venv-train/bin/activate
  python -m finetune.export_ollama finetune/out/<run>            # → ollama model "mulehunter-qwen"
Steps: merge (CPU, bf16) → finetune/to_gguf.py writes the weights into the layout of Ollama's own base Qwen3 GGUF (tokenizer and
metadata copied from it) → `ollama create`. On Linux this Ollama version cannot import safetensors (that needs its MLX runtime) and no
longer accepts LoRA adapters, so the GGUF is written here; no third-party converter is downloaded or run. The base Qwen tag is pulled for
its layout and removed afterwards (--keep-base keeps it). Synthetic-data model; research prototype.
"""
from __future__ import annotations

import argparse
import json
import shutil
import subprocess
from pathlib import Path

HERE = Path(__file__).parent
TEMPLATE = """{{- if .System }}<|im_start|>system
{{ .System }}<|im_end|>
{{ end }}{{- range .Messages }}<|im_start|>{{ .Role }}
{{ .Content }}<|im_end|>
{{ end }}<|im_start|>assistant
"""


def sh(cmd: list[str], **kw) -> None:
    print("$ " + " ".join(cmd), flush=True)
    subprocess.run(cmd, check=True, **kw)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("run", help="finetune/out/<run> directory containing adapter/ and run.json")
    ap.add_argument("--name", default="mulehunter-qwen")
    ap.add_argument("--base-tag", default="qwen3:4b-instruct", help="Ollama tag of the same base model (layout and tokenizer source)")
    ap.add_argument("--keep-base", action="store_true")
    args = ap.parse_args()
    run = Path(args.run).resolve()
    meta = json.loads((run / "run.json").read_text())
    merged = run / "merged"

    if not (merged / "config.json").exists():
        import torch
        from peft import PeftModel
        from transformers import AutoModelForCausalLM, AutoTokenizer
        print(f"[1/3] merging adapter into {meta['base_model']} (CPU, bf16)…", flush=True)
        base = AutoModelForCausalLM.from_pretrained(meta["base_model"], dtype=torch.bfloat16, device_map={"": "cpu"})
        model = PeftModel.from_pretrained(base, str(run / "adapter")).merge_and_unload()
        model.save_pretrained(str(merged), safe_serialization=True)
        AutoTokenizer.from_pretrained(str(run / "adapter")).save_pretrained(str(merged))
    else:
        print("[1/3] merged model already present", flush=True)

    if not shutil.which("ollama"):
        raise SystemExit("ollama is not installed in WSL. Install it (curl -fsSL https://ollama.com/install.sh | sh), then re-run this command.")
    mf = run / "Modelfile"
    gguf_path = run / "model-q8_0.gguf"
    if not gguf_path.exists():
        had = subprocess.run(["ollama", "show", args.base_tag], capture_output=True).returncode == 0
        if not had:
            sh(["ollama", "pull", args.base_tag])
        base = next(line[5:] for line in subprocess.run(["ollama", "show", args.base_tag, "--modelfile"], capture_output=True, text=True, check=True).stdout.splitlines() if line.startswith("FROM "))
        print(f"[2/3] writing GGUF (Q8_0) using the layout of {args.base_tag}…", flush=True)
        from .to_gguf import convert
        convert(str(merged), base, str(gguf_path))
        if not had and not args.keep_base:
            sh(["ollama", "rm", args.base_tag])
    mf.write_text(f'FROM {gguf_path}\nTEMPLATE """{TEMPLATE}"""\nPARAMETER stop "<|im_end|>"\nPARAMETER stop "<|im_start|>"\nPARAMETER temperature 0.2\nPARAMETER num_ctx 8192\n')
    print(f"[3/3] ollama create {args.name}…", flush=True)
    sh(["ollama", "create", args.name, "-f", str(mf)])
    print(f"\nReady: ollama run {args.name}\nBackend: set MULEHUNTER_OLLAMA_MODEL={args.name} in backend/.env (default) and restart ./run-local.sh")


if __name__ == "__main__":
    main()
