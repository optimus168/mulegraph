/**
 * MuleHunter Shield alert Worker.
 *
 * Sends email for the Android app, and proxies its "explain in simple words" requests to the local Qwen model on the MuleHunter backend.
 * Email:
 *  - only from alerts@example.com (the binding is restricted to it),
 *  - only to an address proven with a one-time code (the device then holds a signed token bound to that address),
 *  - only from fixed templates: the app supplies short text fields that are length-limited, HTML-escaped, digit-masked and link-defanged.
 * No database of users: challenges and device tokens are HMAC-signed and stateless. KV holds only counters, used codes and revocations.
 * Explain: fixed fields only (no free prompt), size-limited, rate-limited per IP and per day, forwarded with a token that opens only the
 * backend's /api/v1/shield/* routes. The backend uses the local model only and checks the answer against the alert before returning it.
 */

interface SendEmail {
  send(msg: {
    to: string | string[]
    from: string | { email: string; name?: string }
    subject: string
    html?: string
    text?: string
    headers?: Record<string, string>
  }): Promise<{ messageId: string }>
}
interface RateLimit { limit(o: { key: string }): Promise<{ success: boolean }> }
interface KV {
  get(key: string): Promise<string | null>
  put(key: string, value: string, opts?: { expirationTtl?: number }): Promise<void>
}

export interface Env {
  EMAIL: SendEmail
  KV: KV
  LIMIT_IP: RateLimit
  LIMIT_REG: RateLimit
  LIMIT_DEV: RateLimit
  LIMIT_EXPLAIN: RateLimit
  SIGNING_KEY: string
  APP_KEY: string
  FROM_EMAIL: string
  FROM_NAME: string
  BACKEND_URL?: string
  SHIELD_BACKEND_TOKEN?: string
}

const CODE_TTL_MS = 15 * 60_000
const TOKEN_TTL_MS = 365 * 86_400_000
const MAX_CODES_PER_EMAIL_DAY = 5
const MAX_CODES_PER_IP_DAY = 30
const MAX_ALERTS_PER_DEVICE_DAY = 30
const MAX_EXPLAIN_DAY = 300
const MAX_BODY = 16_000

const KINDS = new Set([
  'RECEIVE_FORWARD', 'FAN_IN', 'RETURN_REQUEST', 'FAKE_CREDIT_SMS', 'RECRUITMENT', 'PHISHING', 'ACCOUNT_ACCESS', 'IMPOSSIBLE_TRAVEL', 'SPIKE',
  'STOPPED_CONTACT', 'TEST',
])
const SEV: Record<string, [string, string]> = { HIGH: ['#DC2626', 'High risk'], MEDIUM: ['#B45309', 'Needs a look'], LOW: ['#0E7490', 'Worth knowing'] }
const EMAIL_RE = /^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,190}\.[A-Za-z]{2,24}$/

// ---- small helpers ---------------------------------------------------------------------------------------------------
const enc = new TextEncoder()
const json = (o: unknown, status = 200) =>
  new Response(JSON.stringify(o), { status, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' } })

class HttpError extends Error { constructor(public status: number, msg: string) { super(msg) } }

function b64u(bytes: ArrayBuffer | Uint8Array): string {
  const b = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes)
  let s = ''
  for (const x of b) s += String.fromCharCode(x)
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}
function unb64u(s: string): Uint8Array<ArrayBuffer> {
  let t = s.replace(/-/g, '+').replace(/_/g, '/')
  while (t.length % 4) t += '='
  const bin = atob(t)
  const out = new Uint8Array(new ArrayBuffer(bin.length))
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i)
  return out
}
function same(a: string, b: string): boolean {
  const x = enc.encode(a), y = enc.encode(b)
  if (x.length !== y.length) return false
  return (crypto.subtle as unknown as { timingSafeEqual(a: Uint8Array, b: Uint8Array): boolean }).timingSafeEqual(x, y)
}
const randomId = () => b64u(crypto.getRandomValues(new Uint8Array(12)))
function sixDigits(): string {
  const a = new Uint32Array(1)
  let v: number
  do { crypto.getRandomValues(a); v = a[0] } while (v >= 4_294_000_000)   // 4294 × 10^6: keeps v % 10^6 uniform
  return String(v % 1_000_000).padStart(6, '0')
}
async function hashHex(s: string): Promise<string> {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-256', enc.encode(s)))
  return [...d.slice(0, 12)].map((x) => x.toString(16).padStart(2, '0')).join('')
}
const today = () => new Date().toISOString().slice(0, 10)

let keyCache: { raw: string; key: CryptoKey } | null = null
async function hmacKey(env: Env): Promise<CryptoKey> {
  if (!env.SIGNING_KEY || env.SIGNING_KEY.length < 32) throw new HttpError(503, 'Alert service is not configured')
  if (keyCache?.raw !== env.SIGNING_KEY) {
    keyCache = { raw: env.SIGNING_KEY, key: await crypto.subtle.importKey('raw', enc.encode(env.SIGNING_KEY), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign', 'verify']) }
  }
  return keyCache.key
}
async function mac(env: Env, data: string) { return b64u(await crypto.subtle.sign('HMAC', await hmacKey(env), enc.encode(data))) }
async function seal(env: Env, obj: object) { const p = b64u(enc.encode(JSON.stringify(obj))); return p + '.' + (await mac(env, 'seal:' + p)) }
async function unseal<T>(env: Env, tok: string): Promise<T | null> {
  const parts = tok.split('.')
  if (parts.length !== 2 || !parts[0] || !parts[1] || tok.length > 2000) return null
  try {
    if (!(await crypto.subtle.verify('HMAC', await hmacKey(env), unb64u(parts[1]), enc.encode('seal:' + parts[0])))) return null
    return JSON.parse(new TextDecoder().decode(unb64u(parts[0]))) as T
  } catch (e) {
    if (e instanceof HttpError) throw e
    return null
  }
}

/** Counter in KV (eventually consistent: a speed bump against abuse, not an exact quota). */
async function bump(env: Env, key: string, max: number, ttl = 90_000): Promise<boolean> {
  const n = parseInt((await env.KV.get(key)) ?? '0', 10) || 0
  if (n >= max) return false
  await env.KV.put(key, String(n + 1), { expirationTtl: ttl })
  return true
}

/** Text from the app: one line, length-limited, long digit runs masked, links defanged so a scam URL quoted from an SMS can't be clicked. */
const SAFE_HOSTS = ['cybercrime.gov.in', 'sancharsaathi.gov.in']
function clean(v: unknown, n: number): string {
  let s = String(v ?? '').replace(/[\u0000-\u001f\u007f\u2028\u2029]+/g, ' ').replace(/\s+/g, ' ').trim()
  s = s.replace(/\d{7,}/g, (d) => 'XX' + d.slice(-4))
  s = s.replace(
    /\b(?:https?:\/\/|www\.)\S+|\b[a-z0-9-]{2,}(?:\.[a-z0-9-]{2,})*\.(?:ly|in|com|net|org|xyz|top|info|co|me|link|site|online|app|io|gl|cc|tk|click|live|shop|ru|cn)\b(?:\/\S*)?/gi,
    (m) => (SAFE_HOSTS.includes(m.toLowerCase()) ? m : m.replace(/^http/i, 'hxxp').replace(/\./g, '[.]')),
  )
  return s.length > n ? s.slice(0, n - 1) + '…' : s
}
function list(v: unknown, max: number, n: number): string[] {
  return Array.isArray(v) ? v.slice(0, max).map((x) => clean(x, n)).filter(Boolean) : []
}
const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;')
function fmtTime(ms: number): string {
  return new Intl.DateTimeFormat('en-IN', { timeZone: 'Asia/Kolkata', day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false }).format(new Date(ms))
}

// ---- email -----------------------------------------------------------------------------------------------------------
async function sendMail(env: Env, to: string, subject: string, html: string, text: string): Promise<string> {
  try {
    const r = await env.EMAIL.send({ to, from: { email: env.FROM_EMAIL, name: env.FROM_NAME }, subject, html, text })
    return r?.messageId ?? ''
  } catch (e) {
    const code = String((e as { code?: string })?.code ?? '')
    console.error('email send failed', code || (e as Error)?.message)   // never log the address or the content
    if (code === 'E_RATE_LIMIT_EXCEEDED' || code === 'E_DAILY_LIMIT_EXCEEDED') throw new HttpError(429, 'The email service is busy. Try again later.')
    if (code === 'E_RECIPIENT_SUPPRESSED') throw new HttpError(422, 'Emails to this address are blocked because an earlier one bounced or was marked as spam.')
    if (code === 'E_RECIPIENT_NOT_ALLOWED') throw new HttpError(422, "This address can't receive emails from the alert service.")
    throw new HttpError(502, "Couldn't send the email right now. Try again in a minute.")
  }
}

function shell(inner: string, preheader: string): string {
  return `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MuleHunter Shield</title></head>
<body style="margin:0;background:#f4f7fc;font-family:-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#0f172a">
<div style="display:none;max-height:0;overflow:hidden;opacity:0">${esc(preheader)}</div>
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#f4f7fc;padding:24px 12px"><tr><td align="center">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:560px;background:#ffffff;border:1px solid #e2e8f0;border-radius:14px">
<tr><td style="padding:16px 22px;border-bottom:1px solid #e2e8f0;font-weight:700;font-size:15px;color:#0e7490">MuleHunter Shield</td></tr>
<tr><td style="padding:22px">${inner}</td></tr>
<tr><td style="padding:16px 22px;border-top:1px solid #e2e8f0;font-size:12px;line-height:1.55;color:#64748b">
Sent by the MuleHunter Shield app on your phone, because this address was verified in it. This is not a message from your bank.
We never ask for passwords, PINs, OTPs or card numbers, and we can't freeze or unfreeze accounts.
Need help now? Call 1930 or report at cybercrime.gov.in. Research prototype. Please don't reply.</td></tr>
</table></td></tr></table></body></html>`
}

const FOOT_TEXT = '\n--\nSent by the MuleHunter Shield app on your phone, because this address was verified in it. Not a message from your bank.\n' +
  "We never ask for passwords, PINs, OTPs or card numbers, and we can't freeze or unfreeze accounts.\nNeed help now? Call 1930 or report at cybercrime.gov.in.\n"

function codeEmail(code: string) {
  const html = shell(
    `<p style="margin:0 0 10px;font-size:15px">Your verification code is</p>
<p style="margin:0 0 16px;font-size:32px;letter-spacing:6px;font-weight:700;font-family:ui-monospace,Menlo,Consolas,monospace">${code}</p>
<p style="margin:0;font-size:14px;line-height:1.5;color:#475569">Enter it in the MuleHunter Shield app within 15 minutes to turn on email alerts.
If you didn't ask for this, ignore this email: nothing more will be sent to you.</p>`,
    `Your code is ${code}`,
  )
  const text = `Your MuleHunter Shield verification code is ${code}\n\nEnter it in the app within 15 minutes to turn on email alerts. If you didn't ask for this, ignore this email.\n` + FOOT_TEXT
  return { subject: `${code} is your MuleHunter Shield code`, html, text }
}

type Alert = { sev: string; kind: string; title: string; summary: string; facts: string[]; actions: string[]; when: string }
function alertEmail(a: Alert) {
  const [color, label] = SEV[a.sev]
  const h2 = 'margin:18px 0 8px;font-size:14px;text-transform:uppercase;letter-spacing:.04em;color:#475569'
  const html = shell(
    `<span style="display:inline-block;padding:3px 10px;border-radius:99px;background:${color}1a;color:${color};font-size:12px;font-weight:700">${label}</span>
<h1 style="margin:12px 0 8px;font-size:20px;line-height:1.3">${esc(a.title)}</h1>
<p style="margin:0 0 6px;font-size:15px;line-height:1.55">${esc(a.summary)}</p>
${a.when ? `<p style="margin:0;font-size:12px;color:#64748b">${esc(a.when)} IST</p>` : ''}
${a.facts.length ? `<h2 style="${h2}">What the app saw</h2><ul style="margin:0;padding-left:20px;font-size:14px;line-height:1.5">${a.facts.map((f) => `<li style="margin:0 0 6px">${esc(f)}</li>`).join('')}</ul>` : ''}
${a.actions.length ? `<h2 style="${h2}">What to do now</h2><ol style="margin:0;padding-left:20px;font-size:14px;line-height:1.5">${a.actions.map((f) => `<li style="margin:0 0 6px">${esc(f)}</li>`).join('')}</ol>` : ''}
<p style="margin:18px 0 0;font-size:13px;line-height:1.5;color:#475569">This is a pattern check on messages on your phone, not a finding against you. Open the app to see the details and mark what you know.</p>`,
    a.summary,
  )
  const text = [
    `${label.toUpperCase()}: ${a.title}`, '', a.summary, a.when ? `${a.when} IST` : '',
    a.facts.length ? '\nWhat the app saw:\n' + a.facts.map((f) => `- ${f}`).join('\n') : '',
    a.actions.length ? '\nWhat to do now:\n' + a.actions.map((f, i) => `${i + 1}. ${f}`).join('\n') : '',
    '\nThis is a pattern check on messages on your phone, not a finding against you.', FOOT_TEXT,
  ].join('\n')
  const subject = a.kind === 'TEST' ? 'MuleHunter Shield: test alert' : `${label}: ${a.title}`
  return { subject, html, text }
}

// ---- routes ----------------------------------------------------------------------------------------------------------
type Challenge = { typ: 'ch'; e: string; n: string; x: number; h: string }
type Device = { typ: 'dev'; e: string; d: string; iat: number; x: number }

async function register(env: Env, body: Record<string, unknown>, ip: string) {
  const email = String(body.email ?? '').trim()
  if (email.length > 254 || !EMAIL_RE.test(email)) throw new HttpError(400, "That email address doesn't look right.")
  const eh = await hashHex(email.toLowerCase())
  if (!(await env.LIMIT_REG.limit({ key: eh })).success) throw new HttpError(429, 'A code was just sent. Wait a minute before asking again.')
  if (!(await bump(env, `reg:${eh}:${today()}`, MAX_CODES_PER_EMAIL_DAY))) throw new HttpError(429, 'Too many codes sent to this address today. Try again tomorrow.')
  if (!(await bump(env, `regip:${ip}:${today()}`, MAX_CODES_PER_IP_DAY))) throw new HttpError(429, 'Too many codes requested from this network today.')
  const code = sixDigits(), nonce = randomId(), exp = Date.now() + CODE_TTL_MS
  const challenge = await seal(env, { typ: 'ch', e: email, n: nonce, x: exp, h: await mac(env, `code:${nonce}:${code}`) } satisfies Challenge)
  const m = codeEmail(code)
  await sendMail(env, email, m.subject, m.html, m.text)
  return json({ challenge, expiresIn: CODE_TTL_MS / 1000 })
}

async function verify(env: Env, body: Record<string, unknown>) {
  const ch = await unseal<Challenge>(env, String(body.challenge ?? ''))
  const code = String(body.code ?? '').trim()
  if (!ch || ch.typ !== 'ch') throw new HttpError(400, 'This code request is no longer valid. Ask for a new code.')
  if (Date.now() > ch.x) throw new HttpError(400, 'The code expired. Ask for a new one.')
  if (await env.KV.get('used:' + ch.n)) throw new HttpError(400, 'This code was already used. Ask for a new one.')
  if (!(await bump(env, 'att:' + ch.n, 5, 1200))) throw new HttpError(429, 'Too many wrong codes. Ask for a new one.')
  if (!/^\d{6}$/.test(code) || !same(await mac(env, `code:${ch.n}:${code}`), ch.h)) throw new HttpError(400, 'Wrong code. Check the latest email and try again.')
  await env.KV.put('used:' + ch.n, '1', { expirationTtl: 1200 })
  const now = Date.now()
  const token = await seal(env, { typ: 'dev', e: ch.e, d: randomId(), iat: now, x: now + TOKEN_TTL_MS } satisfies Device)
  return json({ token, email: ch.e })
}

async function device(env: Env, req: Request): Promise<Device> {
  const m = /^Bearer ([A-Za-z0-9_.-]+)$/.exec(req.headers.get('Authorization') ?? '')
  const t = m ? await unseal<Device>(env, m[1]) : null
  if (!t || t.typ !== 'dev' || Date.now() > t.x || (await env.KV.get('rev:' + t.d))) {
    throw new HttpError(401, 'Email alerts are not verified on this phone. Verify your email again in Settings.')
  }
  return t
}

async function alert(env: Env, req: Request, body: Record<string, unknown>) {
  const dev = await device(env, req)
  const kind = String(body.kind ?? ''), sev = String(body.severity ?? '')
  if (!KINDS.has(kind) || !(sev in SEV)) throw new HttpError(400, 'Unknown alert type.')
  const title = clean(body.title, 120)
  if (!title) throw new HttpError(400, 'Missing title.')
  if (!(await env.LIMIT_DEV.limit({ key: dev.d })).success) throw new HttpError(429, 'Too many alerts at once. They will be retried.')
  if (!(await bump(env, `alert:${dev.d}:${today()}`, MAX_ALERTS_PER_DEVICE_DAY))) throw new HttpError(429, 'Daily email limit reached for this phone.')
  const at = Number(body.occurredAt)
  const m = alertEmail({
    sev, kind, title, summary: clean(body.summary, 600), facts: list(body.facts, 6, 300), actions: list(body.actions, 5, 300),
    when: Number.isFinite(at) && at > 1e12 ? fmtTime(at) : '',
  })
  const id = await sendMail(env, dev.e, m.subject, m.html, m.text)
  return json({ id })
}

// ---- explain in simple words (local Qwen on the MuleHunter backend) ---------------------------------------------------------
async function explain(env: Env, body: Record<string, unknown>, ip: string) {
  const base = env.BACKEND_URL?.replace(/\/+$/, '')
  const local = /^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(base ?? '')        // wrangler dev against a local backend
  if (!base || !(base.startsWith('https://') || local) || !env.SHIELD_BACKEND_TOKEN) throw new HttpError(503, 'Simple explanations are not set up on this server.')
  const kind = String(body.kind ?? ''), sev = String(body.severity ?? '')
  if (!(KINDS.has(kind) || kind === 'SIMULATION') || kind === 'TEST' || !(sev in SEV)) throw new HttpError(400, 'Unknown alert type.')
  const title = clean(body.title, 160)
  if (!title) throw new HttpError(400, 'Missing title.')
  if (!(await env.LIMIT_EXPLAIN.limit({ key: ip })).success) throw new HttpError(429, 'Too many explanations at once. Wait a minute.')
  if (!(await bump(env, `explain:${today()}`, MAX_EXPLAIN_DAY))) throw new HttpError(429, 'Daily limit for simple explanations reached. Try tomorrow.')
  const payload = {
    kind, severity: sev, title, summary: clean(body.summary, 600), why: clean(body.why, 600),
    facts: list(body.facts, 8, 300), steps: list(body.steps, 6, 300),
  }
  let r: Response
  try {
    r = await fetch(base + '/api/v1/shield/explain', {
      method: 'POST',
      headers: { 'content-type': 'application/json', authorization: `Bearer ${env.SHIELD_BACKEND_TOKEN}` },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(110_000),
    })
  } catch {
    throw new HttpError(503, 'The explanation model is not reachable right now.')
  }
  if (r.status === 422) throw new HttpError(422, "The model's answer didn't pass the safety checks, so the app's own explanation is shown.")
  if (!r.ok) throw new HttpError(503, r.status === 503 ? 'The local explanation model is not running right now.' : 'The explanation server is not available right now.')
  const j = (await r.json().catch(() => ({}))) as Record<string, unknown>
  const summary = clean(j.summary, 700), first = clean(j.first_step, 240)
  if (!summary || !first) throw new HttpError(502, 'Unexpected answer from the explanation server.')
  return json({ summary, first_step: first, model: clean(j.model, 60), checked: list(j.checked, 8, 60) })
}

async function unregister(env: Env, req: Request) {
  try {
    const dev = await device(env, req)
    await env.KV.put('rev:' + dev.d, '1', { expirationTtl: 400 * 86_400 })
  } catch (e) {
    if (!(e instanceof HttpError) || e.status !== 401) throw e
  }
  return json({ ok: true })
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url)
    try {
      if (req.method === 'GET' && url.pathname === '/v1/health') return json({ ok: true, service: 'mulehunter-shield' })
      if (req.method !== 'POST') return json({ error: 'Not found' }, 404)
      if (!env.APP_KEY || !same(req.headers.get('X-App-Key') ?? '', env.APP_KEY)) return json({ error: 'Unknown client.' }, 403)
      const ip = req.headers.get('CF-Connecting-IP') ?? 'unknown'
      if (!(await env.LIMIT_IP.limit({ key: ip })).success) return json({ error: 'Too many requests. Wait a minute.' }, 429)
      const raw = await req.text()
      if (raw.length > MAX_BODY) return json({ error: 'Request too large.' }, 413)
      let body: Record<string, unknown> = {}
      try { body = raw ? (JSON.parse(raw) as Record<string, unknown>) : {} } catch { return json({ error: 'Invalid JSON.' }, 400) }
      if (typeof body !== 'object' || body === null || Array.isArray(body)) return json({ error: 'Invalid JSON.' }, 400)
      switch (url.pathname) {
        case '/v1/register': return await register(env, body, ip)
        case '/v1/verify': return await verify(env, body)
        case '/v1/alert': return await alert(env, req, body)
        case '/v1/unregister': return await unregister(env, req)
        case '/v1/explain': return await explain(env, body, ip)
        default: return json({ error: 'Not found' }, 404)
      }
    } catch (e) {
      if (e instanceof HttpError) return json({ error: e.message }, e.status)
      console.error('shield error', (e as Error)?.message)
      return json({ error: 'Server error.' }, 500)
    }
  },
}
