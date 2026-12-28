package xyz.mulegraph.shield.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONArray
import xyz.mulegraph.shield.core.ActionLog
import xyz.mulegraph.shield.core.CaseFile
import xyz.mulegraph.shield.core.Decision
import xyz.mulegraph.shield.core.Demo
import xyz.mulegraph.shield.core.Detector
import xyz.mulegraph.shield.core.Dispute
import xyz.mulegraph.shield.core.DisputeReason
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.Items
import xyz.mulegraph.shield.core.KnowReason
import xyz.mulegraph.shield.core.Known
import xyz.mulegraph.shield.core.Links
import xyz.mulegraph.shield.core.LocSample
import xyz.mulegraph.shield.core.Plain
import xyz.mulegraph.shield.core.PlainText
import xyz.mulegraph.shield.core.Plan
import xyz.mulegraph.shield.core.Profile
import xyz.mulegraph.shield.core.ReviewCase
import xyz.mulegraph.shield.core.ReviewEvent
import xyz.mulegraph.shield.core.Severity
import xyz.mulegraph.shield.core.SimRun
import xyz.mulegraph.shield.core.Simulator
import xyz.mulegraph.shield.core.SmsParser
import xyz.mulegraph.shield.core.Stage
import xyz.mulegraph.shield.core.WhatIf
import xyz.mulegraph.shield.ui.isDemo
import xyz.mulegraph.shield.device.ContactsIndex
import xyz.mulegraph.shield.device.Inbox
import xyz.mulegraph.shield.device.LocationProbe
import xyz.mulegraph.shield.device.Notifier
import xyz.mulegraph.shield.net.ShieldApi
import xyz.mulegraph.shield.repo
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Single source of truth: the encrypted vault, the detector run over it, and the alerts that follow from new indicators. */
class Repo(private val app: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val file = File(app.filesDir, "vault.bin")
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state
    private val _demo = MutableStateFlow<String?>(null)
    /** Id of the demo story being played, if any. */
    val demoRunning: StateFlow<String?> = _demo

    /** Runs a user action on the app's scope, so leaving the screen doesn't cancel it halfway. */
    fun launch(block: suspend Repo.() -> Unit) { scope.launch { runCatching { block() } } }

    init {
        scope.launch {
            val s = runCatching { Vault.read(file)?.let { Store.decode(String(it)) } }.getOrNull() ?: AppState()
            mutex.withLock { _state.value = recompute(s.copy(loaded = true)) }
            loaded.complete(Unit)
        }
    }

    suspend fun awaitLoaded() = loaded.await()

    private fun recompute(s: AppState): AppState {
        val contacts = if (s.profile.useContacts) ContactsIndex.load(app) else ContactsIndex.Snapshot(emptySet(), emptyList())
        val inds = Detector.run(
            Detector.Input(
                s.profile, s.txns, s.msgs, s.sec, if (s.profile.useLocation) s.locs else s.locs.filter { it.demo },
                contacts.phones, contacts.names, s.confirmedSec, System.currentTimeMillis(),
                stopped = s.plan?.what?.stop.orEmpty(), planAt = s.plan?.t ?: Long.MAX_VALUE,
            ),
        )
        val ids = inds.map { it.id }.toSet()
        return s.copy(indicators = inds, exposure = Detector.exposure(inds, s.dismissed), plain = s.plain.filterKeys { it in ids })
    }

    /** Apply a change, re-run the detector, save, then notify/email each indicator that is new (once). */
    private suspend fun update(notifyOlderThan: Long = 48 * Detector.H, f: (AppState) -> AppState) {
        awaitLoaded()
        val fresh: List<Indicator>
        mutex.withLock {
            val next = recompute(f(_state.value))
            val newOnes = next.indicators.filter { it.id !in next.alerted && it.id !in next.dismissed }
            val saved = next.copy(alerted = next.alerted + newOnes.map { it.id })
            _state.value = saved
            Vault.write(file, Store.encode(saved).toByteArray())
            fresh = newOnes.filter { System.currentTimeMillis() - it.t <= notifyOlderThan }   // importing old SMS should not ring the phone
        }
        fresh.forEach(::alert)
    }

    private fun alert(ind: Indicator) {
        if (ind.severity == Severity.LOW) return
        Notifier.show(app, ind)
        val p = _state.value.profile
        if (p.emailToken.isNotBlank() && ((ind.severity == Severity.HIGH && p.emailHigh) || (ind.severity == Severity.MEDIUM && p.emailMedium))) {
            AlertWorker.enqueue(app, ind.id, ShieldApi.alertPayload(ind))
        }
    }

    // ---- input ------------------------------------------------------------------------------------------------------
    suspend fun ingestSms(sender: String, body: String, t: Long, demo: Boolean = false) {
        awaitLoaded()
        val profile = _state.value.profile
        val p = SmsParser.parse(sender, body, t, profile, demo)
        val loc = if (!demo && profile.useLocation && (p.txn != null || p.sec != null)) LocationProbe.sample(app) else null
        if (!keep(p)) return
        update { s ->
            if (s.msgs.any { it.id == p.msg.id }) s else s.copy(
                msgs = s.msgs + p.msg,
                txns = s.txns + listOfNotNull(p.txn),
                sec = s.sec + listOfNotNull(p.sec),
                locs = if (loc != null && s.locs.none { it.t == loc.t }) (s.locs + loc).takeLast(500) else s.locs,
            )
        }
    }

    /** Only bank messages and messages that look like scams are kept; ordinary personal SMS are never stored. */
    private fun keep(p: SmsParser.Parsed) = p.txn != null || p.sec != null || p.msg.kinds.any { it != xyz.mulegraph.shield.core.MsgKind.OTHER }

    /** Reads the last [days] days of SMS already on the phone. Old findings are listed but don't trigger notifications. */
    suspend fun importInbox(days: Int = 30): Int {
        awaitLoaded()
        val profile = _state.value.profile
        val parsed = Inbox.read(app, days).map { SmsParser.parse(it.sender, it.body, it.t, profile) }.filter(::keep)
        update { s ->
            val have = s.msgs.map { it.id }.toHashSet()
            val add = parsed.filter { it.msg.id !in have }
            s.copy(msgs = s.msgs + add.map { it.msg }, txns = s.txns + add.mapNotNull { it.txn }, sec = s.sec + add.mapNotNull { it.sec }, lastImport = System.currentTimeMillis())
        }
        return parsed.count { it.txn != null }
    }

    /** Plays a demo story: messages are timestamped as if they arrived over the story's minutes, ending now, one every [stepMs]. */
    suspend fun playDemo(sc: Demo.Scenario, stepMs: Long = 2_500) {
        awaitLoaded()
        if (_demo.value != null) return
        _demo.value = sc.id
        try { play(sc, stepMs) } finally { _demo.value = null }
    }

    private suspend fun play(sc: Demo.Scenario, stepMs: Long) {
        if (!sc.continues) clearDemo()   // each story starts clean, so two stories don't merge into one bigger pattern
        if (sc.id == "normal") update { s -> s.copy(profile = s.profile.copy(trusted = s.profile.trusted + Demo.PROFILE.trusted)) }   // the employer and landlord are "people you know"
        val base = System.currentTimeMillis() - (sc.sms.maxOf { it.atMin }) * 60_000L
        if (sc.needsLocation) {   // the story needs "your phone was in Mumbai"; it is labelled as a demo location everywhere it appears
            update { s -> s.copy(locs = s.locs + LocSample(base + 10 * 60_000L, Demo.HOME_LAT, Demo.HOME_LON, demo = true)) }
        }
        for ((i, m) in sc.sms.withIndex()) {
            if (i > 0) delay(stepMs)
            val t = base + m.atMin * 60_000L
            ingestSms(m.sender, Demo.fill(m.body, t), t, demo = true)
        }
    }

    /** Forget the messages Shield has read (not the SMS inbox), the alerts built from them and the recovery records about them. Profile and email stay. */
    suspend fun clearHistory() = update { s ->
        s.copy(
            txns = emptyList(), msgs = emptyList(), sec = emptyList(), locs = emptyList(), dismissed = emptySet(), confirmedSec = emptySet(),
            plan = null, log = emptyList(), disputes = emptyList(), review = null, runs = emptyList(), plain = emptyMap(),
        )
    }

    suspend fun clearDemo() = update { s ->
        val demoMsgs = s.msgs.filter { it.demo }.map { it.id }.toSet()
        val demoKnown = s.known.filter { it.demo }.map { it.partyId }.toSet()
        s.copy(
            msgs = s.msgs.filterNot { it.demo }, txns = s.txns.filterNot { it.demo }, sec = s.sec.filterNot { it.msgId in demoMsgs }, locs = s.locs.filterNot { it.demo },
            profile = s.profile.copy(trusted = s.profile.trusted - Demo.PROFILE.trusted - demoKnown),
            plan = s.plan?.takeUnless { it.demo }, log = s.log.filterNot { it.demo }, disputes = s.disputes.filterNot { it.demo },
            known = s.known.filterNot { it.demo }, review = s.review?.takeUnless { it.demo }, runs = s.runs.filterNot { it.demo },
        )
    }

    // ---- user decisions ---------------------------------------------------------------------------------------------
    suspend fun editProfile(f: (Profile) -> Profile) = update { it.copy(profile = f(it.profile)) }
    suspend fun useDemoProfile() = editProfile { it.copy(accounts = (it.accounts + Demo.PROFILE.accounts).distinct(), upiIds = (it.upiIds + Demo.PROFILE.upiIds).distinct()) }
    suspend fun finishOnboarding(import: Boolean) {
        editProfile { it.copy(onboarded = true) }
        if (import && xyz.mulegraph.shield.device.Perms.any(app, xyz.mulegraph.shield.device.Perms.SMS)) importInbox(30)
    }
    suspend fun dismiss(id: String) = update { it.copy(dismissed = it.dismissed + id) }
    suspend fun reopen(id: String) = update { it.copy(dismissed = it.dismissed - id) }
    suspend fun trust(partyId: String) = update { it.copy(profile = it.profile.copy(trusted = it.profile.trusted + partyId)) }
    suspend fun untrust(partyId: String) = update { it.copy(profile = it.profile.copy(trusted = it.profile.trusted - partyId)) }
    suspend fun confirmSecurity(secId: String) = update { it.copy(confirmedSec = it.confirmedSec + secId) }
    suspend fun refresh() { ContactsIndex.invalidate(); update { it } }

    // ---- escape simulator and recovery (records only: nothing here changes a message or a transaction) ----------------
    /** Records made while every open alert is demo data are labelled demo, so "Clear demo data" removes them too. */
    private fun AppState.demoNow() = exposure.open.isNotEmpty() && exposure.open.all { isDemo(it) }

    private fun AppState.withCase(now: Long): AppState = if (review != null) this else
        copy(review = ReviewCase(CaseFile.newRef(now, txns.lastOrNull()?.id ?: "case"), now, demo = demoNow()))

    /**
     * "I know them", with the reason (family, work, gig work, shared phone...). The app stops treating them as a stranger and takes them off
     * the plan's stop list, so money with them no longer raises a stop-list alert. Past checklist entries about them stay in the log.
     */
    suspend fun trustWith(partyId: String, reason: KnowReason, note: String) = update { s ->
        s.copy(
            profile = s.profile.copy(trusted = s.profile.trusted + partyId),
            known = s.known + Known(partyId, System.currentTimeMillis(), reason, note.trim(), s.demoNow()),
            plan = s.plan?.let { p -> p.copy(what = p.what.copy(stop = p.what.stop - partyId)) },
        )
    }

    /** Saves the simulator's selection as the plan (it drives the checklist and monitoring) and records the comparison for the audit trail. */
    suspend fun savePlan(what: WhatIf, res: Simulator.Result) = update { s ->
        val now = System.currentTimeMillis()
        val demo = s.demoNow()
        val run = SimRun(now, Simulator.ENGINE, what, res.baseline, res.scenario, res.levelBefore, res.levelAfter, demo)
        val next = s.copy(plan = Plan(now, what, demo), runs = (s.runs + run).takeLast(20))
        if (what.review) next.withCase(now) else next
    }

    suspend fun clearPlan() = update { it.copy(plan = null) }

    /** Ticks or unticks a checklist step. The log is append-only and goes into the case file. */
    suspend fun tick(item: String, done: Boolean, note: String = "") = update { s ->
        val now = System.currentTimeMillis()
        val next = s.copy(log = s.log + ActionLog(now, item, done, note.trim(), s.demoNow()))
        if (item == Items.REVIEW && done) next.withCase(now).let { c -> c.copy(review = c.review!!.copy(events = c.review.events + ReviewEvent(now, Stage.SUBMITTED, note.trim()))) } else next
    }

    suspend fun addDispute(txnId: String, reason: DisputeReason, note: String) = update { s ->
        val now = System.currentTimeMillis()
        val txn = s.txns.firstOrNull { it.id == txnId } ?: return@update s
        s.copy(disputes = s.disputes + Dispute(CaseFile.sha256("$txnId|$now").take(12), txnId, now, reason, note.trim(), demo = txn.demo))
    }

    suspend fun withdrawDispute(id: String) = update { s ->
        s.copy(disputes = s.disputes.map { if (it.id == id && it.active) it.copy(withdrawnAt = System.currentTimeMillis()) else it })
    }

    /** Opens the review case (scenario D) so the case file gets a reference, without recording any stage. */
    suspend fun openCase() = update { it.withCase(System.currentTimeMillis()) }

    /** Records a review stage the user reports (bank acknowledged, decision). The app never sets these by itself. */
    suspend fun recordStage(stage: Stage, note: String, decision: Decision? = null) = update { s ->
        val now = System.currentTimeMillis()
        val c = s.withCase(now)
        c.copy(review = c.review!!.copy(events = c.review.events + ReviewEvent(now, stage, note.trim(), decision)))
    }

    /**
     * "Explain in simple words": sends the alert, with names replaced by placeholders, to the local Qwen model through the Shield Worker.
     * The backend checks the answer against the alert; the checked answer is cached for this exact alert text.
     */
    suspend fun explain(ind: Indicator): PlainText {
        awaitLoaded()
        val s = _state.value
        val req = Plain.request(ind, s.txns, s.msgs, Links.ownIds(s.profile))
        s.plain[ind.id]?.takeIf { it.hash == req.hash }?.let { return it }
        val body = JSONObject()
        req.fields.forEach { (k, v) -> body.put(k, if (v is List<*>) JSONArray(v) else v) }
        val j = ShieldApi.explain(body)
        val out = PlainText(req.hash, System.currentTimeMillis(), Plain.restore(j.getString("summary"), req.names), Plain.restore(j.getString("first_step"), req.names), j.optString("model"))
        update { it.copy(plain = it.plain + (ind.id to out)) }
        return out
    }

    suspend fun wipe() {
        awaitLoaded()
        val token = _state.value.profile.emailToken
        if (token.isNotBlank()) ShieldApi.unregister(token)
        mutex.withLock {
            Vault.wipe(file)
            _state.value = recompute(AppState(loaded = true))
        }
    }

    // ---- email ------------------------------------------------------------------------------------------------------
    suspend fun setEmailVerified(email: String, token: String) = update { it.copy(profile = it.profile.copy(email = email, emailToken = token)) }

    suspend fun emailIndicator(ind: Indicator) { AlertWorker.enqueue(app, ind.id + "#" + System.currentTimeMillis(), ShieldApi.alertPayload(ind)) }
    suspend fun emailTest() { AlertWorker.enqueue(app, "test#" + System.currentTimeMillis(), ShieldApi.testPayload()) }

    suspend fun logEmail(indicatorId: String, ok: Boolean, detail: String) {
        awaitLoaded()
        mutex.withLock {
            val s = _state.value.copy(emailLog = (_state.value.emailLog + EmailLog(System.currentTimeMillis(), indicatorId, ok, detail)).takeLast(30))
            _state.value = s
            Vault.write(file, Store.encode(s).toByteArray())
        }
    }
}

/** Sends one alert email through the Worker, retrying on network errors and rate limits. */
class AlertWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val repo = applicationContext.repo
        repo.awaitLoaded()
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val token = repo.state.value.profile.emailToken
        if (token.isBlank()) { repo.logEmail(id, false, "email not verified"); return Result.failure() }
        val payload = JSONObject(inputData.getString(KEY_PAYLOAD) ?: return Result.failure())
        return try {
            ShieldApi.alert(token, payload)
            repo.logEmail(id, true, "sent to " + xyz.mulegraph.shield.core.Fmt.maskEmail(repo.state.value.profile.email))
            Result.success()
        } catch (e: ShieldApi.ApiError) {
            if ((e.code == 429 || e.code >= 500 || e.code == 0) && runAttemptCount < 4) Result.retry()
            else { repo.logEmail(id, false, e.message ?: "HTTP ${e.code}"); Result.failure() }
        } catch (e: IOException) {
            if (runAttemptCount < 5) Result.retry() else { repo.logEmail(id, false, "network: ${e.message}"); Result.failure() }
        }
    }

    companion object {
        private const val KEY_ID = "id"
        private const val KEY_PAYLOAD = "payload"

        fun enqueue(ctx: Context, id: String, payload: JSONObject) {
            val req = OneTimeWorkRequestBuilder<AlertWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(KEY_ID to id, KEY_PAYLOAD to payload.toString()))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("alert-$id", ExistingWorkPolicy.KEEP, req)
        }
    }
}
