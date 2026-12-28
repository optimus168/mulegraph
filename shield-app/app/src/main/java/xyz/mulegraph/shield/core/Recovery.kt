package xyz.mulegraph.shield.core

/*
 * Escape simulator and recovery records. All of this is what the user plans or tells the app. It is stored apart from the evidence
 * (messages and transactions), and nothing here changes or removes evidence: a dispute is a note next to a transaction, a plan is a
 * list of intentions, a ticked step is "reported by you". Only the bank can verify, clear, freeze, unfreeze or reverse anything.
 */

/** A what-if, built from the simulator's actions A–D. Scenario E (combined plan) is any mix of them. */
data class WhatIf(
    /** A: contacts you won't pay again, and whose money you won't pass on (ids as in [Links]). */
    val stop: Set<String> = emptySet(),
    /** B: you secure account access yourself (new password and UPI PIN, sign out unknown devices) in the bank's official app. */
    val secure: Boolean = false,
    /** C: bank transactions you dispute with your bank. */
    val dispute: Set<String> = emptySet(),
    /** D: you send your bank a case file asking it to review the flagged activity. */
    val review: Boolean = false,
) {
    val isEmpty get() = stop.isEmpty() && !secure && dispute.isEmpty() && !review
    operator fun plus(o: WhatIf) = WhatIf(stop + o.stop, secure || o.secure, dispute + o.dispute, review || o.review)
}

/** Recovery checklist items (brief §7). Contact-specific "block" items use [blockItem]. */
object Items {
    const val SECURE = "secure"
    const val BANK = "bank"
    const val DISPUTE = "dispute"
    const val EVIDENCE = "evidence"
    const val REVIEW = "review"
    const val REPORT_1930 = "1930"
    fun blockItem(contactId: String) = "block:$contactId"
    val FIXED = listOf(SECURE, BANK, DISPUTE, EVIDENCE, REVIEW)
}

/** One tick or untick in the checklist. Append-only: the latest entry per item is its state, and the whole log goes in the case file. */
data class ActionLog(val t: Long, val item: String, val done: Boolean, val note: String = "", val demo: Boolean = false)

enum class DisputeReason(val label: String) {
    NOT_ME("I didn't make or allow this"),
    TRICKED("I was tricked or pressured into it"),
    UNEXPECTED("Money I didn't expect, from someone I don't know"),
    OTHER("Other reason"),
}

/** The user's statement about one bank transaction. The transaction itself stays exactly as the bank's SMS reported it. */
data class Dispute(
    val id: String, val txnId: String, val t: Long, val reason: DisputeReason, val note: String,
    val withdrawnAt: Long? = null, val demo: Boolean = false,
) { val active get() = withdrawnAt == null }

enum class KnowReason(val label: String) {
    FAMILY("Family or friend"),
    WORK("Employer, client or my business"),
    GIG("Gig, delivery or platform work"),
    SHARED("Shared phone or shared account"),
    OTHER("Other"),
}

/** "I know them": the user challenges a link the app drew. Kept with the reason, so the case file can show it. */
data class Known(val partyId: String, val t: Long, val reason: KnowReason, val note: String = "", val demo: Boolean = false)

enum class Stage(val label: String, val done: String) {
    REPORTED("Your actions reported", "You recorded the steps you took"),
    SUBMITTED("Evidence submitted", "You sent the case file to your bank"),
    PENDING("Bank review pending", "Your bank acknowledged the request"),
    DECIDED("Decision recorded", "You recorded what the bank decided"),
}

enum class Decision(val label: String) {
    NO_ACTION("Bank closed the review"),
    MORE_INFO("Bank asked for more information"),
    REVERSED("Bank reversed or recovered money"),
    RESTRICTED("Bank restricted or froze the account"),
    OTHER("Other"),
}

data class ReviewEvent(val t: Long, val stage: Stage, val note: String = "", val decision: Decision? = null)

/** The institutional review request (scenario D) and what the user later records about it. */
data class ReviewCase(val ref: String, val created: Long, val events: List<ReviewEvent> = emptyList(), val demo: Boolean = false) {
    fun at(st: Stage): ReviewEvent? = events.lastOrNull { it.stage == st }
}

/** The plan the user saved from the simulator. It drives the checklist and the "since your plan" monitoring. */
data class Plan(val t: Long, val what: WhatIf, val demo: Boolean = false)

/** Audit record of a saved comparison: inputs, time, engine version and output (brief §5, "Audit"). */
data class SimRun(
    val t: Long, val engine: String, val what: WhatIf,
    val before: Simulator.Metrics, val after: Simulator.Metrics, val levelBefore: Level, val levelAfter: Level, val demo: Boolean = false,
)

/** A plain-language explanation from the local model, cached per alert. [hash] ties it to the exact alert text it explains. */
data class PlainText(val hash: String, val t: Long, val summary: String, val firstStep: String, val model: String)
