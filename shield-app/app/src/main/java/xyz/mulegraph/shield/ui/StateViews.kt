package xyz.mulegraph.shield.ui

import xyz.mulegraph.shield.core.CaseFile
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.Items
import xyz.mulegraph.shield.core.Links
import xyz.mulegraph.shield.core.MsgKind
import xyz.mulegraph.shield.core.Simulator
import xyz.mulegraph.shield.core.Source
import xyz.mulegraph.shield.core.Stage
import xyz.mulegraph.shield.core.WhatIf
import xyz.mulegraph.shield.data.AppState

// Plain-Kotlin views over the app state (no Android types), so they are unit-tested.

fun AppState.isDemo(ind: Indicator): Boolean {
    val ts = txns.filter { it.id in ind.txnIds }
    val ms = msgs.filter { it.id in ind.msgIds }
    return (ts.isNotEmpty() || ms.isNotEmpty()) && ts.all { it.demo } && ms.all { it.demo }
}

fun AppState.partyLabel(id: String): String = txns.firstOrNull { it.party?.id == id }?.party?.label ?: id.substringAfter(':')

/**
 * People the user may mark as known: counterparties of the bank transactions behind this alert. Never a UPI ID or number that a
 * refund request, job offer or phishing message asked you to pay: "trusting" the scammer's collection account would hide the pattern.
 */
fun AppState.trustable(ind: Indicator): List<Pair<String, String>> =
    txns.filter { it.id in ind.txnIds && it.source == Source.BANK_SMS }.mapNotNull { it.party }.distinctBy { it.id }
        .filter { canTrust(it.id) }.map { it.id to it.label }

/** Whether "I know them" is offered for a connection: a bank counterparty that no refund request, job offer or phishing message named. */
fun AppState.canTrust(id: String): Boolean {
    if (id in profile.trusted) return false
    val p = txns.firstOrNull { it.source == Source.BANK_SMS && it.party?.id == id }?.party ?: return false
    val scam = msgs.filter { m -> m.kinds.any { it == MsgKind.REFUND_REQUEST || it == MsgKind.RECRUITMENT || it == MsgKind.PHISHING } }.flatMap { it.mentions }.toSet()
    val scamPhones = scam.filter { it.startsWith("ph:") }.map { it.removePrefix("ph:").takeLast(10) }.toSet()
    return p.id !in scam && p.phone?.takeLast(10) !in scamPhones
}

// ---- escape simulator and recovery views --------------------------------------------------------------------------------

fun AppState.isDone(item: String): Boolean = log.lastOrNull { it.item == item }?.done == true

fun AppState.doneAt(item: String): Long? = log.lastOrNull { it.item == item }?.takeIf { it.done }?.t

/** The simulator's input: open alerts plus what the user has already recorded (ticked steps, active disputes, review sent). */
fun AppState.simInput(): Simulator.Input {
    val blocked = log.map { it.item }.filter { it.startsWith("block:") }.distinct().filter { isDone(it) }.map { it.removePrefix("block:") }.toSet()
    return Simulator.Input(
        exposure.open, txns, msgs, Links.ownIds(profile),
        WhatIf(blocked, isDone(Items.SECURE), disputes.filter { it.active }.map { it.txnId }.toSet(), review?.at(Stage.SUBMITTED) != null),
        review?.at(Stage.DECIDED) != null,
    )
}

data class CheckItem(val id: String, val done: Boolean, val at: Long?)

/** The recovery checklist (brief §7) plus one "block" step per contact on the plan's stop list. */
fun AppState.checklist(): List<CheckItem> {
    val stops = plan?.what?.stop.orEmpty().sorted()
    val ids = Items.FIXED + stops.map { Items.blockItem(it) } + Items.REPORT_1930
    return ids.map { id ->
        when (id) {
            Items.DISPUTE -> {
                val first = disputes.filter { it.active }.minOfOrNull { it.t }
                CheckItem(id, first != null || isDone(id), first ?: doneAt(id))
            }
            Items.REVIEW -> review?.at(Stage.SUBMITTED).let { CheckItem(id, it != null, it?.t) }
            else -> CheckItem(id, isDone(id), doneAt(id))
        }
    }
}

/** Alerts that appeared after the plan was saved: the "monitor" step of the journey. */
fun AppState.newSincePlan(): List<Indicator> = plan?.let { p -> exposure.open.filter { it.t > p.t } }.orEmpty()

fun AppState.caseInput(now: Long = System.currentTimeMillis()) = CaseFile.Input(
    profile, exposure.open, exposure.resolved, txns, msgs, disputes, log, known, plan, review, now,
)
