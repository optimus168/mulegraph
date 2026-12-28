/**
 * Where is the money now? Forward trace of the funds that entered a flagged account, through later transfers, to the end of the data.
 *
 * Method: proportional ("haircut") tracing in time order. Every account keeps an observed balance (transfers seen in the data, starting at 0)
 * and a traced part of it. Money arriving at the flagged account is traced. When an account sends money, the traced share of that payment
 * equals the traced share of its balance at that moment; if it sends more than its observed balance, the excess is treated as untraced money
 * it held before the data starts. Traced money is conserved, so at the end it is spread over the accounts that hold it.
 *
 * This is not a balance check: the transfer data has no balances, cash withdrawals, card or crypto spending, so "still held" is an upper bound
 * of what may remain in each account. Any hold or recall is an investigator's decision under the bank's procedures.
 */
import { FX_TO_USD } from "./types";
import type { GraphIndex } from "./graphQuery";

export interface TraceRow {
  account: string; hop: number; tracedIn: number; movedOn: number; held: number; firstIn: number; outAfterMin: number | null;
  payers: number; merchantLike: boolean; rank?: number;
}
export interface FundsTrace {
  account: string; entered: number; inTx: number; firstIn: number | null; asOf: number;
  heldTotal: number; heldAtTarget: number; rows: TraceRow[]; other: { accounts: number; held: number }; reached: number; maxHop: number;
}

const DUST = 1;   // USD: smaller traced amounts are not listed

export function traceFunds(ix: GraphIndex, account: string, tEval: number, top = 10): FundsTrace {
  const order = ix.rows.map((_, i) => i).filter((i) => ix.ms[i] <= tEval).sort((a, b) => ix.ms[a] - ix.ms[b] || a - b);
  const bal = new Map<string, number>(), tr = new Map<string, number>(), hop = new Map<string, number>([[account, 0]]);
  const tin = new Map<string, number>(), tout = new Map<string, number>(), firstIn = new Map<string, number>(), firstOut = new Map<string, number>();
  let entered = 0, inTx = 0, first: number | null = null;
  const add = (m: Map<string, number>, k: string, v: number) => m.set(k, (m.get(k) ?? 0) + v);
  for (const i of order) {
    const r = ix.rows[i], usd = r.amount * (FX_TO_USD[r.currency] ?? 1), s = r.source_account, d = r.destination_account, t = ix.ms[i];
    if (s === d) continue;
    const bs = bal.get(s) ?? 0, ts = tr.get(s) ?? 0;
    let traced = ts > 0 ? Math.min(ts, usd * ts / Math.max(bs, usd)) : 0;
    if (traced > 0) { tr.set(s, ts - traced); add(tout, s, traced); if (!firstOut.has(s)) firstOut.set(s, t); }
    bal.set(s, Math.max(0, bs - usd));
    if (d === account && s !== account) { entered += usd - traced; inTx++; first ??= t; traced = usd; }   // money entering the flagged account is traced in full
    bal.set(d, (bal.get(d) ?? 0) + usd);
    if (traced > 0) {
      add(tr, d, traced); add(tin, d, traced);
      if (!firstIn.has(d)) firstIn.set(d, t);
      if (!hop.has(d)) hop.set(d, (hop.get(s) ?? 0) + 1);
    }
  }
  const payersOf = (a: string) => new Set((ix.byAcc.get(a) ?? []).filter((i) => ix.rows[i].destination_account === a && ix.ms[i] <= tEval).map((i) => ix.rows[i].source_account)).size;
  const sentOf = (a: string) => (ix.byAcc.get(a) ?? []).filter((i) => ix.rows[i].source_account === a && ix.ms[i] <= tEval).length;
  const all: TraceRow[] = [...tr.entries()].filter(([, v]) => v >= DUST).map(([a, held]) => {
    const fi = firstIn.get(a) ?? first ?? 0, fo = firstOut.get(a), payers = payersOf(a);
    return { account: a, hop: hop.get(a) ?? 0, tracedIn: tin.get(a) ?? 0, movedOn: tout.get(a) ?? 0, held, firstIn: fi, outAfterMin: fo !== undefined && fo >= fi ? Math.round((fo - fi) / 60000) : null,
      payers, merchantLike: payers >= 15 && sentOf(a) <= payers * 0.1 };
  }).sort((x, y) => y.held - x.held);
  all.forEach((r, i) => { if (i < top) r.rank = i + 1; });
  const rows = all.slice(0, top), rest = all.slice(top);
  return {
    account, entered, inTx, firstIn: first, asOf: tEval, heldTotal: all.reduce((s, r) => s + r.held, 0), heldAtTarget: tr.get(account) ?? 0,
    rows, other: { accounts: rest.length, held: rest.reduce((s, r) => s + r.held, 0) }, reached: hop.size - 1, maxHop: Math.max(0, ...hop.values()),
  };
}
