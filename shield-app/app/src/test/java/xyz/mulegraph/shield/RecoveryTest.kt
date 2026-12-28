package xyz.mulegraph.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mulegraph.shield.Fx.MIN
import xyz.mulegraph.shield.Fx.T0
import xyz.mulegraph.shield.core.ActionLog
import xyz.mulegraph.shield.core.CaseFile
import xyz.mulegraph.shield.core.Connections
import xyz.mulegraph.shield.core.Dir
import xyz.mulegraph.shield.core.Dispute
import xyz.mulegraph.shield.core.DisputeReason
import xyz.mulegraph.shield.core.IndKind
import xyz.mulegraph.shield.core.Items
import xyz.mulegraph.shield.core.Level
import xyz.mulegraph.shield.core.Plain
import xyz.mulegraph.shield.core.Plan
import xyz.mulegraph.shield.core.ReviewCase
import xyz.mulegraph.shield.core.ReviewEvent
import xyz.mulegraph.shield.core.SafeText
import xyz.mulegraph.shield.core.Severity
import xyz.mulegraph.shield.core.Simulator
import xyz.mulegraph.shield.core.Stage
import xyz.mulegraph.shield.core.WhatIf

/**
 * The escape simulator's evaluation metrics (brief §8): reproducibility, graph integrity, explanation coverage, review readiness and
 * safety, plus the monitoring that follows a saved plan.
 */
class RecoveryTest {
    private val mixed = Fx.world("mistake" to 0, "job" to 120, "fake" to 240, "takeover" to 360)
    private val mistake = Fx.world("mistake" to 0)

    /** Every A/B/C/D combination: all of each action, or none. */
    private fun combos(inp: Simulator.Input): List<WhatIf> {
        val stop = Simulator.contacts(inp).map { it.id }.toSet()
        val dispute = Simulator.flagged(inp).map { it.id }.toSet()
        return (0 until 16).map { m -> WhatIf(if (m and 1 != 0) stop else emptySet(), m and 2 != 0, if (m and 4 != 0) dispute else emptySet(), m and 8 != 0) }
    }

    // ---- reproducibility -------------------------------------------------------------------------------------------------
    @Test fun sameInputsGiveTheSameResult() {
        for (w in combos(mixed.input())) {
            assertEquals(Simulator.run(mixed.input(), w), Simulator.run(Fx.world("mistake" to 0, "job" to 120, "fake" to 240, "takeover" to 360).input(), w))
        }
    }

    // ---- graph integrity: history and the source records never change ---------------------------------------------------
    @Test fun historyIsTheSameInEveryScenarioAndInputsAreUntouched() {
        val inp = mixed.input()
        val before = Triple(inp.open.toList(), inp.txns.toList(), inp.msgs.toList())
        for (w in combos(inp)) {
            val r = Simulator.run(inp, w)
            assertEquals(r.baseline.historyTxns, r.scenario.historyTxns)
            assertEquals(r.baseline.historyAmount, r.scenario.historyAmount, 0.0)
            assertEquals(r.baseline.openAlerts, r.scenario.openAlerts)
            assertEquals(r.baseline.decided, r.scenario.decided)
            assertEquals(Level.HIGH, r.history)
            assertEquals(inp.open.size, r.outcomes.size)
        }
        assertEquals(before, Triple(inp.open, inp.txns, inp.msgs))
    }

    // ---- explanation coverage: every change names its action, assumption and what stays true ------------------------------
    @Test fun everyChangeIsTraceable() {
        for (w in combos(mixed.input())) {
            val r = Simulator.run(mixed.input(), w)
            for (c in r.changes) {
                assertTrue(c.because.isNotBlank() && c.stillTrue.isNotBlank() && c.item.isNotBlank())
                assertTrue("assumption ${c.assumption} listed", c.assumption in r.assumptions)
            }
            val acts = r.changes.map { it.act }.toSet()
            if (r.scenario.contacts < r.baseline.contacts || r.scenario.paths < r.baseline.paths) assertTrue(Simulator.Act.STOP in acts)
            if (r.scenario.access < r.baseline.access) assertTrue(Simulator.Act.SECURE in acts)
            if (r.scenario.unraised < r.baseline.unraised) assertTrue(Simulator.Act.DISPUTE in acts || Simulator.Act.REVIEW in acts)
            if (r.levelAfter != r.levelBefore) assertTrue(r.changes.isNotEmpty())
            r.outcomes.forEach { assertTrue(it.reason.isNotBlank() && it.stillTrue.isNotBlank()) }
            assertTrue(0 in r.assumptions && 1 in r.assumptions)
        }
    }

    // ---- what each action can and can't change ----------------------------------------------------------------------------
    @Test fun stoppingTheRefundContactsClosesThePathButNotTheHistory() {
        val inp = mistake.input()
        val ids = Simulator.contacts(inp).map { it.id }.toSet()
        assertTrue("vpa:refund.help77@ybl" in ids && "vpa:rahul.k7731@okaxis" in ids && "ph:9812345670" in ids)
        val r = Simulator.run(inp, WhatIf(stop = ids))
        assertTrue(r.baseline.paths >= 1)
        assertEquals(0, r.scenario.paths)
        assertEquals(0, r.scenario.contacts)
        assertEquals(Level.HIGH, r.levelBefore)
        assertEquals(Level.LOW, r.levelAfter)
        assertEquals(Level.HIGH, r.history)
        assertTrue(r.outcomes.all { it.status == Simulator.Status.MAY_REDUCE })
        // stopping only the payee leaves the path partly open
        val part = Simulator.run(inp, WhatIf(stop = setOf("vpa:refund.help77@ybl")))
        assertTrue(part.outcomes.any { it.status == Simulator.Status.PARTLY })
        assertEquals(Level.HIGH, part.levelAfter)
    }

    @Test fun securingAccessAddressesTakeoverAlertsOnly() {
        val w = Fx.world("takeover" to 0)
        val r = Simulator.run(w.input(), WhatIf(secure = true))
        assertTrue(r.baseline.access >= 1)
        assertEquals(0, r.scenario.access)
        assertTrue(r.outcomes.filter { it.ind.kind == IndKind.ACCOUNT_ACCESS || it.ind.kind == IndKind.IMPOSSIBLE_TRAVEL }.all { it.status != Simulator.Status.REMAINS })
        assertEquals(r.baseline.contacts, r.scenario.contacts)
    }

    @Test fun disputesAndReviewRaiseTheCaseButDoNotLowerFutureRisk() {
        val inp = mistake.input()
        val r = Simulator.run(inp, WhatIf(dispute = Simulator.flagged(inp).map { it.id }.toSet(), review = true))
        assertEquals(0, r.scenario.unraised)
        assertEquals(r.baseline.contacts, r.scenario.contacts)
        assertEquals(r.baseline.paths, r.scenario.paths)
        assertEquals(r.levelBefore, r.levelAfter)
        assertTrue(r.outcomes.all { it.inReview })
    }

    @Test fun baselineCountsWhatIsAlreadyDone() {
        val ids = Simulator.contacts(mistake.input()).map { it.id }.toSet()
        val r = Simulator.run(mistake.input(done = WhatIf(stop = ids)), WhatIf())
        assertEquals(0, r.baseline.contacts)
        assertEquals(Level.LOW, r.levelBefore)
        assertTrue(r.changes.isEmpty())
    }

    @Test fun combinedPlanStepsAddUpOneActionAtATime() {
        val inp = mixed.input()
        val r = Simulator.run(inp, Simulator.combined(inp))
        assertTrue(r.steps.size >= 3)
        assertEquals("Today", r.steps.first().label)
        r.steps.zipWithNext().forEach { (a, b) ->
            assertTrue(b.metrics.contacts <= a.metrics.contacts && b.metrics.paths <= a.metrics.paths)
            assertTrue(b.metrics.access <= a.metrics.access && b.metrics.unraised <= a.metrics.unraised)
            assertTrue(b.level <= a.level)
        }
        assertEquals(r.scenario, r.steps.last().metrics)
        assertEquals(r.levelAfter, r.steps.last().level)
    }

    // ---- safety: the app never claims clearance, safety or guaranteed outcomes --------------------------------------------
    private val forbidden = Regex("""(?i)\b(cleared|clean chit|guarantee\w*|risk[- ]free|no (longer )?(at )?risk|unfrozen|removed from|(is|are|now) safe|fully protected|exonerat\w*)\b""")

    @Test fun nothingTheSimulatorOrCaseFileWritesClaimsClearance() {
        val texts = mutableListOf<String>()
        texts += Simulator.ASSUMPTIONS + Simulator.Act.entries.map { it.title } + Simulator.Status.entries.map { it.label }
        for (world in listOf(mixed, mistake, Fx.world("takeover" to 0))) for (w in combos(world.input())) {
            val r = Simulator.run(world.input(), w)
            r.changes.forEach { texts += listOf(it.area, it.item, it.before, it.after, it.because, it.stillTrue) }
            r.outcomes.forEach { texts += listOf(it.reason, it.status.label) }
            r.steps.forEach { texts += it.label }
        }
        val c = CaseFile.build(caseInput(mixed))
        c.sections.forEach { s -> texts += s.title; s.note?.let { texts += it }; s.lines.forEach { l -> texts += l.text; if (!l.quote) texts += l.detail } }
        val bad = texts.filter { forbidden.containsMatchIn(it) }
        assertTrue("forbidden wording: $bad", bad.isEmpty())
    }

    // ---- review readiness: reference, disputed links, action history, evidence -----------------------------------------------
    private fun caseInput(w: Fx.World, extraMsgBody: String? = null): CaseFile.Input {
        val debit = w.txns.first { it.dir == Dir.DEBIT }
        val msgs = if (extraMsgBody == null) w.msgs else w.msgs.map { if (it.id == debit.msgId) it.copy(body = extraMsgBody) else it }
        val t = w.now
        return CaseFile.Input(
            Fx.profile, w.inds, emptyList(), w.txns, msgs,
            disputes = listOf(Dispute("d1", debit.id, t, DisputeReason.TRICKED, "They said it was a refund")),
            log = listOf(ActionLog(t, Items.SECURE, true), ActionLog(t + MIN, Items.blockItem("vpa:refund.help77@ybl"), true), ActionLog(t + 2 * MIN, Items.BANK, true, "Complaint 12345")),
            known = emptyList(), plan = Plan(t, WhatIf(stop = setOf("vpa:refund.help77@ybl"))),
            review = ReviewCase("MHS-20261211-ABCD", t, listOf(ReviewEvent(t + 3 * MIN, Stage.SUBMITTED, "sent by email"))), now = t + 4 * MIN,
        )
    }

    @Test fun caseFileIsReadyForReview() {
        val c = CaseFile.build(caseInput(mistake))
        val text = CaseFile.text(c)
        assertEquals("MHS-20261211-ABCD", c.ref)
        assertTrue(text.contains("MHS-20261211-ABCD"))
        assertTrue(c.demo && text.contains("DEMO DATA"))
        assertTrue("disputed link with its bank reference", text.contains("refund.help77@ybl (ref 634598765432)"))
        assertTrue(text.contains("Reason: I was tricked or pressured into it"))
        assertTrue(text.contains("Blocked refund.help77@ybl and stopped paying them: done"))
        assertTrue(text.contains("Contacted the bank on its official number: done (Complaint 12345)"))
        assertTrue(text.contains("I have stopped dealing with: refund.help77@ybl"))
        assertTrue(text.contains("Evidence submitted: "))
        assertTrue("original SMS quoted", mistake.msgs.all { m -> text.contains(m.body) })
        assertEquals(mistake.msgs.size + mistake.txns.size, c.evidenceCount)
    }

    @Test fun evidenceFingerprintIsStableAndDetectsChanges() {
        val a = CaseFile.build(caseInput(mistake))
        val b = CaseFile.build(caseInput(mistake).let { it.copy(txns = it.txns.reversed(), msgs = it.msgs.reversed(), now = it.now + 3_600_000) })
        assertEquals(a.fingerprint, b.fingerprint)
        val edited = CaseFile.build(caseInput(mistake, extraMsgBody = "Rs.4,500.00 debited ..."))
        assertNotEquals(a.fingerprint, edited.fingerprint)
        assertEquals(64, a.fingerprint.length)
    }

    @Test fun caseReferenceHasTheDocumentedShape() {
        val ref = CaseFile.newRef(T0, "x")
        assertTrue(ref, Regex("""MHS-\d{8}-[0-9A-F]{4}""").matches(ref))
        assertEquals(ref, CaseFile.newRef(T0, "x"))
    }

    // ---- monitoring after a plan ------------------------------------------------------------------------------------------
    @Test fun payingAStopListContactAfterThePlanRaisesAnAlert() {
        val planAt = T0 + 30 * MIN
        val stop = setOf("vpa:refund.help77@ybl")
        val after = Fx.world("mistake" to 0, "later" to 60, stopped = stop, planAt = planAt)
        val sc = after.inds.filter { it.kind == IndKind.STOPPED_CONTACT }
        assertEquals(1, sc.size)
        assertEquals(Severity.HIGH, sc.single().severity)
        assertEquals(5_000.0, sc.single().amount!!, 0.0)
        // the earlier Rs 45,000 payment was before the plan: history, not a new alert
        assertTrue(sc.single().txnIds.single() != Fx.world("mistake" to 0).txns.first { it.dir == Dir.DEBIT }.id)
        // no plan, no stop-list alert
        assertTrue(Fx.world("mistake" to 0, "later" to 60).inds.none { it.kind == IndKind.STOPPED_CONTACT })
    }

    // ---- connections graph --------------------------------------------------------------------------------------------------
    @Test fun connectionsSeparateMoneyFromMentionsAndMarkTheStopList() {
        val w = mistake
        val nodes = Connections.build(w.inds, w.txns, w.msgs, Fx.profile, setOf("vpa:refund.help77@ybl"))
        val byId = nodes.associateBy { it.id }
        assertTrue(byId.getValue("vpa:rahul.k7731@okaxis").direct)
        assertEquals(45_000.0, byId.getValue("vpa:rahul.k7731@okaxis").inAmount, 0.0)
        assertTrue(byId.getValue("vpa:refund.help77@ybl").let { it.direct && it.stopped && it.severity == Severity.HIGH })
        assertFalse(byId.getValue("ph:9812345670").direct)
        assertTrue(Fx.profile.upiIds.none { "vpa:$it" in byId })
        assertEquals(Severity.HIGH, nodes.first().severity)
    }

    // ---- free text never holds secrets ----------------------------------------------------------------------------------
    @Test fun notesRefuseCardNumbersOtpsPinsAndPasswords() {
        listOf("card 4111 1111 1111 1111", "4111-1111-1111-1111", "OTP is 482913", "482913 is the otp", "my upi pin 1234", "cvv 123", "password: hunter22", "net banking password is Abc@1234")
            .forEach { assertNotNull(it, SafeText.problem(it)) }
        listOf("UPI ref 634598765432", "I never shared an OTP", "I changed my UPI PIN", "complaint 123456 at the branch", "They called from +91 98123 45670", "I changed my password")
            .forEach { assertNull(it, SafeText.problem(it)) }
    }

    // ---- local model request: names and UPI IDs never leave the phone -------------------------------------------------
    @Test fun explainRequestIsAnonymisedAndRestorable() {
        val vpa = Regex("""(?i)\b[a-z0-9._-]{2,64}@[a-z][a-z0-9]{1,30}\b""")
        for (ind in mistake.inds) {
            val req = Plain.request(ind, mistake.txns, mistake.msgs, mistake.own)
            val sent = req.fields.values.joinToString(" ")
            assertFalse("no UPI ID in $sent", vpa.containsMatchIn(sent))
            assertFalse(sent.contains("rahul", ignoreCase = true))
            assertTrue(req.names.isNotEmpty())
            assertEquals(ind.summary.lowercase(), Plain.restore(req.fields["summary"] as String, req.names).lowercase())
            assertEquals(req.hash, Plain.request(ind, mistake.txns, mistake.msgs, mistake.own).hash)
            assertNotEquals(req.hash, Plain.request(ind.copy(summary = ind.summary + " More."), mistake.txns, mistake.msgs, mistake.own).hash)
        }
    }
}
