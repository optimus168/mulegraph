package xyz.mulegraph.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mulegraph.shield.core.Channel
import xyz.mulegraph.shield.core.Demo
import xyz.mulegraph.shield.core.Detector
import xyz.mulegraph.shield.core.Dir
import xyz.mulegraph.shield.core.IndKind
import xyz.mulegraph.shield.core.Level
import xyz.mulegraph.shield.core.LocSample
import xyz.mulegraph.shield.core.MsgKind
import xyz.mulegraph.shield.core.Profile
import xyz.mulegraph.shield.core.SecKind
import xyz.mulegraph.shield.core.Severity
import xyz.mulegraph.shield.core.SmsParser
import xyz.mulegraph.shield.core.Source
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.ui.trustable

class DetectorTest {
    private val t0 = 1_797_000_000_000L
    private val profile = Demo.PROFILE

    private fun play(sc: Demo.Scenario, profile: Profile = this.profile, contacts: Set<String> = emptySet()): List<xyz.mulegraph.shield.core.Indicator> {
        val parsed = sc.sms.map { val t = t0 + it.atMin * 60_000L; SmsParser.parse(it.sender, Demo.fill(it.body, t), t, profile, demo = true) }
        val locs = if (sc.needsLocation) listOf(LocSample(t0 + 10 * 60_000L, Demo.HOME_LAT, Demo.HOME_LON, demo = true)) else emptyList()
        return Detector.run(Detector.Input(profile, parsed.mapNotNull { it.txn }, parsed.map { it.msg }, parsed.mapNotNull { it.sec }, locs, contactPhones = contacts, now = t0 + 60 * 60_000L))
    }

    @Test fun everyDemoScenarioRaisesExactlyWhatItPromises() {
        for (sc in Demo.SCENARIOS) {
            val got = play(sc).map { it.kind }.toSet()
            assertEquals("scenario ${sc.id}", sc.expect, got)
        }
    }

    @Test fun parsesCreditWithVpaAndKeepsBalanceSeparate() {
        val p = SmsParser.parse(Demo.BANK, "Rs.45,000.00 credited to A/c XX4821 on 11-12-26 by UPI ref 634512345678 from VPA rahul.k7731@okaxis. Avl Bal Rs.52,310.00 -HDFC Bank", t0, profile)
        val t = p.txn!!
        assertEquals(Dir.CREDIT, t.dir); assertEquals(45000.0, t.amount, 0.01); assertEquals(52310.0, t.balance!!, 0.01)
        assertEquals("4821", t.accountLast4); assertEquals("vpa:rahul.k7731@okaxis", t.party!!.id); assertEquals(Channel.UPI, t.channel)
        assertEquals(Source.BANK_SMS, t.source); assertEquals("634512345678", t.ref)
    }

    @Test fun parsesNeftNameAtmPlaceAndCardMerchant() {
        val neft = SmsParser.parse(Demo.BANK, "Rs.62,000.00 credited to A/c XX4821 on 11-12-26 by NEFT from ACME SOFTWARE PVT LTD. Avl Bal Rs.68,400.00 -HDFC Bank", t0, profile).txn!!
        assertEquals("name:ACME SOFTWARE PVT LTD", neft.party!!.id); assertEquals(Channel.NEFT, neft.channel)
        val atm = SmsParser.parse(Demo.BANK, "Rs.20,000.00 withdrawn at ATM DELHI CONNAUGHT PLACE from A/c XX4821 on 11-12-26. Avl Bal Rs.32,310.00 -HDFC Bank", t0, profile).txn!!
        assertEquals(Channel.ATM, atm.channel); assertEquals("Delhi", atm.place); assertNull(atm.party); assertEquals(20000.0, atm.amount, 0.01)
        val card = SmsParser.parse(Demo.BANK, "Rs.1,240.00 spent on HDFC Bank Debit Card XX4821 at BIG BAZAAR PUNE on 11-12-26. Avl Bal Rs.49,160.00", t0, profile).txn!!
        assertEquals(Channel.CARD, card.channel); assertEquals("Pune", card.place); assertEquals(Dir.DEBIT, card.dir)
    }

    @Test fun personalNumberCreditIsUnverifiedAndChatIsNotATransaction() {
        val fake = SmsParser.parse("+917012345678", "Dear Customer, Rs.25,000.00 credited to your A/c XX9902 by IMPS ref 623456789012. Avl bal Rs.31,200.00 - Bank", t0, profile)
        assertEquals(Source.UNVERIFIED_SMS, fake.txn!!.source)
        val chat = SmsParser.parse("+919812345670", "I sent Rs 45000 to your account by mistake, please return it to refund.help77@ybl", t0, profile)
        assertNull(chat.txn); assertTrue(MsgKind.REFUND_REQUEST in chat.msg.kinds); assertTrue("vpa:refund.help77@ybl" in chat.msg.mentions)
    }

    @Test fun bankSecurityNoticeAndOtpAreDistinguished() {
        assertEquals(SecKind.NEW_DEVICE_LOGIN, SmsParser.parse(Demo.BANK, "Your NetBanking was logged in from a new device on 11-12-26.", t0, profile).sec!!.kind)
        assertNull(SmsParser.parse(Demo.BANK, "123456 is your OTP to login to NetBanking. Do not share it with anyone.", t0, profile).sec)
        assertEquals(SecKind.CREDENTIAL_CHANGE, SmsParser.parse(Demo.BANK, "Your UPI PIN was changed successfully on 11-12-26.", t0, profile).sec!!.kind)
    }

    @Test fun knownSenderSuppressesReceiveForward() {
        val sc = Demo.SCENARIOS.first { it.id == "mistake" }
        val trusted = profile.copy(trusted = profile.trusted + "vpa:rahul.k7731@okaxis")
        val kinds = play(sc, trusted).map { it.kind }
        assertTrue(IndKind.RECEIVE_FORWARD !in kinds)
    }

    @Test fun contactsByPhoneInsideUpiIdCountAsKnown() {
        val p = Demo.PROFILE.copy(trusted = emptySet())
        val sms = listOf(
            SmsParser.parse(Demo.BANK, "Rs.8,000.00 credited to A/c XX4821 on 11-12-26 by UPI ref 634500009999 from VPA 9876543210@ybl. Avl Bal Rs.9,000.00", t0, p),
            SmsParser.parse(Demo.BANK, "Rs.7,500.00 debited from A/c XX4821 on 11-12-26 to VPA newfriend22@okaxis UPI Ref 634500008888", t0 + 600_000, p),
        )
        val run = { phones: Set<String> -> Detector.run(Detector.Input(p, sms.mapNotNull { it.txn }, sms.map { it.msg }, emptyList(), emptyList(), contactPhones = phones, now = t0 + 3_600_000)) }
        assertTrue(run(emptySet()).any { it.kind == IndKind.RECEIVE_FORWARD })
        assertTrue(run(setOf("9876543210")).none { it.kind == IndKind.RECEIVE_FORWARD })
    }

    @Test fun exposureLevelFollowsOpenIndicators() {
        val inds = play(Demo.SCENARIOS.first { it.id == "job" })
        assertEquals(Level.HIGH, Detector.exposure(inds, emptySet()).level)
        assertEquals(Level.LOW, Detector.exposure(inds, inds.map { it.id }.toSet()).level)
        val rf = inds.first { it.kind == IndKind.RECEIVE_FORWARD }
        assertEquals(Severity.HIGH, rf.severity); assertNotNull(rf.amount)
        assertTrue(rf.evidence.size == 4)   // three payments in, one forward out
    }

    @Test fun neverOffersToTrustTheAccountAScammerAskedYouToPay() {
        val sc = Demo.SCENARIOS.first { it.id == "mistake" }
        val parsed = sc.sms.map { val t = t0 + it.atMin * 60_000L; SmsParser.parse(it.sender, Demo.fill(it.body, t), t, profile, demo = true) }
        val txns = parsed.mapNotNull { it.txn }; val msgs = parsed.map { it.msg }
        val inds = Detector.run(Detector.Input(profile, txns, msgs, emptyList(), emptyList(), now = t0 + 3_600_000))
        val s = AppState(profile = profile, txns = txns, msgs = msgs, indicators = inds)
        val offered = s.trustable(inds.first { it.kind == IndKind.RECEIVE_FORWARD }).map { it.first }
        assertTrue("vpa:rahul.k7731@okaxis" in offered)
        assertTrue("vpa:refund.help77@ybl" !in offered)
    }
}
