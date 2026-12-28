"""Fine-tune Qwen for the Copilot drafter with QLoRA (4-bit NF4 base + LoRA adapters) or plain LoRA (bf16 base).

Needs an NVIDIA GPU (CUDA) for QLoRA: bitsandbytes 4-bit runs on CUDA only. Loss is computed on the assistant answer only
(prompt-completion format). Synthetic data only (finetune/build_dataset.py). Run from backend/ with the training venv:
  . .venv-train/bin/activate
  python -m finetune.train                                   # QLoRA, Qwen/Qwen3-4B-Instruct-2507 (fits an 8 GB laptop RTX 4070)
  python -m finetune.train --method lora --model Qwen/Qwen2.5-1.5B-Instruct
  python -m finetune.train --batch 2 --accum 4 --out finetune/out/<run> --resume   # continue after an interruption (checkpoint every 20 steps)
Output: finetune/out/<run>/adapter (LoRA weights + tokenizer) and train_log.jsonl.
"""
from __future__ import annotations

import argparse
import json
import time
from pathlib import Path

HERE = Path(__file__).parent


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", default="Qwen/Qwen3-4B-Instruct-2507")
    ap.add_argument("--method", choices=["qlora", "lora"], default="qlora")
    ap.add_argument("--data", default=str(HERE / "data"))
    ap.add_argument("--out", default=None)
    ap.add_argument("--epochs", type=float, default=2.0)
    ap.add_argument("--lr", type=float, default=2e-4)
    ap.add_argument("--rank", type=int, default=16)
    ap.add_argument("--max-len", type=int, default=3072)
    ap.add_argument("--accum", type=int, default=8)
    ap.add_argument("--batch", type=int, default=1)
    ap.add_argument("--resume", action="store_true", help="continue from the newest checkpoint-* in --out (same settings)")
    ap.add_argument("--limit", type=int, default=0, help="use only the first N training rows (smoke test)")
    args = ap.parse_args()

    import torch
    from datasets import load_dataset
    from peft import LoraConfig
    from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig, TrainerCallback
    from trl import SFTConfig, SFTTrainer

    if not torch.cuda.is_available():
        raise SystemExit("No CUDA GPU visible. On an ASUS laptop set GPU mode to Standard/Ultimate (Armoury Crate or G-Helper), run `wsl --shutdown` from Windows, reopen WSL and check `nvidia-smi`.")
    gpu = torch.cuda.get_device_properties(0)
    print(f"GPU {gpu.name} · {gpu.total_memory / 2**30:.1f} GB · torch {torch.__version__} · {args.method} on {args.model}")

    run = args.out or str(HERE / "out" / f"{args.model.split('/')[-1]}-{args.method}-{time.strftime('%Y%m%d-%H%M')}")
    Path(run).mkdir(parents=True, exist_ok=True)

    def to_pc(r):   # conversational prompt-completion: loss only on the assistant turn
        return {"prompt": r["messages"][:2], "completion": r["messages"][2:]}
    ds = load_dataset("json", data_files={"train": f"{args.data}/train.jsonl", "eval": f"{args.data}/eval.jsonl"})
    ds = ds.map(to_pc, remove_columns=ds["train"].column_names)
    if args.limit:
        ds["train"] = ds["train"].select(range(min(args.limit, len(ds["train"]))))
    ds["eval"] = ds["eval"].select(range(min(40, len(ds["eval"]))))

    tok = AutoTokenizer.from_pretrained(args.model)
    quant = BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4", bnb_4bit_use_double_quant=True, bnb_4bit_compute_dtype=torch.bfloat16) if args.method == "qlora" else None
    model = AutoModelForCausalLM.from_pretrained(args.model, dtype=torch.bfloat16, quantization_config=quant, device_map={"": 0}, attn_implementation="sdpa")
    lora = LoraConfig(r=args.rank, lora_alpha=args.rank * 2, lora_dropout=0.05, bias="none", task_type="CAUSAL_LM",
                      target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"])

    log_f = open(Path(run) / "train_log.jsonl", "a")

    class Log(TrainerCallback):
        def on_log(self, a, state, control, logs=None, **kw):
            if logs:
                log_f.write(json.dumps({"step": state.global_step, **logs}) + "\n"); log_f.flush()
                mem = torch.cuda.max_memory_allocated() / 2**30
                print(f"step {state.global_step}/{state.max_steps} · " + " · ".join(f"{k} {v:.4g}" if isinstance(v, float) else f"{k} {v}" for k, v in logs.items()) + f" · peak VRAM {mem:.1f} GB", flush=True)

    cfg = SFTConfig(output_dir=run, num_train_epochs=args.epochs, learning_rate=args.lr, per_device_train_batch_size=args.batch, per_device_eval_batch_size=1,
                    gradient_accumulation_steps=args.accum, gradient_checkpointing=True, bf16=True, lr_scheduler_type="cosine", warmup_steps=max(1, round(0.05 * len(ds["train"]) * args.epochs / (args.accum * args.batch))),
                    logging_steps=5, eval_strategy="steps", eval_steps=40, save_strategy="steps", save_steps=20, save_total_limit=2,
                    max_length=args.max_len, optim="paged_adamw_8bit" if args.method == "qlora" else "adamw_torch", report_to="none", seed=7)
    tr = SFTTrainer(model=model, args=cfg, train_dataset=ds["train"], eval_dataset=ds["eval"], processing_class=tok, peft_config=lora, callbacks=[Log()])
    tr.model.print_trainable_parameters()
    t0 = time.time()
    ckpt = None
    if args.resume:
        from transformers.trainer_utils import get_last_checkpoint
        ckpt = get_last_checkpoint(run)
        print(f"resuming from {ckpt}" if ckpt else "no checkpoint found: starting from step 0", flush=True)
    tr.train(resume_from_checkpoint=ckpt)
    tr.save_model(str(Path(run) / "adapter")); tok.save_pretrained(str(Path(run) / "adapter"))
    json.dump({"base_model": args.model, "method": args.method, "rank": args.rank, "epochs": args.epochs, "train_rows": len(ds["train"]),
               "minutes": round((time.time() - t0) / 60, 1), "final_eval": tr.evaluate()}, open(Path(run) / "run.json", "w"), indent=1)
    print(f"done in {(time.time() - t0) / 60:.1f} min → {run}/adapter")


if __name__ == "__main__":
    main()
