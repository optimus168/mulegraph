import { AnimatePresence, motion } from "motion/react";
import { Fragment, useEffect, useMemo, useRef, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { type FeatureTable } from "../../shared/features";
import { buildEvidence, DISCLAIMER, runWorkflow, type Claim, type EvidenceBundle, type Mode, type RunResult, type TraceEvent, type Verification } from "../../shared/investigate";
import type { Retrieved } from "../../shared/kb";
import { DEFAULT_RULES, scoreAll, scoreRow } from "../../shared/rules";
import { Gate } from "./NetworkView";
import { ApiError, apiJson, postJson } from "../lib/api";
import { useRun } from "./RunContext";
import type { FundsTrace } from "../../shared/recovery";
import "../styles/live.css";

const usd = (v: number) => "$" + Math.round(v).toLocaleString("en-US");
const when = (t: number) => new Date(t).toISOString().slice(0, 16).replace("T", " ") + " UTC";
function FundsPanel({ tr, flagged, busy }: { tr: FundsTrace | null; flagged: Set<string>; busy: boolean }) {
  if (!tr) return <div className="card"><h2>Where the money is now · recovery</h2><p className="mono note">{busy ? "Tracing the funds…" : "Pick an alert to trace its funds."}</p></div>;
  const max = Math.max(1, ...tr.rows.map((r) => r.tracedIn)), topShare = tr.heldTotal ? tr.rows.reduce((s, r) => s + r.held, 0) / tr.heldTotal : 0;
  return (
    <div className="card funds">
      <div className="between"><h2>Where the money is now · recovery</h2><span className="mono lbl" style={{ margin: 0 }}>as of {when(tr.asOf)}</span></div>
      {!tr.inTx ? <p className="mono note">{tr.account} received no transfers in this dataset, so there is nothing to trace.</p> : <>
        <div className="cash-total mono">
          {usd(tr.entered)} entered {tr.account} in {tr.inTx} transfer{tr.inTx > 1 ? "s" : ""} from {when(tr.firstIn!)}. Following it through later transfers: <b>{usd(tr.heldTotal)}</b> is still in {tr.rows.length + tr.other.accounts} account{tr.rows.length + tr.other.accounts === 1 ? "" : "s"} at the end of the data
          {tr.heldAtTarget >= 1 ? <>, {usd(tr.heldAtTarget)} of it in {tr.account} itself</> : null}.
          {tr.other.accounts > 0 && <> The {tr.rows.length} accounts below hold {Math.round(topShare * 100)} %; the rest is spread over {tr.other.accounts.toLocaleString("en-US")} more ({usd(tr.other.held)}).</>}
        </div>
        {tr.rows.map((r) => (
          <div key={r.account} className="cash-row">
            <div className="cash-l mono"><span><em>#{r.rank}</em>{r.account}{r.account === tr.account ? " (this alert)" : ` · hop ${r.hop}`}{flagged.has(r.account) && r.account !== tr.account ? <b className="fl"> flagged</b> : null}{r.merchantLike ? <span className="dim"> · merchant-like ({r.payers} payers)</span> : null}</span>
              <span className="dim">{usd(r.tracedIn)} traced in{r.outAfterMin !== null ? ` · first sent on after ${r.outAfterMin.toLocaleString("en-US")} min` : " · none sent on"}</span></div>
            <div className="cash-bar" style={{ width: `${Math.max(8, (r.tracedIn / max) * 100)}%` }} title={`sent on ${usd(r.movedOn)} · still held ${usd(r.held)}`}>
              {r.movedOn >= 1 && <motion.i className="movedOn" initial={{ width: 0 }} animate={{ width: `${Math.min(100, (r.movedOn / Math.max(r.tracedIn, r.movedOn + r.held)) * 100)}%` }} transition={{ duration: 0.7 }} />}
              <motion.i className="held" initial={{ width: 0 }} animate={{ width: `${(r.held / Math.max(r.tracedIn, r.movedOn + r.held)) * 100}%` }} transition={{ duration: 0.7 }} />
            </div>
            <div className="cash-held mono">{usd(r.held)} possibly still held</div>
          </div>))}
        <div className="cm-legend mono"><span><i className="sw movedOn" />sent on</span><span><i className="sw held" />possibly still held</span></div>
        {tr.rows.some((r) => r.tracedIn > tr.entered * 1.05) && <p className="note mono">The money went round a loop, so the same dollars passed some accounts more than once: their "traced in" adds up every pass and can exceed what entered.</p>}
        <p className="note mono">Proportional tracing in time order: when an account pays out, the traced share of the payment equals the traced share of its observed balance. Traced money reached {tr.reached.toLocaleString("en-US")} account{tr.reached === 1 ? "" : "s"} within {tr.maxHop} hop{tr.maxHop === 1 ? "" : "s"}. This dataset holds account-to-account transfers only: no balances, cash withdrawals, card or crypto spending, so "possibly still held" is an upper bound, not a recoverable balance, and money in a merchant-like or ordinary account may belong to an innocent recipient. Any hold or recall request is an investigator's decision under the bank's procedures. Cash-out locations (ATM, cash agent, crypto desk) are shown in <Link to="/app/live">LIVE</Link>, whose feed includes them.</p>
      </>}
    </div>
  );
}

const NODES = ["intake_node", "evidence_node", "retrieval_node", "synthesis_node", "verifier_node", "revise_or_finish", "finalize_node"] as const;
const SHORT: Record<string, string> = { intake_node: "intake", evidence_node: "evidence", retrieval_node: "retrieval", synthesis_node: "synthesis", verifier_node: "verifier", revise_or_finish: "revise / finish", finalize_node: "finalize" };
const QUESTIONS = ["Summarize why this account was flagged.", "Who received the funds?", "How fast did the funds move?", "What are the limitations of this alert?"];
const MODES: [Mode, string, string][] = [["clean", "Clean draft", "Drafter makes no mistakes"], ["hallucinate_once", "Hallucination → retry", "Draft 1 invents facts; retry fixes it"], ["hallucinate_persistent", "Persistent errors", "Unsupported sentences are removed"]];
const AUDIT_KEY = "mulehunter.audit";
type Drafter = "auto" | "local" | "cloud" | "template";
interface LlmCaps { local_model: string | null; cloud: boolean }
const sha = async (t: string) => [...new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(t)))].map((b) => b.toString(16).padStart(2, "0")).join("");

function Cited({ text }: { text: string }) {
  return <>{text.split(/(\bACC\d{5}\b|\bTX\d{7}\b|\bKB-[A-Z]+-\d{3}\b)/g).map((p, i) => /^ACC/.test(p) ? <code key={i} className="cite acc">{p}</code> : /^TX\d/.test(p) ? <code key={i} className="cite tx">{p}</code> : /^KB-/.test(p) ? <code key={i} className="cite kb">{p}</code> : <Fragment key={i}>{p}</Fragment>)}</>;
}

export default function CopilotView() {
  const { run, graph, graphInfo, graphState, restore, computedBy } = useRun();
  const [ranOn, setRanOn] = useState<"backend" | "browser" | null>(null), [ranMode, setRanMode] = useState<Mode>("clean");
  const [ft, setFt] = useState<FeatureTable | null>(null);
  const [sp, setSp] = useSearchParams();
  const [question, setQuestion] = useState(QUESTIONS[0]), [mode, setMode] = useState<Mode>("clean");
  const [trace, setTrace] = useState<TraceEvent[]>([]), [busy, setBusy] = useState(false), [err, setErr] = useState<string | null>(null);
  const [passages, setPassages] = useState<Retrieved[]>([]), [draft, setDraft] = useState<Claim[] | null>(null), [ver, setVer] = useState<Verification | null>(null), [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<RunResult | null>(null), [bundle, setBundle] = useState<EvidenceBundle | null>(null), [showJson, setShowJson] = useState<"bundle" | "audit" | null>(null);
  const logRef = useRef<HTMLDivElement>(null);
  const [drafter, setDrafter] = useState<Drafter>("auto"), [ranDrafter, setRanDrafter] = useState<Drafter>("auto"), [caps, setCaps] = useState<LlmCaps | null>(null);
  useEffect(() => { if (computedBy !== "backend") return; let live = true;
    apiJson<{ local_only: { llm_drafter: LlmCaps & { enabled: boolean } } }>("/capabilities").then((c) => { if (!live) return; const l = c.local_only.llm_drafter; setCaps({ local_model: l.enabled ? l.local_model : null, cloud: l.enabled && l.cloud }); }).catch(() => live && setCaps(null));
    return () => { live = false; }; }, [computedBy]);
  const uploaded = run?.source !== "generated";

  useEffect(() => { if (!graph || !graphInfo) return; let live = true; graph.features(graphInfo.t1).then((f) => live && setFt(f)); return () => { live = false; }; }, [graph, graphInfo]);
  const alerts = useMemo(() => (ft ? scoreAll(ft, DEFAULT_RULES).filter((s) => s.score >= DEFAULT_RULES.alertThreshold).sort((a, b) => b.score - a.score).slice(0, 40) : []), [ft]);
  const account = sp.get("alert") ?? alerts[0]?.id ?? "";
  const [funds, setFunds] = useState<FundsTrace | null>(null), [tracing, setTracing] = useState(false);
  useEffect(() => { if (!graph || !graphInfo || !account) return; let live = true; setTracing(true); setFunds(null);
    graph.trace(account, graphInfo.t1).then((t) => live && setFunds(t)).catch(() => live && setFunds(null)).finally(() => live && setTracing(false));
    return () => { live = false; }; }, [graph, graphInfo, account]);
  const flagged = useMemo(() => new Set(alerts.map((a) => a.id)), [alerts]);
  useEffect(() => { logRef.current?.scrollTo({ top: logRef.current.scrollHeight, behavior: "smooth" }); }, [trace.length]);

  if (!run) return <Gate title="No dataset loaded" body="Generate or upload a dataset first — investigations are built from its alerts." cta="Go to Dataset" to="/app/dataset" />;
  if (graphState === "lost") return <Gate title="Graph index not in memory" body={run.source === "generated" ? "The page was reloaded. Rebuild from the same seed (identical hash) to continue." : "The page was reloaded. Upload the CSV again to continue."} cta={run.source === "generated" ? "Rebuild from seed" : "Go to Dataset"} to={run.source === "generated" ? undefined : "/app/dataset"} onClick={run.source === "generated" ? restore : undefined} />;

  const state = (n: string) => { const l = [...trace].reverse().find((e) => e.node === n); return !l ? "idle" : l.status === "done" ? "done" : l.status === "error" ? "error" : l.status === "retry" ? "retry" : "active"; };
  const retries = trace.filter((e) => e.node === "revise_or_finish" && e.status === "retry").length;

  async function go() {
    if (!graph || !ft || !graphInfo || !account) return;
    setBusy(true); setRanMode(mode); setRanDrafter(drafter); setErr(null); setTrace([]); setPassages([]); setDraft(null); setVer(null); setResult(null); setAttempt(0); setShowJson(null);
    try {
      const i = ft.ids.indexOf(account); if (i < 0) throw new Error("Account not found");
      if (computedBy === "backend") {
        try {
          const alertId = `ALT-${run!.sha256.slice(0, 6).toUpperCase()}-${account.slice(3)}`;
          const res = await postJson<RunResult & { evidence: EvidenceBundle }>(`/investigate/${alertId}`, { question, mode, drafter });
          setBundle(res.evidence); setRanOn("backend"); let k = 0;
          for (const e of res.audit.trace) {
            await new Promise((r) => setTimeout(r, 420)); setTrace((t) => [...t, e]);
            if (e.node === "retrieval_node" && e.status === "done") setPassages(res.passages);
            if (e.node === "synthesis_node" && e.status === "done") { setDraft(res.drafts[k]); setAttempt(k); }
            if (e.node === "verifier_node") { setVer(res.verifications[k]); setDraft(res.drafts[k]); k++; }
          }
          setResult(res); setDraft(null);
          try { const prev = JSON.parse(localStorage.getItem(AUDIT_KEY) ?? "[]"); localStorage.setItem(AUDIT_KEY, JSON.stringify([{ ...res.audit, report: res.report }, ...prev].slice(0, 20))); } catch { /* storage unavailable */ }
          return;
        } catch (e) { if (e instanceof ApiError && e.status >= 400 && e.status < 500 && e.status !== 401) throw e; setTrace([]); setPassages([]); setDraft(null); setVer(null); setAttempt(0); }
      }
      setRanOn("browser");
      const [paths, tl] = await Promise.all([graph.paths(account, graphInfo.t1), graph.timeline(account, graphInfo.t1)]);
      const s = scoreRow(ft, i, DEFAULT_RULES), b = buildEvidence({ ft, s, sha: run!.sha256, paths, tl }); setBundle(b);
      const hash = await sha(JSON.stringify(b));
      const r = await runWorkflow({ b, question, mode, knownAlertIds: new Set(alerts.map((a) => `ALT-${run!.sha256.slice(0, 6).toUpperCase()}-${a.id.slice(3)}`)), bundleHash: hash }, (e, st) => {
        setTrace((t) => [...t, e]); if (st.passages) setPassages(st.passages); if (st.draft) setDraft(st.draft); if (st.verification) setVer(st.verification); if (st.attempt !== undefined) setAttempt(st.attempt);
      });
      setResult(r); setDraft(null);
      try { const prev = JSON.parse(localStorage.getItem(AUDIT_KEY) ?? "[]"); localStorage.setItem(AUDIT_KEY, JSON.stringify([{ ...r.audit, report: r.report }, ...prev].slice(0, 20))); } catch { /* storage unavailable */ }
    } catch (e) { setErr(e instanceof Error ? e.message : "Investigation failed"); } finally { setBusy(false); }
  }

  const showClaims = draft ?? result?.report.claims ?? null;
  return (
    <div className="view">
      <div className="view-head"><div><div className="kicker">View 04 · investigation copilot</div><h1>Copilot</h1><p className="lead" style={{ fontSize: ".98rem" }}>A bounded seven-node workflow drafts a cautious report from a read-only evidence bundle, then code verifies every account, transaction, number and source before anything is shown.</p></div></div>
      <div className="note-banner mono">Who drafts: with the laptop backend up and <b>Clean draft</b> selected, pick the drafting model. <b>Local Qwen</b> is a Qwen3-4B fine-tuned (QLoRA) for this report format, running on the laptop GPU through Ollama, so the data never leaves the laptop. <b>Cloud LLM</b> uses free tiers (Groq → Workers AI → Gemini). <b>Auto</b> tries the local model first. Whichever model drafts, the verifier checks every claim against the evidence bundle. The two error modes deliberately use the template drafter so you can watch the verifier catch planted mistakes. Without the backend, drafting is template-based in the browser. An uploaded CSV may be drafted by the local model but is never sent to a cloud LLM. The line under the report says which drafter ran. Knowledge-base passages are verbatim excerpts from public FinCEN and UK FCA documents when the backend runs (FATF reports are not indexed yet) and paraphrased demo summaries in the browser fallback.</div>

      <div className="card cp-controls">
        <div className="cp-row">
          <label className="field" style={{ flex: "1 1 260px", marginBottom: 0 }}><div className="between"><span>Alert</span><b className="mono">{alerts.length} available</b></div>
            <select className="inp" value={account} onChange={(e) => setSp({ alert: e.target.value }, { replace: true })} disabled={busy || !alerts.length} aria-label="Alert">
              {alerts.map((a) => <option key={a.id} value={a.id}>{a.id} · score {a.score.toFixed(2)} · {a.band}</option>)}</select></label>
          <div className="field" style={{ flex: "2 1 340px", marginBottom: 0 }}><div className="between"><span>Analyst question</span></div><input className="inp" style={{ fontFamily: "var(--font-sans)" }} value={question} onChange={(e) => setQuestion(e.target.value)} disabled={busy} aria-label="Analyst question" /></div>
        </div>
        <div className="chip-row" style={{ margin: "12px 0" }}>{QUESTIONS.map((q) => <button key={q} className={"tag chip-btn" + (q === question ? " on" : "")} disabled={busy} onClick={() => setQuestion(q)}>{q}</button>)}</div>
        <div className="cp-row" style={{ alignItems: "center" }}>
          <div className="seg2 modes" role="group" aria-label="Drafter behaviour">{MODES.map(([m, l, t]) => <button key={m} title={t} className={mode === m ? "on" : ""} disabled={busy} onClick={() => setMode(m)}>{l}</button>)}</div>
          {computedBy === "backend" && <div className="seg2 modes" role="group" aria-label="Drafting model" title={mode !== "clean" ? "The error modes always use the template drafter" : undefined}>
            {([["auto", "Auto", caps?.local_model ? "Local model first, cloud LLMs as fallback" : "Cloud LLMs (Groq → Workers AI → Gemini)"],
               ["local", caps?.local_model ? `Local ${caps.local_model.replace(/:latest$/, "")}` : "Local Qwen", caps?.local_model ? "Fine-tuned Qwen3-4B on the laptop GPU via Ollama; data stays on the laptop" : "No local model found in Ollama on the backend"],
               ["cloud", "Cloud LLM", uploaded ? "Uploaded data is never sent to cloud LLMs" : "Groq → Workers AI → Gemini (free tier)"],
               ["template", "Template", "Fixed sentences built from the evidence, no LLM"]] as [Drafter, string, string][]).map(([d, l, t]) =>
              <button key={d} title={t} className={drafter === d ? "on" : ""} disabled={busy || mode !== "clean" || (d === "local" && !caps?.local_model) || (d === "cloud" && (uploaded || caps?.cloud === false))} onClick={() => setDrafter(d)}>{l}</button>)}
          </div>}
          <motion.button className="btn btn-primary" onClick={go} disabled={busy || !ft || !alerts.length} whileTap={{ scale: 0.96 }} style={{ marginLeft: "auto" }}>{busy ? <><span className="spin" />Investigating…</> : !ft ? "Computing features…" : "▶ Run investigation"}</motion.button>
        </div>
        {err && <div className="alert-err mono" style={{ marginTop: 12 }}>✗ {err}</div>}
      </div>

      <div className="card wf">
        <div className="wf-track">
          {NODES.map((n, i) => { const st = state(n); return (
            <Fragment key={n}>
              <motion.div className={"wf-node " + st} animate={st === "active" || st === "retry" ? { scale: [1, 1.07, 1] } : { scale: 1 }} transition={{ repeat: st === "active" || st === "retry" ? Infinity : 0, duration: 1.1 }}>
                <i>{st === "done" ? "✓" : st === "error" ? "!" : i + 1}</i><span className="mono">{SHORT[n]}</span>
                {n === "revise_or_finish" && retries > 0 && <b className="badge mono">↻ {retries}</b>}
              </motion.div>
              {i < NODES.length - 1 && <div className="wf-link"><motion.i initial={false} animate={{ width: ["done"].includes(state(NODES[i])) ? "100%" : "0%" }} transition={{ duration: 0.5 }} /></div>}
            </Fragment>); })}
        </div>
        <div className="wf-loop mono">{retries > 0 ? `↩ verifier rejected draft ${retries}× — synthesis re-run with verifier feedback (max 2 retries)` : "verifier → revise_or_finish → synthesis loop (max 2 retries) or finalize"}</div>
      </div>

      <div className="cp-grid">
        <div style={{ display: "grid", gap: 16, minWidth: 0 }}>
          <div className="card">
            <div className="between"><h2>Report</h2>{result && <span className="tag" style={{ color: "var(--emerald)", borderColor: "currentColor" }}>verified · {result.report.retries} retr{result.report.retries === 1 ? "y" : "ies"}</span>}{!result && draft && <span className="tag" style={{ color: "var(--amber)", borderColor: "currentColor" }}>draft v{attempt + 1}</span>}</div>
            {!showClaims && !busy && <p className="mono note">Choose an alert and run the investigation. The draft appears claim by claim and is verified before it is kept.</p>}
            <div className="claims">
              <AnimatePresence mode="popLayout">
                {showClaims?.map((c, i) => { const chk = ver?.checks[i]; const bad = !result && chk && !chk.ok, good = !result && chk?.ok;
                  return (<motion.div key={attempt + "-" + i + c.text.slice(0, 12)} layout initial={{ opacity: 0, y: 14 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, x: 40, height: 0 }} transition={{ delay: result ? i * 0.07 : (draft ? i * 0.12 : 0) }} className={"claim2" + (bad ? " bad" : good || result ? " ok" : "")}>
                    <div><Cited text={c.text} /></div>
                    {bad && <div className="cerr mono">{chk!.errors.map((e) => <span key={e}>✗ {e}</span>)}</div>}
                    {(good || result) && <span className="tick mono">✓ verified</span>}
                  </motion.div>); })}
              </AnimatePresence>
            </div>
            {result && result.report.removed.length > 0 && <div className="removed"><div className="mono lbl">REMOVED — UNSUPPORTED AFTER {result.report.retries} RETRIES</div>{result.report.removed.map((c, i) => <div key={i} className="mono"><s>{c.text}</s></div>)}</div>}
            {result && ranOn && <div className="engine-note mono" role="status">● Workflow executed on the {ranOn === "backend" ? `backend (evidence, retrieval, verifier, audit saved server-side) · retrieval: ${(result.passages[0] as { method?: string } | undefined)?.method ?? "keyword"} · drafter: ${(() => { const d = (result.report as { drafter?: { kind?: string; provider?: string; model?: string } }).drafter; return d?.kind === "llm" ? `${d.provider}/${d.model} (verified)` : ranMode !== "clean" ? "template (error-injection mode)" : ranDrafter === "template" ? "template (selected)" : `template${(d as { llm_error?: string } | undefined)?.llm_error ? ` (LLM unavailable: ${String((d as { llm_error?: string }).llm_error).slice(0, 80)})` : " (LLM not used for this dataset)"}`; })()}` : "browser engine"}</div>}
            {result && <div className="disc mono">{DISCLAIMER}</div>}
          </div>

          <div className="card">
            <h2>Cited passages <span className="mono" style={{ color: "var(--text-3)", fontSize: ".68rem" }}>hybrid BM25 + cosine · top 4</span></h2>
            {passages.length === 0 ? <p className="mono note">Retrieval runs at node 3.</p> : <div className="passages">{passages.map((p, i) => (
              <motion.div key={p.chunk.chunk_id} className="psg" initial={{ opacity: 0, y: 16 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: i * 0.12 }}>
                <div className="between"><code className="cite kb">{p.chunk.chunk_id}</code><span className="mono" style={{ fontSize: ".66rem", color: "var(--cyan)" }}>{p.score.toFixed(2)}</span></div>
                <div className="sbar" style={{ width: "100%", margin: "6px 0" }}><motion.i initial={{ width: 0 }} animate={{ width: p.score * 100 + "%" }} transition={{ duration: 0.8, delay: 0.2 + i * 0.1 }} style={{ background: "var(--cyan)" }} /></div>
                <b>{p.chunk.title}</b><p>{p.chunk.text}</p>
                <div className="mono meta">{p.chunk.org} · {p.chunk.date} · § {p.chunk.section}</div>
              </motion.div>))}</div>}
          </div>
        </div>

        <div style={{ display: "grid", gap: 16, minWidth: 0, alignContent: "start" }}>
          <div className="card">
            <div className="between"><h2>Trace</h2><span className="mono lbl" style={{ margin: 0 }}>{trace.length} events</span></div>
            <div className="tracelog mono" ref={logRef}>
              {trace.length === 0 && <span style={{ color: "var(--text-3)" }}>waiting for a run…</span>}
              <AnimatePresence initial={false}>{trace.map((e, i) => <motion.div key={i} initial={{ opacity: 0, x: -12 }} animate={{ opacity: 1, x: 0 }} className={"tr " + e.status}><span>{new Date(e.t).toISOString().slice(11, 19)}</span><b>{SHORT[e.node]}</b><em>{e.status === "retry" ? "↻" : e.status === "error" ? "✗" : e.status === "done" ? "✓" : "…"}</em><span className="d">{e.detail}</span></motion.div>)}</AnimatePresence>
            </div>
          </div>
          {bundle && <div className="card">
            <div className="between"><h2>Evidence &amp; audit</h2><div className="chip-row"><button className={"tag chip-btn" + (showJson === "bundle" ? " on" : "")} onClick={() => setShowJson(showJson === "bundle" ? null : "bundle")}>evidence bundle</button>{result && <button className={"tag chip-btn" + (showJson === "audit" ? " on" : "")} onClick={() => setShowJson(showJson === "audit" ? null : "audit")}>audit record</button>}</div></div>
            <div className="kv mono"><div><span>alert</span><b>{bundle.alert_id}</b></div><div><span>model</span><b>{bundle.model_version}</b></div><div><span>dataset</span><b>{bundle.dataset_sha256.slice(0, 10)}…</b></div><div><span>bundle sha256</span><b>{result?.audit.bundle_sha256.slice(0, 10) ?? "…"}…</b></div></div>
            <AnimatePresence>{showJson && <motion.pre className="json mono" initial={{ opacity: 0, height: 0 }} animate={{ opacity: 1, height: "auto" }} exit={{ opacity: 0, height: 0 }}>{JSON.stringify(showJson === "bundle" ? { ...bundle, paths: bundle.paths.map((p) => ({ accounts: p.accounts, tx: p.hops.map((h) => h.tx), elapsedS: p.elapsedS, flowConservation: p.flowConservation })), allowed_tx: `[${bundle.allowed_tx.length} ids]`, allowed_accounts: `[${bundle.allowed_accounts.length} ids]`, subgraph_nodes: `[${bundle.subgraph_nodes.length} ids]` } : result!.audit, null, 2)}</motion.pre>}</AnimatePresence>
            <p className="note mono">The LLM-side drafter can read this bundle but cannot change it. Audit records are kept in this browser (last 20) until the backend persists them.</p>
            <div className="chip-row"><Link to={`/app/feedback?alert=${bundle.target_account}`} className="btn btn-primary sm">Record disposition &amp; export ✓</Link><Link to={`/app/network?account=${bundle.target_account}`} className="btn btn-ghost sm">Network ◉</Link></div>
          </div>}
        </div>
      </div>
      <FundsPanel tr={funds} flagged={flagged} busy={tracing} />
    </div>
  );
}
