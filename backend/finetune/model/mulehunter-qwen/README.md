# mulehunter-qwen: LoRA adapter

QLoRA adapter for **[Qwen/Qwen3-4B-Instruct-2507](https://huggingface.co/Qwen/Qwen3-4B-Instruct-2507)** (Apache-2.0), trained for MULEHUNTER AI.
It drafts short analyst notes from an evidence JSON and returns them as structured claims, which the backend verifier then checks
against the evidence. The Shield app's "In simple words" uses the same model to reword an alert in plain language.

**Synthetic data only. The model never classifies accounts and is not a source of facts:** every claim is verified, retried or
removed by the backend before anyone sees it.

| | |
|---|---|
| Method | QLoRA, rank 16, alpha 32, all attention and MLP projections |
| Data | [`../../data/train.jsonl`](../../data/train.jsonl) (829) and [`eval.jsonl`](../../data/eval.jsonl) (75), built by `finetune/build_dataset.py` from the synthetic dataset; no cloud LLM output |
| Training | 2 epochs, 208 steps, 114 min on an RTX 4070 Laptop GPU; held-out loss 0.021, token accuracy 99.1% ([`run.json`](run.json), [`train_log.jsonl`](train_log.jsonl)) |
| Held-out check (40 alerts via Ollama) | valid JSON 100%, every claim verified first try 92.5%, claims supported 98.7%, 13.9 s per draft ([`eval.json`](eval.json)) |

## Files
- `adapter/adapter_model.safetensors`: the LoRA weights (127 MB, stored with **Git LFS**; run `git lfs pull` if it's a small pointer file).
- `adapter/adapter_config.json`, tokenizer and chat template: as saved by PEFT/TRL.

The ready-to-run GGUF (4 GB) and merged weights (7.5 GB) are not in git: GitHub LFS refuses files over 2 GB, and both can be rebuilt.

## Rebuild the Ollama model
Needs the training environment (`backend/.venv-train`, see [docs/FINETUNE.md](../../../../docs/FINETUNE.md)), Ollama, and about 12 GB free disk.
The base model is downloaded from Hugging Face and Ollama's `qwen3:4b-instruct` is pulled for its GGUF layout.
```bash
cd backend && . .venv-train/bin/activate
git lfs pull --include "backend/finetune/model/**"
python -m finetune.export_ollama finetune/model/mulehunter-qwen      # → ollama model "mulehunter-qwen" (Q8_0, ~4.3 GB)
echo "MULEHUNTER_OLLAMA_MODEL=mulehunter-qwen" >> .env
```
