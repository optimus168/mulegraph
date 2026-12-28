# MULEHUNTER AI · Real-Time Money-Mule Network Detection & Investigation Platform

[![Backend Tests](https://img.shields.io/badge/Backend%20Tests-61%20Passing-brightgreen.svg?style=flat-square)]()
[![Android Tests](https://img.shields.io/badge/Android%20Tests-25%20Passing-brightgreen.svg?style=flat-square)]()
[![Frontend](https://img.shields.io/badge/Frontend-React%2019%20%7C%20Vite%208%20%7C%20TypeScript-blue.svg?style=flat-square)]()
[![Graph ML](https://img.shields.io/badge/Models-GraphSAGE%20%7C%20GATv2%20%7C%20Temporal%20GNN%20%7C%20XGBoost-purple.svg?style=flat-square)]()
[![Fine-Tuned LLM](https://img.shields.io/badge/Local%20LLM-Qwen3--4B%20%7C%20QLoRA-orange.svg?style=flat-square)]()
[![Android](https://img.shields.io/badge/Android-Kotlin%20%7C%20Jetpack%20Compose-green.svg?style=flat-square)]()
[![Data](https://img.shields.io/badge/Data-Synthetic%20Only-lightgrey.svg?style=flat-square)]()
[![License](https://img.shields.io/badge/License-MIT-lightgrey.svg?style=flat-square)](LICENSE)

> **Mission:** Catch money-mule networks in instant payments (UPI, IMPS) minutes after they form, investigate every alert with evidence an analyst can check, and warn ordinary customers before their own account becomes a link in a scam chain.
> **Key Capabilities:** Streaming mule-pattern detection · AI case agent with competing hypotheses · Graph neural networks on a leakage-free temporal graph · Claim-by-claim verified LLM reports · Locally fine-tuned Qwen3-4B · Private cross-bank matching (DH-OPRF / PSI) · Signed hash-linked audit ledgers · MuleHunter Shield Android app for customers.

---

## 📑 Table of Contents
1. [The Problem](#-the-problem)
2. [System Highlights](#-system-highlights)
3. [Results](#-results)
4. [Technology Stack](#-technology-stack)
5. [Architecture & Information Flow](#️-architecture--information-flow)
6. [Responsible-AI Design](#️-responsible-ai-design)
7. [How to Run the Project](#-how-to-run-the-project)
8. [Testing & Verification](#-testing--verification)
9. [Repository Structure](#-repository-structure)
10. [Documentation Index](#-documentation-index)
11. [License & Disclaimer](#-license--disclaimer)

---

## 🎯 The Problem

Mule accounts are the cash-out layer of UPI and instant-payment scams. A victim pays, the money hops through several accounts within minutes, then leaves as cash or crypto. Each bank sees only its own slice of the chain, so by the time anyone connects the dots, the money is gone. Many mules are victims too: people tricked by a "wrong transfer" refund request or a job that pays them to forward money.

---

## 🌟 System Highlights

### 1. LIVE Streaming Detection
An incremental detector (pure TypeScript, ~0.05 ms per transfer) watches a live stream of transactions and raises an alert minutes after a pattern forms:
- **Fan-in / fan-out funnel:** many senders → one account → quickly paid out to several accounts.
- **Layering chain:** A → B → C → D with similar amounts and short holding times.
- **Smurf split & reconverge:** one payer splits money across accounts that reconverge on a collector.
- **Cycle:** money returns to its origin within hours.

Each pattern is checked at three time scales, so slowed-down variants are still caught. Accounts glow amber, orange or red on a live graph, and every alert lists its evidence in plain words.

### 2. AI Case Agent That Argues With Itself
One agent investigates each alert. It tracks three hypotheses (**shared control**, **victim-funded**, **legitimate explanation**) and repeatedly picks the tool most likely to settle the least-certain one:
- **Follow the money:** origins → network → end points, including "ghost" accounts that were never flagged.
- **Match scam complaints**, **check shared identity signals** (devices, phones, IPs), **compare with own history**.
- **Cash-out & recovery:** ATM, cash-agent and crypto exits, impossible travel, how much may still be held.
- **Simulate disruption** and **red-team the detection** with slower, noisier and split variants.

Every fact comes from deterministic code. An LLM planner may choose the next tool, but it never sees account IDs or amounts.

### 3. Graph Machine Learning on a Leakage-Free Temporal Graph
30 features per account computed **only from transactions before the evaluation time**, and five model families:

| ID | Model | Notes |
|---|---|---|
| E1 | Rule engine | Transparent weighted rules; the explainable baseline |
| E2 | XGBoost + isotonic calibration | Class-weighted; a logistic-regression variant also runs in the browser |
| E3 | GraphSAGE & GATv2 | Plain PyTorch, edges visible at time *t* only |
| E4 | Temporal GNN | GraphSAGE encoder over daily snapshots read by a GRU |
| E5 | Ablations | Shows which signals matter |

### 4. Verified Investigation Reports (Copilot)
A 7-step workflow: evidence bundle → retrieval (BM25 + MiniLM over FinCEN, FCA and FATF guidance) → LLM draft → **programmatic verifier** → revise → final report. Every account, transaction, number and citation must match the evidence, or the claim is retried and then removed. Reports export as sealed PDFs.

### 5. Fine-Tuned Local Qwen3-4B (QLoRA)
`Qwen/Qwen3-4B-Instruct-2507` fine-tuned with QLoRA (rank 16, alpha 32) on 829 synthetic investigation notes, served locally by Ollama so case data never leaves the machine.
- **100%** valid JSON and **98.7%** of claims supported by evidence on 40 held-out alerts.
- The LoRA adapter (Git LFS) and the training data are in this repo; the model rebuilds with one command.

### 6. Cross-Bank Intelligence Without Sharing Raw Data
Three simulated banks find a shared customer through **private set intersection** (blinded DH-OPRF over a 2048-bit group), so no raw card numbers change hands.
- Links **UPI → ATM → cash deposit → IMPS → wallet** activity across banks.
- Joint, explainable risk scoring with per-bank contributions.
- Inter-bank information requests and approvals are recorded on a **SHA-256 hash-linked, Ed25519-signed ledger**.
- A privacy consortium (pseudonymous tokens, Bloom-filter screening, signed attestations) and a regulatory audit ledger (Merkle tree + anchoring).

### 7. MuleHunter Shield: Protection for the Customer (Android)
A Kotlin / Jetpack Compose app that reads bank SMS **on the phone** and warns the owner when their account is being pulled into a mule chain:
- **Detects:** "sent to you by mistake, please return it" refund traps, jobs that pay you to forward money, fake credit SMS, account takeover.
- **Escape simulator:** compares today with scenarios (stop flagged contacts, secure access, dispute, bank review, combined) without changing history.
- **Recovery checklist**, **review tracker** and a **case-file PDF** for the bank; stop-list monitoring after a plan.
- **"In simple words":** optional plain-language explanations from the local fine-tuned Qwen, anonymised before they leave the phone.
- Data stays encrypted on the device; optional verified email alerts via a Cloudflare Worker.

---

## 📊 Results

| Setting | Best model | Result | What it means |
|---|---|---|---|
| Own generator, hard mode, 5 seeds | GATv2 | PR-AUC **0.58 ± 0.13** (rules: 0.02) | Graph models clearly beat rules on overlapping, slower rings |
| IBM AMLworld (public, independent) | XGBoost | PR-AUC **0.29**, 48× the base rate; rules at chance | Hand-written rules don't transfer; model ranking depends on the data |
| LIVE detector on 300k IBM transactions | Streaming rules | 69 alerts, precision **0.23** vs 0.005 base rate | Real signal on outside data |
| LIVE red-team (9 variants × 4 patterns) | — | **35 / 36** detected, 0 false alerts | Robust to slowing, splitting and noise |
| Fine-tuned Qwen, 40 held-out alerts | mulehunter-qwen | **100%** valid JSON, **98.7%** claims supported | The verifier still checks every claim |

---

## 💻 Technology Stack

| Layer | Technologies | Use in the Platform |
|---|---|---|
| **Frontend** | **React 19**, **TypeScript**, **Vite 8**, Motion, Three.js | Analyst workspace, LIVE graph, Copilot, Cross-Bank dashboard |
| **In-Browser Engines** | TypeScript Web Workers | Data generator, features, LIVE detector, case agent: the site works with no backend |
| **Edge** | **Cloudflare Workers**, Cloudflare Tunnel, Email Workers | Static hosting, authenticated API proxy, verified Shield email alerts |
| **Backend** | **FastAPI**, Pydantic v2, SQLAlchemy, SQLite | REST + SSE API, case store, audit trail |
| **Graph & ML** | **PyTorch** (GraphSAGE, GATv2, temporal GNN), **XGBoost**, scikit-learn, NetworkX | Detection models, calibration, cross-bank graph |
| **Retrieval** | BM25 + MiniLM (sentence-transformers), ChromaDB | Regulator-guidance RAG with source, page and URL |
| **LLMs** | **Qwen3-4B + QLoRA** (PEFT, TRL, bitsandbytes) on **Ollama**; optional Groq / Workers AI / Gemini | Report drafting, plain-language explanations, agent planning |
| **Cryptography** | DH-OPRF / PSI (RFC 3526), Ed25519, SHA-256 hash chains, Merkle trees | Private cross-bank matching, signed ledgers, sealed case files |
| **Mobile** | **Kotlin**, **Jetpack Compose**, Material 3, Android Keystore | MuleHunter Shield app with on-device rules and encryption |
| **Testing** | Pytest, JUnit, TypeScript test scripts | 61 backend + 25 Android tests, LIVE red-team matrix |

---

## 🏛️ Architecture & Information Flow

```mermaid
flowchart TD
    subgraph DATA["1. Data"]
        Gen["Synthetic Generator<br/>(browser & backend, bit-identical)"]
        CSV["CSV Upload / LIVE Stream"]
        SMS["Bank SMS on the Phone"]
    end

    subgraph DETECT["2. Detection"]
        Live["LIVE Streaming Detector<br/>(4 patterns × 3 time scales)"]
        Feat["30 Leakage-Free Features<br/>at time t"]
        Models["E1–E5: Rules · XGBoost ·<br/>GraphSAGE / GATv2 · Temporal GNN"]
        Rules["Shield On-Device Rules"]
    end

    subgraph INVESTIGATE["3. Investigation"]
        Agent["AI Case Agent<br/>(3 hypotheses, 8 tools)"]
        RAG["Regulator Guidance RAG"]
        LLM["Fine-Tuned Qwen3-4B<br/>(local Ollama)"]
        Verifier["Programmatic Claim Verifier"]
    end

    subgraph CROSS["4. Cross-Bank"]
        PSI["DH-OPRF / PSI Matching"]
        Ledger["Signed Hash-Linked Ledger"]
    end

    subgraph HUMAN["5. Human Decision"]
        Analyst["Analyst Decision + Reason<br/>(no auto-freeze)"]
        Case["Sealed Case File<br/>(SHA-256, versioned)"]
        Customer["Customer: Escape Simulator,<br/>Checklist, Case File for Bank"]
    end

    Gen --> Live
    CSV --> Live
    Gen --> Feat --> Models --> Agent
    Live --> Agent
    Agent --> RAG --> LLM --> Verifier --> Analyst
    PSI --> Ledger --> Analyst
    Analyst --> Case
    SMS --> Rules --> Customer
    LLM -. "anonymised explanations" .-> Customer
```

---

## 🛡️ Responsible-AI Design

| Principle | How it is enforced |
|---|---|
| **Human in the loop** | No freeze, restrict or report button anywhere; decisions need an analyst and a reason |
| **LLM is never the classifier or a source of facts** | Detection is rules and trained models; LLM text is verified claim by claim |
| **Data minimisation** | The planner never sees account IDs or amounts; uploads never reach cloud LLMs unless enabled; Shield anonymises names |
| **No leakage** | Features and the agent use only what was known at evaluation time |
| **Auditability** | Sealed, versioned case files; signed ledgers for inter-bank and regulatory events |
| **Honest evaluation** | Results on an independent dataset are reported even where they are worse |

---

## 🚀 How to Run the Project

### Prerequisites
- **Node.js 20+** and npm
- **Python 3.12+**
- Optional: **Ollama** with an NVIDIA GPU (fine-tuned model), **Android Studio** (Shield app), **Git LFS** (model adapter)

### Step 1: Clone the Repository
```bash
git clone https://github.com/optimus168/mulegraph.git
cd mulegraph
git lfs pull            # optional: fetches the 127 MB LoRA adapter
```

### Step 2: Run the Web App
The in-browser engines work without any backend:
```bash
cd web
npm install
npm run dev             # http://localhost:5173
```

### Step 3: Run the Backend (optional)
Adds trained models, retrieval, LLM drafting, the cross-bank engine and the shared case store:
```bash
cd backend
python3 -m venv .venv && . .venv/bin/activate
pip install -e ".[dev]"
cp .env.example .env    # set MULEHUNTER_BACKEND_TOKEN; LLM keys are optional
./run-local.sh          # http://127.0.0.1:8080
```
Point the web app at it with `web/.dev.vars` (see `web/.dev.vars.example`).

> [!TIP]
> Open **LIVE** and press **★ Guided demo** for a 10-step captioned walkthrough.

### Step 4: Cross-Bank Demo in the Terminal
```bash
cd backend && . .venv/bin/activate
python -m cross_bank_intelligence.demo_runner --fast
```

### Step 5: Build the Fine-Tuned Model (optional)
Follow [backend/finetune/model/mulehunter-qwen/README.md](backend/finetune/model/mulehunter-qwen/README.md): it merges the committed adapter into the public Qwen3-4B base and registers `mulehunter-qwen` with Ollama. Without it, the Copilot uses a cloud LLM or a template drafter.

### Step 6: Run the Shield Android App
Open `shield-app/` in Android Studio and run it on an API 26+ device or emulator. Demo stories play from **Settings → Demo**. For email alerts and explanations, copy `shield.properties.example` to `shield.properties` and deploy `shield-worker/`.

> [!NOTE]
> Secrets live only in `backend/.env`, `.dev.vars` files, `shield-app/shield.properties` and Cloudflare Worker secrets. All are git-ignored, and each has an example file.

---

## 🧪 Testing & Verification

```bash
# Backend: 61 tests (detection, parity with the browser, LLM verifier, Shield, cross-bank, ledgers)
cd backend && . .venv/bin/activate && pytest -q

# Web: type check, LIVE detector, agent and red-team matrix
cd web && npx tsc -b && npx tsx scripts/test_live.mts && npx tsx scripts/test_agent.mts && npx tsx scripts/redteam_matrix.mts

# Android: 25 unit tests (parser, rules, simulator, case file, safety checks)
cd shield-app && ./gradlew testDebugUnitTest
```

---

## 📂 Repository Structure

```
mulegraph/
├── web/                         # React 19 + TypeScript + Vite
│   ├── src/app/                 # Analyst views: LIVE, Network, Alerts, Copilot, Benchmarks, Cross-Bank
│   ├── shared/                  # Pure-TS engines: generator, features, rules, LIVE detector, case agent
│   └── worker/                  # Cloudflare Worker: static assets + API proxy
├── backend/                     # FastAPI service
│   ├── src/mulehunter/
│   │   ├── ingestion/  graph/  scoring/  models/  evaluation/
│   │   ├── rag/  agents/  llm/  api/
│   │   ├── cross_bank_intelligence/   # 3-bank simulator, PSI, multi-channel detector, ledger
│   │   ├── privacy_consortium/        # Pseudonymous tokens, Bloom filters, attestations
│   │   └── audit_ledger/              # Regulatory ledger (Ed25519 + Merkle)
│   ├── finetune/                # Qwen3-4B QLoRA: data, training, adapter (LFS), Ollama export
│   └── tests/                   # 61 pytest tests
├── shield-app/                  # MuleHunter Shield (Kotlin, Jetpack Compose)
├── shield-worker/               # Cloudflare Worker: verified email alerts, explanations
├── dataset/                     # LIVE demo CSVs (synthetic)
└── docs/                        # All documentation
```

---

## 📚 Documentation Index

| Document | Description |
|---|---|
| 🏛️ **[Project Overview](docs/PROJECT_OVERVIEW.md)** | Every part, architecture, models, results, how to run |
| 🛡️ **[Judges' Guide](docs/JUDGES_GUIDE.md)** | 5-minute demo script, what's real vs simulated, likely questions |
| ⚡ **[LIVE](docs/LIVE.md)** · **[LIVE File Demo](docs/LIVE_FILE_DEMO.md)** | The streaming detector, red-team and case agent in depth |
| 🏦 **[Cross-Bank Intelligence](docs/CROSS_BANK_INTELLIGENCE.md)** | Private matching, multi-channel detection, ledger, API |
| 📱 **[Shield App](docs/SHIELD_APP.md)** | Android app: rules, escape simulator, privacy, email Worker, demo guide |
| 🦙 **[Fine-Tuning](docs/FINETUNE.md)** · **[LLM Setup](docs/LLM_SETUP.md)** | Fine-tuning Qwen, configuring local and cloud LLMs |
| 📊 **[Evaluation](docs/EVALUATION.md)** · **[IBM Evaluation](docs/IBM_EVAL.md)** | Full benchmark tables |
| 💻 **[Tech Stack](docs/TECH_STACK.md)** · **[Datasets](docs/DATASETS.md)** · **[KB Sources](docs/KB_SOURCES.md)** | Technologies, datasets with licences, retrieval sources |
| 🔧 **[Operations](docs/RUN_AFTER_REBOOT.md)** | Running and deploying the full setup |

---

## 📄 License & Disclaimer

This project is licensed under the **MIT License**; see the [LICENSE](LICENSE) file for details. The fine-tuned adapter is derived from Qwen3-4B-Instruct-2507, which is licensed under Apache-2.0.

**Limitations:**

- All data is synthetic or from a public synthetic benchmark (IBM AMLworld); nothing has been tested on real bank data.
- The cross-bank network is three simulated banks in one process. The cryptography is real, but the banks are not separate parties, and the ledger is a local simulator with a Hyperledger Fabric-shaped interface.
- The Shield app's rules target Indian bank SMS formats and are demonstrated with synthetic stories.

> [!NOTE]
> **Disclaimer:** *MULEHUNTER AI is a research prototype. Scores flag anomalous money-movement patterns for human review; they are never a finding of guilt. Nothing in this project freezes, restricts or reports an account automatically.*
