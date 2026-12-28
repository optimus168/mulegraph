#!/usr/bin/env bash
# Run the backend on this laptop. Token lives in backend/.env (MULEHUNTER_BACKEND_TOKEN), never in git.
# The terminal shows LLM status: GPU and Ollama check below, then [llm] / [copilot] lines and a live progress line per draft.
set -e
cd "$(dirname "$0")"
[ -f .env ] || { echo "MULEHUNTER_BACKEND_TOKEN=$(openssl rand -hex 32)" > .env; echo "created .env with a new token"; }
. .venv/bin/activate

model=$(grep -m1 '^MULEHUNTER_OLLAMA_MODEL=' .env 2>/dev/null | cut -d= -f2- || true)
url=$(grep -m1 '^MULEHUNTER_OLLAMA_URL=' .env 2>/dev/null | cut -d= -f2- || true); url=${url:-http://127.0.0.1:11434}
if command -v nvidia-smi >/dev/null && gpu=$(nvidia-smi --query-gpu=name,memory.used,memory.total --format=csv,noheader 2>/dev/null); then
  echo "[gpu] $gpu"
else
  echo "[gpu] no NVIDIA GPU visible (ASUS: set GPU mode to Standard, then wsl --shutdown)"
fi
if [ -n "$model" ]; then
  if v=$(curl -s -m 2 "$url/api/version"); then echo "[ollama] up $v · local model: $model"; else echo "[ollama] NOT reachable at $url · Copilot will use the cloud LLMs or the template (start it: sudo systemctl start ollama)"; fi
fi

exec uvicorn mulehunter.api.app:app --host 127.0.0.1 --port 8080
