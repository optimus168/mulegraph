package xyz.mulegraph.shield.core

import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The review request (simulator action D) as a case file the user sends to their bank: case reference, the flagged activity with its
 * evidence, disputed transactions and links, the steps the user reports, and a fingerprint of the evidence. Prepared by the account
 * holder; not an official finding.
 */
object CaseFile {
    data class Line(val text: String, val detail: List<String> = emptyList(), val quote: Boolean = false)
    data class Section(val title: String, val note: String? = null, val lines: List<Line>)
    data class Case(val ref: String, val generated: Long, val demo: Boolean, val sections: List<Section>, val fingerprint: String, val evidenceCount: Int)

    data class Input(
        val profile: Profile,
        val open: List<Indicator>,
        val handled: List<Indicator>,
        val txns: List<Txn>,
        val msgs: List<Msg>,
        val disputes: List<Dispute>,
        val log: List<ActionLog>,
        val known: List<Known>,
        val plan: Plan?,
        val review: ReviewCase?,
        val now: Long,
    )

    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ENGLISH)
    private val LONG = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)

    fun newRef(t: Long, salt: String): String =
        "MHS-" + DAY.format(Instant.ofEpochMilli(t).atZone(Fmt.zone)) + "-" + sha256("$t|$salt").take(4).uppercase()

    fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun itemLabel(item: String, txns: List<Txn>): String = when {
        item == Items.SECURE -> "Secure account access (new password and UPI PIN, unknown devices signed out)"
        item == Items.BANK -> "Contacted the bank on its official number"
        item == Items.DISPUTE -> "Disputed the transactions I don't recognise"
        item == Items.EVIDENCE -> "Kept the SMS and chats as evidence"
        item == Items.REVIEW -> "Sent this case file to the bank"
        item == Items.REPORT_1930 -> "Reported to 1930 or cybercrime.gov.in"
        item.startsWith("block:") -> "Blocked ${Links.label(item.removePrefix("block:"), txns)} and stopped paying them"
        else -> item
    }

    /** The evidence behind the open alerts and the disputes: the transactions and the messages they came from. */
    fun evidence(inp: Input): Pair<List<Txn>, List<Msg>> {
        val txnIds = (inp.open.flatMap { it.txnIds } + inp.disputes.filter { it.active }.map { it.txnId }).toSet()
        val ts = inp.txns.filter { it.id in txnIds }.sortedBy { it.t }
        val msgIds = (inp.open.flatMap { it.msgIds } + ts.map { it.msgId }).toSet()
        return ts to inp.msgs.filter { it.id in msgIds }.sortedBy { it.t }
    }

    /** SHA-256 over the evidence in a fixed order and format: anyone holding the same records gets the same value. */
    fun fingerprint(ts: List<Txn>, ms: List<Msg>): String = sha256(
        (ts.sortedBy { it.id }.map { "T|${it.id}|${it.t}|${it.dir}|${"%.2f".format(Locale.ROOT, it.amount)}|${it.party?.id}|${it.ref}|${it.sender}|${it.source}" } +
            ms.sortedBy { it.id }.map { "M|${it.id}|${it.t}|${it.sender}|${it.body}" }).joinToString("\n"),
    )

    fun build(inp: Input): Case {
        val (ts, ms) = evidence(inp)
        val demo = ts.any { it.demo } || ms.any { it.demo }
        val ref = inp.review?.ref ?: newRef(inp.now, ts.firstOrNull()?.id ?: ms.firstOrNull()?.id ?: "none")
        val p = inp.profile
        val sections = mutableListOf<Section>()
        sections += Section(
            "About this file", null,
            listOfNotNull(
                Line("Case reference $ref, prepared ${LONG.format(Instant.ofEpochMilli(inp.now).atZone(Fmt.zone))} by the account holder with MuleHunter Shield."),
                if (demo) Line("DEMO DATA: everything below was invented for a demonstration. It is not about a real account.") else null,
                Line("The app reads bank SMS on the account holder's phone and flags patterns worth checking. It is not an official finding, " +
                    "it can't see the bank's records, and it can't clear, freeze, unfreeze or reverse anything. Alerts are not proof of wrongdoing."),
            ),
        )
        sections += Section(
            "Account", null,
            buildList {
                if (p.name.isNotBlank()) add(Line("Account holder: ${p.name}"))
                p.accounts.forEach { add(Line("${it.bank}, account ending ${it.last4}")) }
                if (p.upiIds.isNotEmpty()) add(Line("UPI IDs: ${p.upiIds.joinToString()}"))
                if (isEmpty()) add(Line("No account saved in the app."))
            },
        )
        sections += Section(
            "Request", null,
            listOf(Line("Please review the transactions and contacts below, tell me whether my account has been misused, and advise me what to do next. " +
                "I have listed the steps I have already taken. Original SMS are quoted at the end.")),
        )
        sections += Section(
            "What the app flagged", "${inp.open.size} open alert${if (inp.open.size == 1) "" else "s"}",
            inp.open.map { Line("${it.title} (${it.severity.name.lowercase()}, ${Fmt.time(it.t)})", listOf(it.summary) + it.evidence) },
        )
        val disputes = inp.disputes.sortedBy { it.t }
        sections += Section(
            "Transactions I dispute", "My statements. The transactions themselves are unchanged.",
            if (disputes.isEmpty()) listOf(Line("None recorded.")) else disputes.map { d ->
                val t = inp.txns.firstOrNull { it.id == d.txnId }
                val what = t?.let { "${Fmt.time(it.t)} · ${Fmt.inr(it.amount)} " + (if (it.dir == Dir.CREDIT) "received from " else "sent to ") +
                    (it.party?.let { pa -> Links.label(pa.id, inp.txns) } ?: if (it.channel == Channel.ATM) "cash at an ATM" + (it.place?.let { pl -> " in $pl" } ?: "") else "an unnamed party") +
                    (it.ref?.let { r -> " (ref $r)" } ?: "") } ?: "Transaction no longer on this phone"
                Line(what, listOfNotNull("Reason: ${d.reason.label}", d.note.takeIf { it.isNotBlank() }?.let { "My note: $it" },
                    "Recorded ${Fmt.time(d.t)}" + (d.withdrawnAt?.let { w -> ", withdrawn ${Fmt.time(w)}" } ?: "")))
            },
        )
        val knownNow = inp.known.filter { it.partyId in p.trusted }.associateBy { it.partyId }.values.sortedBy { it.t }
        val stop = inp.plan?.what?.stop.orEmpty()
        sections += Section(
            "Links I challenge or have cut", null,
            buildList {
                knownNow.forEach { add(Line("I know ${Links.label(it.partyId, inp.txns)}: ${it.reason.label}" + (it.note.takeIf { n -> n.isNotBlank() }?.let { n -> " ($n)" } ?: "") + ", recorded ${Fmt.time(it.t)}")) }
                if (stop.isNotEmpty()) add(Line("I have stopped dealing with: ${stop.joinToString { Links.label(it, inp.txns) }} (plan of ${Fmt.time(inp.plan!!.t)})"))
                if (isEmpty()) add(Line("None recorded."))
            },
        )
        sections += Section(
            "Steps I have taken", "Reported by me. The app can't verify them.",
            if (inp.log.isEmpty()) listOf(Line("None recorded yet.")) else inp.log.sortedBy { it.t }.map {
                Line("${Fmt.time(it.t)} · ${itemLabel(it.item, inp.txns)}: " + (if (it.done) "done" else "marked not done") + (it.note.takeIf { n -> n.isNotBlank() }?.let { n -> " ($n)" } ?: ""))
            },
        )
        inp.review?.let { r ->
            val reported = inp.log.filter { it.done }.minOfOrNull { it.t }   // the first step the user ticked
            sections += Section("Review status", "Recorded by me from what the bank told me.", Stage.entries.map { st ->
                val e = r.at(st)
                Line("${st.label}: " + when {
                    st == Stage.REPORTED -> reported?.let { Fmt.time(it) } ?: "not yet"
                    e == null -> "not yet"
                    else -> Fmt.time(e.t) + (e.decision?.let { d -> " · ${d.label}" } ?: "") + (e.note.takeIf { n -> n.isNotBlank() }?.let { n -> " · $n" } ?: "")
                })
            })
        }
        if (inp.handled.isNotEmpty()) {
            sections += Section("Alerts I marked as handled", null, inp.handled.map { Line("${it.title} (${Fmt.time(it.t)})", listOf(it.summary)) })
        }
        sections += Section(
            "Evidence: original SMS", "${ms.size} message${if (ms.size == 1) "" else "s"}, quoted exactly as received on the phone.",
            ms.map { m -> Line("${Fmt.time(m.t)} · from ${m.sender}" + if (m.fromBank) " (bank sender)" else " (not a bank sender)", listOf(m.body), quote = true) },
        )
        val fp = fingerprint(ts, ms)
        sections += Section(
            "Evidence fingerprint", null,
            listOf(Line("SHA-256: $fp"), Line("Computed over the ${ts.size} transactions and ${ms.size} messages above. If the same records give the same value, they weren't changed after this file was made.")),
        )
        return Case(ref, inp.now, demo, sections, fp, ts.size + ms.size)
    }

    fun text(c: Case): String = buildString {
        appendLine("MULEHUNTER SHIELD · CASE FILE ${c.ref}")
        for (s in c.sections) {
            appendLine(); appendLine(s.title.uppercase())
            s.note?.let { appendLine(it) }
            for (l in s.lines) {
                appendLine("- " + l.text)
                l.detail.forEach { appendLine("    " + if (l.quote) "“$it”" else it) }
            }
        }
    }.trimEnd()
}
