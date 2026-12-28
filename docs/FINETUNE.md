# Fine-tuned Qwen for the Copilot (QLoRA → Ollama)

The Copilot's LLM drafter can use a local Qwen model fine-tuned for this project. It runs in Ollama on the laptop, is tried before the cloud providers, and is still checked by the same verifier: every account, transaction, number and citation in its draft must match the evidence, or the claim is retried and then removed. The model never classifies anything and is not a source of facts. Synthetic data only.

```
browser → Worker → Cloudflare Tunnel → FastAPI (laptop) → Ollama :11434 (laptop, RTX 4070) → mulehunter-qwen
                                                    ↘ cloud fallbacks (Groq / Workers AI / Gemini), only for generated datasets
```
Because Ollama runs on the laptop, Copilot requests reach it through the existing tunnel. Nothing else needs to be exposed. Uploaded CSVs may be drafted by the local model (the data stays on the machine), but they still never go to the cloud providers unless `MULEHUNTER_LLM_ALLOW_UPLOADS=true`.

## 0. One-time setup (you)
1. **Turn the RTX 4070 on.** On this ASUS laptop the GPU shows as "not present" when GPU mode is *Eco* / *iGPU only*. In Armoury Crate (or G-Helper) set GPU mode to **Standard** (or **Ultimate**), then in Windows PowerShell run `wsl --shutdown` and reopen WSL. Check:
   ```bash
   nvidia-smi        # should list "NVIDIA GeForce RTX 4070 Laptop GPU"
   ```
2. **Install Ollama in WSL** (needs sudo):
   ```bash
   curl -fsSL https://ollama.com/install.sh | sh
   ollama --version && curl -s localhost:11434/api/version
   ```
   The installer sets up a systemd service, so Ollama starts with WSL and uses the GPU automatically.

The training environment is separate from the backend's: `backend/.venv-train` (PyTorch CUDA 12.8, transformers, PEFT, TRL, bitsandbytes). Re-create it with:
```bash
cd /home/aero/mulegraph/backend && python3 -m venv .venv-train && . .venv-train/bin/activate && pip install torch --index-url https://download.pytorch.org/whl/cu128 && pip install transformers peft trl datasets accelerate bitsandbytes sentencepiece safetensors
```

## 1. Training data (already built)
```bash
cd /home/aero/mulegraph/backend && . .venv/bin/activate
MULEHUNTER_DENSE=0 python -m finetune.build_dataset --n 900          # → finetune/data/train.jsonl (829) + eval.jsonl (75)
```
- **Prompts:** each example uses the backend's exact prompt (`llm/drafter.py`) for an alert from a synthetic dataset. The datasets come from the project generator: 160 datasets, a quarter of them in hard mode, with 300–1,200 accounts over 7–21 days. Passages come from the real retriever, and there are 12 question styles.
- **Answers:** they are written from the evidence bundle with varied wording. **Every target claim must pass the strict verifier** that checks live LLM drafts; a claim that fails is dropped, never patched by hand.
- **Repair examples (~15%):** the prompt includes verifier errors from a deliberately broken draft (wrong figure, invented account, interpretive or trend wording), and the answer is the corrected draft. This teaches the retry step.
- **No LLM was used to make the data.**

## 2. Fine-tune (QLoRA on the RTX 4070)
```bash
cd /home/aero/mulegraph/backend && . .venv-train/bin/activate
python -m finetune.train --limit 16 --epochs 1      # 2-minute smoke test: checks the GPU, memory and data
python -m finetune.train                            # full run
```
| Setting | Value |
|---|---|
| Base model | `Qwen/Qwen3-4B-Instruct-2507` (about 8 GB download, once) |
| Method | QLoRA: base loaded in 4-bit NF4 with double quantization, bf16 compute, LoRA r=16, α=32, dropout 0.05 on all attention and MLP projections |
| Training | 2 epochs, learning rate 2e-4 cosine, batch 1 × gradient accumulation 8, gradient checkpointing, max length 3,072 tokens, paged 8-bit AdamW |
| Loss | on the assistant answer only (prompt–completion format) |
| Fits | an 8 GB laptop RTX 4070 (the terminal prints peak VRAM at each log step) |

Progress (loss, eval loss, learning rate, peak VRAM) prints every 5 steps and is saved to `finetune/out/<run>/train_log.jsonl`. The adapter goes to `finetune/out/<run>/adapter`.

Plain LoRA, without 4-bit, also works for a smaller model: `python -m finetune.train --method lora --model Qwen/Qwen2.5-1.5B-Instruct`.

## 3. Put it in Ollama
```bash
python -m finetune.export_ollama finetune/out/<run>
```

**Using the committed adapter instead of training:** the adapter from the 2026-12-11 run is in the repo at `backend/finetune/model/mulehunter-qwen/` (weights via Git LFS; run `git lfs pull`). Build the model from it with `python -m finetune.export_ollama finetune/model/mulehunter-qwen`. The training data (`backend/finetune/data/`) is committed too. The 4 GB GGUF is not: GitHub LFS refuses files over 2 GB, and it is rebuilt by this step.
This does three things:
1. Merges the adapter into the base model on the CPU.
2. Writes the merged weights as a GGUF file (`finetune/to_gguf.py`): it copies the layout, tokenizer and metadata from Ollama's own `qwen3:4b-instruct` file, stores the weights as Q8_0 and checks each tensor's shape against the base. The base tag is pulled for this and removed afterwards.
3. Runs `ollama create mulehunter-qwen`. Result: 4.3 GB, runs 100% on the RTX 4070 at about 40 tokens/s.

Why not the usual routes: this Ollama version (0.40) can only import safetensors through its MLX runtime, which the Linux build lacks, and it no longer accepts LoRA adapters. Running llama.cpp's converter from a fresh GitHub clone was not used either; the built-in writer needs only the `gguf` package from PyPI.

Then add the model to `backend/.env` and restart the backend:
```bash
echo "MULEHUNTER_OLLAMA_MODEL=mulehunter-qwen" >> /home/aero/mulegraph/backend/.env
cd /home/aero/mulegraph/backend && ./run-local.sh
```

## Results (run of 2026-12-11)
| | |
|---|---|
| Training | 208 steps, 2 epochs, 115 min on the RTX 4070 (resumed once from checkpoint-40), peak VRAM 4.7 GB |
| Held-out loss | 0.064 at step 40 → 0.021 at the end; answer-token accuracy 98–99% |
| 40 held-out alerts through Ollama | valid JSON 100% · every claim verified on the first try 92.5% · claims supported 98.7% · all 7 claim types · 13.9 s per draft |
| Live Copilot run through the tunnel | 5 claims, all verified, 0 retries, 11.7 s at 38.6 tok/s |

The verifier still removes or retries the remaining unsupported claims; these numbers are on synthetic data.

## 4. Check the model
```bash
cd /home/aero/mulegraph/backend && . .venv/bin/activate
python -m finetune.evaluate mulehunter-qwen
```
(To compare with the untuned base, `ollama pull qwen3:4b-instruct` and add it as a second name.) The script runs the 40 held-out alerts through each model with the real prompt, then applies the real parser and strict verifier. It reports:
- the share of drafts that are valid JSON in the required shape;
- the share of drafts where every claim passes the verifier on the first try;
- the share of all claims that pass;
- the claim types covered;
- speed (seconds per draft, tokens per second).

Results are saved to `finetune/out/eval-*.json`.

## Choosing the model in the Copilot
With the backend up, the Copilot screen has a model picker next to the drafter modes:
- **Auto:** the local model first, then the cloud LLMs.
- **Local mulehunter-qwen:** only the fine-tuned model on the laptop GPU. Disabled if Ollama has no such model.
- **Cloud LLM:** Groq → Workers AI → Gemini. Disabled for uploaded CSVs, which never go to cloud LLMs.
- **Template:** fixed sentences, no LLM.

The two error-injection modes always use the template drafter. The line under the report names the model that drafted. API: `POST /api/v1/investigate/{alert_id}` with `"drafter": "auto" | "local" | "cloud" | "template"`.

## What the backend terminal shows
`./run-local.sh` prints the LLM lines below. It never prints prompts or evidence.
```
16:20:01 [llm] local mulehunter-qwen:latest ready (tried first) · cloud fallbacks: google, groq, workers_ai
16:21:10 [copilot] ALT-3F2A1C-00061 · “Summarize why this account was flagged.” · mode clean · drafter LLM
16:21:10 [llm] ▶ ollama/mulehunter-qwen:latest
16:21:10 ⠋ ollama/mulehunter-qwen:latest reading prompt (~1,783 tokens) · 0.3 s           ← ticks while waiting (or "loading model into GPU memory")
16:21:13 ollama/mulehunter-qwen:latest generating [████████░░░░] 216 tokens (typical draft ≈450, max 3500) · 40 tok/s · 3.9 s   ← updates live
16:21:16 [llm] ✓ ollama/mulehunter-qwen:latest · 6 claims · 402 tokens · 6.8 s · 63.1 tok/s
16:21:16 [copilot] verifier · draft v1 (llm): all claims supported
16:21:16 [copilot] done · 6 claims kept, 0 removed · drafter ollama/mulehunter-qwen:latest
```
If the local model fails or is too slow (90-second limit, including loading it into GPU memory the first time), the line says why and the next provider is tried. Set `MULEHUNTER_LLM_CONSOLE=false` to turn these lines off.

## Limits
- **What the model learned:** the format, the rules and the cautious wording, all from programmatically written, verifier-checked answers. It learned no new facts. It can still make mistakes, which is why the verifier stays in place.
- **Training data:** the fine-tune data is synthetic (this project's generator). Results on real bank data are unknown.
- **Speed:** a 4B model on a laptop GPU is slower than the cloud models (several seconds per draft). The Copilot screen waits for it.
