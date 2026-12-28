"""Write a merged Qwen3 model (safetensors) as a GGUF file that Ollama can load, without llama.cpp.

The base Qwen3 GGUF that Ollama already has supplies the layout: every metadata key (architecture, tokenizer, chat template)
and the list of tensor names and shapes. Only the weights are replaced with the fine-tuned ones: 2-D weights as Q8_0,
norms as F32. Each tensor's shape is checked against the base, so a mismatch stops the export instead of producing a bad model.

  python -m finetune.to_gguf <merged dir> <base .gguf> <out .gguf>
"""
from __future__ import annotations

import re
import sys

import gguf
import numpy as np
from safetensors import safe_open

LAYER = {"attn_q": "self_attn.q_proj", "attn_k": "self_attn.k_proj", "attn_v": "self_attn.v_proj", "attn_output": "self_attn.o_proj",
         "attn_q_norm": "self_attn.q_norm", "attn_k_norm": "self_attn.k_norm", "attn_norm": "input_layernorm",
         "ffn_norm": "post_attention_layernorm", "ffn_gate": "mlp.gate_proj", "ffn_up": "mlp.up_proj", "ffn_down": "mlp.down_proj"}
TOP = {"token_embd.weight": "model.embed_tokens.weight", "output_norm.weight": "model.norm.weight", "output.weight": "lm_head.weight"}


def hf_name(name: str) -> str:
    if name in TOP:
        return TOP[name]
    m = re.fullmatch(r"blk\.(\d+)\.(\w+)\.weight", name)
    if not m or m.group(2) not in LAYER:
        raise SystemExit(f"no mapping for base tensor {name}")
    return f"model.layers.{m.group(1)}.{LAYER[m.group(2)]}.weight"


def convert(merged: str, base: str, out: str) -> None:
    r = gguf.GGUFReader(base)
    w = gguf.GGUFWriter(out, arch=r.fields["general.architecture"].contents())
    for key, f in r.fields.items():
        if key.startswith("GGUF.") or key == "general.architecture":
            continue
        val = f.contents()
        if key == "general.file_type":
            val = int(gguf.LlamaFileType.MOSTLY_Q8_0)
        elif key == "general.name":
            val = "mulehunter-qwen"
        vtype = f.types[0]
        w.add_key_value(key, val, vtype, sub_type=f.types[-1] if vtype == gguf.GGUFValueType.ARRAY else None)
    st = safe_open(f"{merged}/model.safetensors", framework="pt")
    have = set(st.keys())
    for i, t in enumerate(r.tensors):
        src = hf_name(t.name)
        if src not in have:
            raise SystemExit(f"merged model has no {src} (for {t.name})")
        arr = st.get_tensor(src).float().numpy()
        want = tuple(int(x) for x in reversed(list(t.shape)))
        if arr.shape != want:
            raise SystemExit(f"shape mismatch {t.name}: base {want} vs merged {arr.shape}")
        if arr.ndim == 2:
            w.add_tensor(t.name, gguf.quants.quantize(arr, gguf.GGMLQuantizationType.Q8_0), raw_dtype=gguf.GGMLQuantizationType.Q8_0)
        else:
            w.add_tensor(t.name, arr.astype(np.float32))
        print(f"\r  tensors {i + 1}/{len(r.tensors)}", end="", flush=True)
    print("\n  writing…", flush=True)
    w.write_header_to_file(); w.write_kv_data_to_file(); w.write_tensors_to_file(); w.close()


if __name__ == "__main__":
    convert(*sys.argv[1:4])
