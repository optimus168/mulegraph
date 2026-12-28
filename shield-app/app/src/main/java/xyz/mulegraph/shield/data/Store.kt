package xyz.mulegraph.shield.data

import org.json.JSONArray
import org.json.JSONObject
import xyz.mulegraph.shield.core.ActionLog
import xyz.mulegraph.shield.core.BankAccount
import xyz.mulegraph.shield.core.Channel
import xyz.mulegraph.shield.core.Decision
import xyz.mulegraph.shield.core.Dir
import xyz.mulegraph.shield.core.Dispute
import xyz.mulegraph.shield.core.DisputeReason
import xyz.mulegraph.shield.core.Exposure
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.KnowReason
import xyz.mulegraph.shield.core.Known
import xyz.mulegraph.shield.core.Level
import xyz.mulegraph.shield.core.LocSample
import xyz.mulegraph.shield.core.Msg
import xyz.mulegraph.shield.core.MsgKind
import xyz.mulegraph.shield.core.Party
import xyz.mulegraph.shield.core.PartyKind
import xyz.mulegraph.shield.core.Plan
import xyz.mulegraph.shield.core.PlainText
import xyz.mulegraph.shield.core.Profile
import xyz.mulegraph.shield.core.ReviewCase
import xyz.mulegraph.shield.core.ReviewEvent
import xyz.mulegraph.shield.core.SecEvent
import xyz.mulegraph.shield.core.SecKind
import xyz.mulegraph.shield.core.SimRun
import xyz.mulegraph.shield.core.Simulator
import xyz.mulegraph.shield.core.Source
import xyz.mulegraph.shield.core.Stage
import xyz.mulegraph.shield.core.Txn
import xyz.mulegraph.shield.core.WhatIf

data class EmailLog(val t: Long, val indicatorId: String, val ok: Boolean, val detail: String)

data class AppState(
    val loaded: Boolean = false,
    val profile: Profile = Profile(),
    val txns: List<Txn> = emptyList(),
    val msgs: List<Msg> = emptyList(),
    val sec: List<SecEvent> = emptyList(),
    val locs: List<LocSample> = emptyList(),
    /** Indicators the user marked as handled. Their evidence stays; they just stop counting. */
    val dismissed: Set<String> = emptySet(),
    /** Bank security notices the user confirmed with "This was me". */
    val confirmedSec: Set<String> = emptySet(),
    /** Indicators already notified/emailed, so each alert goes out once. */
    val alerted: Set<String> = emptySet(),
    val emailLog: List<EmailLog> = emptyList(),
    val lastImport: Long = 0,
    // escape simulator and recovery: what the user plans and reports, kept apart from the evidence above
    val plan: Plan? = null,
    val log: List<ActionLog> = emptyList(),
    val disputes: List<Dispute> = emptyList(),
    val known: List<Known> = emptyList(),
    val review: ReviewCase? = null,
    val runs: List<SimRun> = emptyList(),
    /** Plain-language explanations from the local model, by alert id. */
    val plain: Map<String, PlainText> = emptyMap(),
    // derived on every change, never stored
    val indicators: List<Indicator> = emptyList(),
    val exposure: Exposure = Exposure(Level.LOW, 0, emptyList(), emptyList()),
)

/** JSON encoding of [AppState] for the encrypted vault (org.json: no reflection, nothing to keep in R8 rules). */
object Store {
    private fun JSONObject.s(k: String): String? = if (isNull(k)) null else optString(k)
    private fun JSONObject.d(k: String): Double? = if (isNull(k)) null else optDouble(k)
    private fun <T> arr(xs: Collection<T>, f: (T) -> Any): JSONArray = JSONArray().apply { xs.forEach { put(f(it)) } }
    private fun <T> JSONObject.list(k: String, f: (JSONObject) -> T): List<T> = optJSONArray(k)?.let { a -> (0 until a.length()).map { f(a.getJSONObject(it)) } } ?: emptyList()
    private fun JSONObject.strings(k: String): List<String> = optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    private fun party(p: Party) = JSONObject().put("id", p.id).put("label", p.label).put("kind", p.kind.name).put("phone", p.phone ?: JSONObject.NULL)
    private fun party(j: JSONObject) = Party(j.getString("id"), j.getString("label"), PartyKind.valueOf(j.getString("kind")), j.s("phone"))

    private fun profile(p: Profile) = JSONObject()
        .put("name", p.name).put("email", p.email).put("emailToken", p.emailToken)
        .put("accounts", arr(p.accounts) { JSONObject().put("bank", it.bank).put("last4", it.last4) })
        .put("upiIds", JSONArray(p.upiIds)).put("trusted", JSONArray(p.trusted.toList())).put("bankSenders", JSONArray(p.bankSenders))
        .put("emailHigh", p.emailHigh).put("emailMedium", p.emailMedium).put("useContacts", p.useContacts).put("useLocation", p.useLocation).put("onboarded", p.onboarded)

    private fun profile(j: JSONObject) = Profile(
        name = j.optString("name"), email = j.optString("email"), emailToken = j.optString("emailToken"),
        accounts = j.list("accounts") { BankAccount(it.getString("bank"), it.getString("last4")) },
        upiIds = j.strings("upiIds"), trusted = j.strings("trusted").toSet(),
        bankSenders = if (j.has("bankSenders")) j.strings("bankSenders") else Profile().bankSenders,
        emailHigh = j.optBoolean("emailHigh", true), emailMedium = j.optBoolean("emailMedium", false),
        useContacts = j.optBoolean("useContacts", true), useLocation = j.optBoolean("useLocation", true), onboarded = j.optBoolean("onboarded", false),
    )

    private fun txn(t: Txn) = JSONObject().put("id", t.id).put("t", t.t).put("dir", t.dir.name).put("amount", t.amount).put("acc", t.accountLast4 ?: JSONObject.NULL)
        .put("party", t.party?.let(::party) ?: JSONObject.NULL).put("channel", t.channel.name).put("balance", t.balance ?: JSONObject.NULL)
        .put("place", t.place ?: JSONObject.NULL).put("ref", t.ref ?: JSONObject.NULL).put("sender", t.sender).put("source", t.source.name)
        .put("msgId", t.msgId).put("demo", t.demo)

    private fun txn(j: JSONObject) = Txn(
        j.getString("id"), j.getLong("t"), Dir.valueOf(j.getString("dir")), j.getDouble("amount"), j.s("acc"),
        j.optJSONObject("party")?.let(::party), Channel.valueOf(j.getString("channel")), j.d("balance"), j.s("place"), j.s("ref"),
        j.getString("sender"), Source.valueOf(j.getString("source")), j.getString("msgId"), j.optBoolean("demo"),
    )

    private fun msg(m: Msg) = JSONObject().put("id", m.id).put("t", m.t).put("sender", m.sender).put("body", m.body).put("fromBank", m.fromBank)
        .put("kinds", JSONArray(m.kinds.map { it.name })).put("demo", m.demo).put("mentions", JSONArray(m.mentions))

    private fun msg(j: JSONObject) = Msg(
        j.getString("id"), j.getLong("t"), j.getString("sender"), j.getString("body"), j.getBoolean("fromBank"),
        j.strings("kinds").map { MsgKind.valueOf(it) }.toSet(), j.optBoolean("demo"), j.strings("mentions"),
    )

    private fun sec(s: SecEvent) = JSONObject().put("id", s.id).put("t", s.t).put("kind", s.kind.name).put("text", s.text).put("msgId", s.msgId)
    private fun sec(j: JSONObject) = SecEvent(j.getString("id"), j.getLong("t"), SecKind.valueOf(j.getString("kind")), j.getString("text"), j.getString("msgId"))

    private fun loc(l: LocSample) = JSONObject().put("t", l.t).put("lat", l.lat).put("lon", l.lon).put("demo", l.demo)
    private fun loc(j: JSONObject) = LocSample(j.getLong("t"), j.getDouble("lat"), j.getDouble("lon"), j.optBoolean("demo"))

    // ---- escape simulator and recovery records ----------------------------------------------------------------------
    private inline fun <reified E : Enum<E>> enumOr(v: String?): E? = runCatching { enumValueOf<E>(v ?: "") }.getOrNull()
    private fun <T> JSONObject.listOrSkip(k: String, f: (JSONObject) -> T?): List<T> =
        optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { runCatching { f(a.getJSONObject(it)) }.getOrNull() } } ?: emptyList()

    private fun what(w: WhatIf) = JSONObject().put("stop", JSONArray(w.stop.toList())).put("secure", w.secure).put("dispute", JSONArray(w.dispute.toList())).put("review", w.review)
    private fun what(j: JSONObject?) = if (j == null) WhatIf() else WhatIf(j.strings("stop").toSet(), j.optBoolean("secure"), j.strings("dispute").toSet(), j.optBoolean("review"))

    private fun metrics(m: Simulator.Metrics) = JSONObject().put("contacts", m.contacts).put("paths", m.paths).put("access", m.access).put("unraised", m.unraised)
        .put("historyTxns", m.historyTxns).put("historyAmount", m.historyAmount).put("openAlerts", m.openAlerts).put("decided", m.decided)
    private fun metrics(j: JSONObject) = Simulator.Metrics(j.getInt("contacts"), j.getInt("paths"), j.getInt("access"), j.getInt("unraised"),
        j.getInt("historyTxns"), j.getDouble("historyAmount"), j.getInt("openAlerts"), j.optBoolean("decided"))

    private fun putRecovery(o: JSONObject, s: AppState): JSONObject = o
        .put("plan", s.plan?.let { JSONObject().put("t", it.t).put("what", what(it.what)).put("demo", it.demo) } ?: JSONObject.NULL)
        .put("log", arr(s.log) { JSONObject().put("t", it.t).put("item", it.item).put("done", it.done).put("note", it.note).put("demo", it.demo) })
        .put("disputes", arr(s.disputes) {
            JSONObject().put("id", it.id).put("txnId", it.txnId).put("t", it.t).put("reason", it.reason.name).put("note", it.note)
                .put("withdrawnAt", it.withdrawnAt ?: JSONObject.NULL).put("demo", it.demo)
        })
        .put("known", arr(s.known) { JSONObject().put("partyId", it.partyId).put("t", it.t).put("reason", it.reason.name).put("note", it.note).put("demo", it.demo) })
        .put("review", s.review?.let { r ->
            JSONObject().put("ref", r.ref).put("created", r.created).put("demo", r.demo).put("events", arr(r.events) {
                JSONObject().put("t", it.t).put("stage", it.stage.name).put("note", it.note).put("decision", it.decision?.name ?: JSONObject.NULL)
            })
        } ?: JSONObject.NULL)
        .put("runs", arr(s.runs) {
            JSONObject().put("t", it.t).put("engine", it.engine).put("what", what(it.what)).put("before", metrics(it.before)).put("after", metrics(it.after))
                .put("levelBefore", it.levelBefore.name).put("levelAfter", it.levelAfter.name).put("demo", it.demo)
        })
        .put("plain", JSONObject().apply {
            s.plain.forEach { (k, v) -> put(k, JSONObject().put("hash", v.hash).put("t", v.t).put("summary", v.summary).put("firstStep", v.firstStep).put("model", v.model)) }
        })

    private fun readRecovery(j: JSONObject, s: AppState): AppState = s.copy(
        plan = j.optJSONObject("plan")?.let { Plan(it.getLong("t"), what(it.optJSONObject("what")), it.optBoolean("demo")) },
        log = j.listOrSkip("log") { ActionLog(it.getLong("t"), it.getString("item"), it.getBoolean("done"), it.optString("note"), it.optBoolean("demo")) },
        disputes = j.listOrSkip("disputes") {
            val r = enumOr<DisputeReason>(it.optString("reason")) ?: return@listOrSkip null
            Dispute(it.getString("id"), it.getString("txnId"), it.getLong("t"), r, it.optString("note"),
                if (it.isNull("withdrawnAt")) null else it.getLong("withdrawnAt"), it.optBoolean("demo"))
        },
        known = j.listOrSkip("known") {
            val r = enumOr<KnowReason>(it.optString("reason")) ?: return@listOrSkip null
            Known(it.getString("partyId"), it.getLong("t"), r, it.optString("note"), it.optBoolean("demo"))
        },
        review = j.optJSONObject("review")?.let { r ->
            ReviewCase(r.getString("ref"), r.getLong("created"), r.listOrSkip("events") {
                val st = enumOr<Stage>(it.optString("stage")) ?: return@listOrSkip null
                ReviewEvent(it.getLong("t"), st, it.optString("note"), if (it.isNull("decision")) null else enumOr<Decision>(it.optString("decision")))
            }, r.optBoolean("demo"))
        },
        runs = j.listOrSkip("runs") {
            SimRun(it.getLong("t"), it.getString("engine"), what(it.optJSONObject("what")), metrics(it.getJSONObject("before")), metrics(it.getJSONObject("after")),
                enumOr<Level>(it.optString("levelBefore")) ?: Level.LOW, enumOr<Level>(it.optString("levelAfter")) ?: Level.LOW, it.optBoolean("demo"))
        },
        plain = j.optJSONObject("plain")?.let { o ->
            o.keys().asSequence().mapNotNull { k ->
                runCatching { o.getJSONObject(k).let { k to PlainText(it.getString("hash"), it.getLong("t"), it.getString("summary"), it.getString("firstStep"), it.getString("model")) } }.getOrNull()
            }.toMap()
        } ?: emptyMap(),
    )

    fun encode(s: AppState): String = putRecovery(JSONObject(), s)
        .put("v", 2).put("profile", profile(s.profile))
        .put("txns", arr(s.txns, ::txn)).put("msgs", arr(s.msgs, ::msg)).put("sec", arr(s.sec, ::sec)).put("locs", arr(s.locs, ::loc))
        .put("dismissed", JSONArray(s.dismissed.toList())).put("confirmedSec", JSONArray(s.confirmedSec.toList())).put("alerted", JSONArray(s.alerted.toList()))
        .put("emailLog", arr(s.emailLog) { JSONObject().put("t", it.t).put("id", it.indicatorId).put("ok", it.ok).put("detail", it.detail) })
        .put("lastImport", s.lastImport)
        .toString()

    fun decode(text: String): AppState {
        val j = JSONObject(text)
        return readRecovery(j, AppState(
            profile = j.optJSONObject("profile")?.let(::profile) ?: Profile(),
            txns = j.list("txns", ::txn), msgs = j.list("msgs", ::msg), sec = j.list("sec", ::sec), locs = j.list("locs", ::loc),
            dismissed = j.strings("dismissed").toSet(), confirmedSec = j.strings("confirmedSec").toSet(), alerted = j.strings("alerted").toSet(),
            emailLog = j.list("emailLog") { EmailLog(it.getLong("t"), it.getString("id"), it.getBoolean("ok"), it.getString("detail")) },
            lastImport = j.optLong("lastImport"),
        ))
    }
}
