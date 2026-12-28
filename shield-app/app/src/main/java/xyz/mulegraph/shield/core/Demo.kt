package xyz.mulegraph.shield.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Synthetic demo stories. Every name, UPI ID, phone number and account here is invented. The same messages can be played inside the app
 * (Settings → Demo) or sent to the Android emulator as real SMS with demo/send_demo_sms.ps1, so both paths go through the same parser.
 */
object Demo {
    const val BANK = "AX-HDFCBK"
    const val ACC = "4821"
    val PROFILE = Profile(
        name = "Demo user",
        accounts = listOf(BankAccount("HDFC Bank (demo)", ACC)),
        upiIds = listOf("demo.user@okhdfc"),
        trusted = setOf("name:ACME SOFTWARE PVT LTD", "vpa:sharma.landlord@okaxis"),   // "already in your contacts" for the normal-day story
        onboarded = true,
    )
    /** Where the phone "is" in the account-takeover story when no real location is available: Mumbai. */
    const val HOME_LAT = 19.0760
    const val HOME_LON = 72.8777

    data class Sms(val sender: String, val body: String, val atMin: Int)
    /** [continues]: plays on top of the previous story instead of clearing demo data first. */
    data class Scenario(
        val id: String, val title: String, val story: String, val sms: List<Sms>, val expect: Set<IndKind>,
        val needsLocation: Boolean = false, val continues: Boolean = false,
    )

    val SCENARIOS = listOf(
        Scenario(
            "mistake", "Wrong-transfer refund trap",
            "A stranger's ₹45,000 lands in your account, then a message begs you to return it to a different UPI ID. The last step shows what happens if you do.",
            listOf(
                Sms(BANK, "Rs.45,000.00 credited to A/c XX$ACC on {date} by UPI ref 634512345678 from VPA rahul.k7731@okaxis. Avl Bal Rs.52,310.00 -HDFC Bank", 0),
                Sms("+919812345670", "Hello ji, I sent Rs 45000 to your account by mistake, it was for my brother's hospital. Please return it urgently to refund.help77@ybl, my bank app is not working.", 6),
                Sms(BANK, "Rs.45,000.00 debited from A/c XX$ACC on {date} to VPA refund.help77@ybl UPI Ref 634598765432. Not you? Call the number on your card -HDFC Bank", 19),
            ),
            setOf(IndKind.RETURN_REQUEST, IndKind.RECEIVE_FORWARD),
        ),
        Scenario(
            "later", "Later: asked to pay again",
            "Play after the wrong-transfer story and after saving a plan that stops paying refund.help77@ybl. The stranger asks for more, " +
                "and a payment goes to that UPI ID: the plan's monitoring flags it.",
            listOf(
                Sms("+919812345670", "Hello ji, you returned only part of the money I sent by mistake, please return Rs 5000 more to refund.help77@ybl today.", 0),
                Sms(BANK, "Rs.5,000.00 debited from A/c XX$ACC on {date} to VPA refund.help77@ybl UPI Ref 634598760001. Not you? Call the number on your card -HDFC Bank", 4),
            ),
            setOf(IndKind.RETURN_REQUEST), continues = true,
        ),
        Scenario(
            "job", "Part-time job: receive and forward",
            "A 'work from home' offer, then three strangers pay in and almost all of it goes to an 'agent' within minutes.",
            listOf(
                Sms("+918899001122", "Part time job! Earn Rs 3,000 daily from home. Just receive payments in your account and forward to our agent, keep 5% commission. Reply YES to start.", 0),
                Sms(BANK, "Rs.9,800.00 credited to A/c XX$ACC on {date} by UPI ref 634500001111 from VPA priya.s4410@oksbi. Avl Bal Rs.17,110.00 -HDFC Bank", 30),
                Sms(BANK, "Rs.12,500.00 credited to A/c XX$ACC on {date} by UPI ref 634500002222 from VPA quickloan.desk@ybl. Avl Bal Rs.29,610.00 -HDFC Bank", 34),
                Sms(BANK, "Rs.14,200.00 credited to A/c XX$ACC on {date} by UPI ref 634500003333 from VPA m.verma1988@okicici. Avl Bal Rs.43,810.00 -HDFC Bank", 38),
                Sms(BANK, "Rs.34,900.00 debited from A/c XX$ACC on {date} to VPA collect.agent09@ybl UPI Ref 634500004444. Not you? Call the number on your card -HDFC Bank", 52),
            ),
            setOf(IndKind.RECRUITMENT, IndKind.FAN_IN, IndKind.RECEIVE_FORWARD),
        ),
        Scenario(
            "fake", "Fake credit SMS",
            "A 'credited' message arrives from a mobile number, followed by a request to send the money back.",
            listOf(
                Sms("+917012345678", "Dear Customer, Rs.25,000.00 credited to your A/c XX9902 by IMPS ref 623456789012. Avl bal Rs.31,200.00 - Bank", 0),
                Sms("+917012345678", "Sir I transferred 25000 by mistake to you, kindly send back to my GPay 7012345678, very urgent please", 3),
            ),
            setOf(IndKind.FAKE_CREDIT_SMS, IndKind.RETURN_REQUEST),
        ),
        Scenario(
            "takeover", "Account taken over",
            "Your bank reports a login from a new device, then a cash withdrawal in Delhi while your phone is in Mumbai.",
            listOf(
                Sms(BANK, "Your HDFC Bank NetBanking was logged in from a new device (Android) on {date}. Not you? Call the number on your card. -HDFC Bank", 0),
                Sms(BANK, "Rs.20,000.00 withdrawn at ATM DELHI CONNAUGHT PLACE from A/c XX$ACC on {date}. Avl Bal Rs.32,310.00 -HDFC Bank", 12),
            ),
            setOf(IndKind.ACCOUNT_ACCESS, IndKind.IMPOSSIBLE_TRAVEL), needsLocation = true,
        ),
        Scenario(
            "normal", "An ordinary day (no alert)",
            "Salary from your employer, rent to your landlord and a shop payment: people you know, so nothing is flagged.",
            listOf(
                Sms(BANK, "Rs.62,000.00 credited to A/c XX$ACC on {date} by NEFT from ACME SOFTWARE PVT LTD. Avl Bal Rs.68,400.00 -HDFC Bank", 0),
                Sms(BANK, "Rs.18,000.00 debited from A/c XX$ACC on {date} to VPA sharma.landlord@okaxis UPI Ref 634511112222 -HDFC Bank", 25),
                Sms(BANK, "Rs.1,240.00 spent on HDFC Bank Debit Card XX$ACC at BIG BAZAAR PUNE on {date}. Avl Bal Rs.49,160.00", 40),
            ),
            emptySet(),
        ),
    )

    private val DATE = DateTimeFormatter.ofPattern("dd-MM-yy", Locale.ENGLISH)
    fun fill(body: String, t: Long, zone: ZoneId = Fmt.zone): String = body.replace("{date}", DATE.format(Instant.ofEpochMilli(t).atZone(zone)))
}
