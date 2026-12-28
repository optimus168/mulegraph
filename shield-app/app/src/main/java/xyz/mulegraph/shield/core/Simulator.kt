package xyz.mulegraph.shield.core

/**
 * The Mule Network Escape Simulator. Compares "today" (the baseline: what you have already reported) with "if you also do these things"
 * (the scenario), for future exposure only. History never changes: every flagged transaction stays flagged in every scenario.
 *
 * Deterministic and explainable: the same inputs give the same result, every change names the action and the assumption behind it,
 * and the inputs are only read. It projects indicators under stated assumptions; it never says an account is cleared or safe.
 */
object Simulator {
    const val ENGINE = "escape-sim/1"

    enum class Act(val letter: String, val title: String) {
        STOP("A", "Stop future transfers to flagged contacts"),
        SECURE("B", "Secure account access"),
        DISPUTE("C", "Dispute transactions you don't recognise"),
        REVIEW("D", "Ask your bank to review"),
    }

    data class Input(
        /** Open alerts (not marked handled). */
        val open: List<Indicator>,
        val txns: List<Txn>,
        val msgs: List<Msg>,
        /** The user's own UPI IDs as "vpa:x": never treated as contacts. */
        val own: Set<String> = emptySet(),
        /** Already recorded: contacts ticked as blocked, access ticked as secured, active disputes, review request sent. */
        val done: WhatIf = WhatIf(),
        /** A bank decision is recorded in the review tracker. */
        val decided: Boolean = false,
    )

    data class Metrics(
        /** Flagged contacts you could still pay, or pass money on for. */
        val contacts: Int,
        /** Receive-and-forward paths that could happen again. */
        val paths: Int,
        /** Account-access alerts not yet secured. */
        val access: Int,
        /** Flagged bank transactions not yet raised with the bank. */
        val unraised: Int,
        /** History: flagged bank transactions and their total. Identical in every scenario. */
        val historyTxns: Int,
        val historyAmount: Double,
        /** History: open alerts. A simulation never closes an alert. */
        val openAlerts: Int,
        /** Only the bank decides; a simulation never records a decision. */
        val decided: Boolean,
    )

    data class Contact(val id: String, val label: String, val roles: Set<Links.Role>, val severity: Severity, val alerts: List<String>)

    /** One traceable change: which action changed what, under which assumption (index into [ASSUMPTIONS]), and which fact stays. */
    data class Change(
        val act: Act, val area: String, val item: String, val before: String, val after: String,
        val because: String, val assumption: Int, val stillTrue: String,
    )

    enum class Status(val label: String) { MAY_REDUCE("May reduce"), PARTLY("Partly covered"), REMAINS("Remains") }

    data class Outcome(val ind: Indicator, val status: Status, val inReview: Boolean, val reason: String, val stillTrue: String)
    data class Step(val label: String, val metrics: Metrics, val level: Level)

    data class Result(
        val what: WhatIf,
        val baseline: Metrics, val scenario: Metrics,
        /** Projected future exposure, today and under the scenario. */
        val levelBefore: Level, val levelAfter: Level,
        /** Exposure shown by the alerts themselves: history, unchanged by any scenario. */
        val history: Level,
        val changes: List<Change>, val outcomes: List<Outcome>, val assumptions: List<Int>,
        /** Scenario E: the selected actions applied one after another, from today. */
        val steps: List<Step>,
    )

    val ASSUMPTIONS = listOf(
        "Projections use only the messages on this phone. New scams can still start, and your bank may know things this app can't see.",
        "History never changes: every flagged transaction stays in your history and in the bank's records.",
        "You don't pay these contacts again and don't pass on money they send you. The app can't block anyone: block them in your UPI app and phone.",
        "You change your net-banking password and UPI PIN and sign out unknown devices yourself, in your bank's official app. The app records this as reported by you; it can't check it.",
        "A dispute is your statement to the bank. The bank investigates and decides, and the original transaction stays visible.",
        "You send the case file to your bank yourself. Only the bank (or the police) can review, freeze, unfreeze or reverse anything, or close the case.",
    )

    // ---- building blocks ---------------------------------------------------------------------------------------------
    private fun ids(ind: Indicator, inp: Input) = Links.contacts(ind, inp.txns, inp.msgs, inp.own).keys

    /** Contacts behind the open alerts, most serious first. These are what action A can stop. */
    fun contacts(inp: Input): List<Contact> {
        class Acc { val roles = mutableSetOf<Links.Role>(); var sev = Severity.LOW; val alerts = mutableListOf<String>() }
        val acc = linkedMapOf<String, Acc>()
        for (ind in inp.open) for ((id, roles) in Links.contacts(ind, inp.txns, inp.msgs, inp.own)) {
            val a = acc.getOrPut(id) { Acc() }
            a.roles += roles
            if (ind.severity > a.sev) a.sev = ind.severity
            a.alerts += ind.id
        }
        return acc.map { (id, a) -> Contact(id, Links.label(id, inp.txns), a.roles, a.sev, a.alerts.distinct()) }
            .sortedWith(compareByDescending<Contact> { it.severity }.thenBy { it.label })
    }

    /** Bank transactions behind the open alerts: what a dispute (C) or a review request (D) can raise with the bank. */
    fun flagged(inp: Input): List<Txn> {
        val ids = inp.open.flatMap { it.txnIds }.toSet()
        return inp.txns.filter { it.id in ids && it.source == Source.BANK_SMS }.sortedBy { it.t }
    }

    /** Money went in and out again (or back to a stranger who asked for it): a path that could repeat. */
    private fun isPath(ind: Indicator, inp: Input) = ind.kind == IndKind.RECEIVE_FORWARD ||
        (ind.kind == IndKind.RETURN_REQUEST && inp.txns.any { it.id in ind.txnIds && it.dir == Dir.DEBIT })

    private fun pathOpen(ind: Indicator, inp: Input, w: WhatIf) = ids(ind, inp).let { c -> c.isEmpty() || c.any { it !in w.stop } }

    fun status(ind: Indicator, inp: Input, w: WhatIf): Status {
        val c = ids(ind, inp)
        val sec = Links.needsSecure(ind)
        val drivers = c.size + (if (sec) 1 else 0)
        if (drivers == 0) return Status.REMAINS
        val met = c.count { it in w.stop } + (if (sec && w.secure) 1 else 0)
        return when { met == drivers -> Status.MAY_REDUCE; met > 0 -> Status.PARTLY; else -> Status.REMAINS }
    }

    fun metrics(inp: Input, w: WhatIf): Metrics {
        val fl = flagged(inp)
        return Metrics(
            contacts = contacts(inp).count { it.id !in w.stop },
            paths = inp.open.filter { isPath(it, inp) }.count { pathOpen(it, inp, w) },
            access = if (w.secure) 0 else inp.open.count(Links::needsSecure),
            unraised = if (w.review) 0 else fl.count { it.id !in w.dispute },
            historyTxns = fl.size, historyAmount = fl.sumOf { it.amount }, openAlerts = inp.open.size, decided = inp.decided,
        )
    }

    private fun levelOf(inds: List<Indicator>) = when {
        inds.any { it.severity == Severity.HIGH } -> Level.HIGH
        inds.any { it.severity == Severity.MEDIUM } -> Level.REVIEW
        else -> Level.LOW
    }

    /** Projected future exposure: the alerts whose drivers are not all covered by the actions still count. */
    fun level(inp: Input, w: WhatIf) = levelOf(inp.open.filter { status(it, inp, w) != Status.MAY_REDUCE })

    private fun txnLabel(t: Txn, inp: Input) = "${Fmt.time(t.t)} · " + when {
        t.channel == Channel.ATM -> "${Fmt.inr(t.amount)} cash withdrawal" + (t.place?.let { " in $it" } ?: "")
        t.dir == Dir.CREDIT -> "${Fmt.inr(t.amount)} from ${t.party?.let { Links.label(it.id, inp.txns) } ?: "an unnamed sender"}"
        else -> "${Fmt.inr(t.amount)} to ${t.party?.let { Links.label(it.id, inp.txns) } ?: "an unnamed payee"}"
    }

    private fun pathLabel(ind: Indicator, inp: Input): String {
        val ts = inp.txns.filter { it.id in ind.txnIds }
        val inn = ts.filter { it.dir == Dir.CREDIT }.sumOf { it.amount }
        val out = ts.filter { it.dir == Dir.DEBIT }.sumOf { it.amount }
        return "${Fmt.inr(inn)} in, ${Fmt.inr(out)} out (${Fmt.time(ind.t)})"
    }

    private fun past(id: String, inp: Input): String {
        val ts = inp.txns.filter { it.source == Source.BANK_SMS && it.party?.id == id }
        return if (ts.isEmpty()) "Their messages stay in your history."
        else if (ts.size == 1) "1 past transfer with them (${Fmt.inr(ts.single().amount)}) stays in your history."
        else "${ts.size} past transfers with them (${Fmt.inr(ts.sumOf { it.amount })}) stay in your history."
    }

    private fun reason(ind: Indicator, st: Status, inp: Input, w: WhatIf): String {
        val c = ids(ind, inp).toList()
        val stopped = c.filter { it in w.stop }.map { Links.label(it, inp.txns) }
        val open = c.filter { it !in w.stop }.map { Links.label(it, inp.txns) }
        val sec = Links.needsSecure(ind)
        val covered = buildList {
            if (stopped.isNotEmpty()) add("you stop dealing with ${stopped.joinToString()}")
            if (sec && w.secure) add("you secure your account")
        }
        val missing = buildList {
            if (open.isNotEmpty()) add("stop dealing with ${open.joinToString()} (A)")
            if (sec && !w.secure) add("secure your account (B)")
        }
        return when (st) {
            Status.MAY_REDUCE -> "Covered: ${covered.joinToString(" and ")}. If that holds, this pattern has no way to repeat through these contacts."
            Status.PARTLY -> "Covered: ${covered.joinToString(" and ")}. Not covered: ${missing.joinToString(" and ")}."
            Status.REMAINS -> if (missing.isEmpty()) "None of the actions change this: it is about what already happened. Your bank can review it."
                else "Not covered yet. It needs you to ${missing.joinToString(" and ")}."
        }
    }

    // ---- the comparison ----------------------------------------------------------------------------------------------
    fun run(inp: Input, w: WhatIf): Result {
        val base = inp.done
        val all = base + w
        val cs = contacts(inp).associateBy { it.id }
        val fl = flagged(inp).associateBy { it.id }
        val changes = mutableListOf<Change>()
        for (id in (all.stop - base.stop).filter { it in cs }) {
            val c = cs.getValue(id)
            changes += Change(Act.STOP, "Flagged contacts", c.label, "active", "stopped (your plan)",
                "You chose not to pay ${c.label} again or pass on money from them (${c.roles.joinToString { it.label }}).", 2, past(id, inp))
        }
        for (ind in inp.open.filter { isPath(it, inp) }) {
            if (pathOpen(ind, inp, base) && !pathOpen(ind, inp, all)) {
                changes += Change(Act.STOP, "Receive-and-forward paths", pathLabel(ind, inp), "could repeat", "closed for the future",
                    "Every contact in this path is on your stop list.", 2, "The transfers on ${Fmt.time(ind.t)} stay in your history and the bank's records.")
            }
        }
        if (all.secure && !base.secure) inp.open.filter(Links::needsSecure).forEach { ind ->
            changes += Change(Act.SECURE, "Account access", ind.title, "not secured", "secured (reported by you)",
                "You secure the account yourself in your bank's official app.", 3, "The notice from ${Fmt.time(ind.t)} stays in your history.")
        }
        for (id in (all.dispute - base.dispute).filter { it in fl }) {
            changes += Change(Act.DISPUTE, "Raised with the bank", txnLabel(fl.getValue(id), inp), if (base.review) "in your review request" else "not raised",
                "disputed (your statement)", "You tell the bank you dispute this transaction and why.", 4, "The original transaction stays visible and unchanged.")
        }
        if (all.review && !base.review && fl.isNotEmpty()) {
            changes += Change(Act.REVIEW, "Raised with the bank",
                "Case file: ${fl.size} flagged transaction${if (fl.size == 1) "" else "s"}, ${cs.size} contact${if (cs.size == 1) "" else "s"}",
                "not sent", "sent to your bank for review", "Your case file asks the bank to review them, with the evidence and your steps.", 5,
                "Until the bank records an outcome, the case stays open.")
        }
        val outcomes = inp.open.map { ind ->
            val st = status(ind, inp, all)
            Outcome(ind, st, all.review || ind.txnIds.any { it in all.dispute }, reason(ind, st, inp, all), ind.evidence.firstOrNull() ?: ind.summary)
        }
        val steps = buildList {
            var acc = base
            add(Step("Today", metrics(inp, acc), level(inp, acc)))
            if ((w.stop - base.stop).isNotEmpty()) { acc += WhatIf(stop = w.stop); add(Step("+ A: stop ${w.stop.size} contact${if (w.stop.size == 1) "" else "s"}", metrics(inp, acc), level(inp, acc))) }
            if (w.secure && !base.secure) { acc += WhatIf(secure = true); add(Step("+ B: secure access", metrics(inp, acc), level(inp, acc))) }
            if ((w.dispute - base.dispute).isNotEmpty()) { acc += WhatIf(dispute = w.dispute); add(Step("+ C: dispute ${w.dispute.size}", metrics(inp, acc), level(inp, acc))) }
            if (w.review && !base.review) { acc += WhatIf(review = true); add(Step("+ D: bank review", metrics(inp, acc), level(inp, acc))) }
        }
        val assumptions = buildList {
            add(0); add(1)
            if (all.stop.isNotEmpty()) add(2)
            if (all.secure) add(3)
            if (all.dispute.isNotEmpty()) add(4)
            if (all.review) add(5)
        }
        return Result(
            w, metrics(inp, base), metrics(inp, all), level(inp, base), level(inp, all), levelOf(inp.open),
            changes, outcomes, assumptions, if (steps.size > 2) steps else emptyList(),
        )
    }

    /** Scenario E preset: every action that applies to the current alerts. */
    fun combined(inp: Input): WhatIf = WhatIf(
        stop = contacts(inp).map { it.id }.toSet(),
        secure = inp.open.any(Links::needsSecure),
        dispute = inp.open.filter { it.severity >= Severity.MEDIUM }.flatMap { it.txnIds }.toSet().let { ids -> flagged(inp).filter { it.id in ids }.map { it.id }.toSet() },
        review = flagged(inp).isNotEmpty(),
    )
}
