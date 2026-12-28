package xyz.mulegraph.shield.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * On-phone rules that notice when this account may be getting pulled into a money-mule chain. Deterministic and explainable:
 * every indicator lists the messages it rests on. An indicator is a reason to stop and check, not a finding of wrongdoing.
 * Rules decide; the optional LLM only rewrites the explanation in plain words.
 */
object Detector {
    const val H = 3_600_000L
    const val DAY = 24 * H

    data class Input(
        val profile: Profile,
        val txns: List<Txn>,
        val msgs: List<Msg>,
        val sec: List<SecEvent>,
        val locs: List<LocSample>,
        /** Last 10 digits of every phone number in the address book. */
        val contactPhones: Set<String> = emptySet(),
        /** Contact names split into lowercase words. */
        val contactNames: List<List<String>> = emptyList(),
        /** Security notices the user confirmed with "This was me". */
        val confirmedSec: Set<String> = emptySet(),
        val now: Long,
        /** Contacts on the user's stop list (saved simulator plan), and when the plan was saved: money with them after that is flagged. */
        val stopped: Set<String> = emptySet(),
        val planAt: Long = Long.MAX_VALUE,
    )

    private val STEP_BANK = "Call your bank on the number printed on your card or shown in its official app (never a number from a message) and tell them what happened."
    private val STEP_1930 = "If you lost money or are being pressured, call 1930 (national cyber-crime helpline) or report at cybercrime.gov.in."
    private val STEP_KEEP = "Keep the SMS and chats: don't delete them. They are your evidence if the bank or police ask."
    private val STEP_CHAKSHU = "Report the sender on the Sanchar Saathi portal (Chakshu) and block the number."

    fun run(inp: Input): List<Indicator> {
        val fam = Familiarity(inp)
        val out = mutableListOf<Indicator>()
        out += receiveForward(inp, fam)
        out += fanIn(inp, fam)
        out += returnRequests(inp, fam)
        out += fakeCredits(inp)
        out += recruitment(inp, out)
        out += phishing(inp)
        out += accountAccess(inp, fam)
        out += impossibleTravel(inp)
        out += spike(inp, fam, out)
        out += stoppedContacts(inp)
        return out.sortedWith(compareByDescending<Indicator> { it.severity }.thenByDescending { it.t })
    }

    fun weight(s: Severity) = when (s) { Severity.HIGH -> 40; Severity.MEDIUM -> 15; Severity.LOW -> 5 }

    fun exposure(all: List<Indicator>, dismissed: Set<String>): Exposure {
        val open = all.filter { it.id !in dismissed }
        val level = when {
            open.any { it.severity == Severity.HIGH } -> Level.HIGH
            open.any { it.severity == Severity.MEDIUM } -> Level.REVIEW
            else -> Level.LOW
        }
        return Exposure(level, open.sumOf { weight(it.severity) }.coerceAtMost(100), open, all.filter { it.id in dismissed })
    }

    // ---- who counts as "someone you know" ----------------------------------------------------------------------------
    class Familiarity(private val inp: Input) {
        private val own = inp.profile.upiIds.map { "vpa:" + it.trim().lowercase() }.toSet()
        fun isOwn(p: Party?) = p != null && p.id in own

        fun known(p: Party?, before: Long): Boolean {
            if (p == null) return false
            if (p.id in inp.profile.trusted || p.id in own) return true
            val ph = p.phone ?: if (p.kind == PartyKind.PHONE) p.label else null
            if (ph != null && ph.takeLast(10) in inp.contactPhones) return true
            if (p.kind == PartyKind.NAME && nameInContacts(p.label)) return true
            return inp.txns.any { it.party?.id == p.id && it.source == Source.BANK_SMS && it.t < before - 14 * DAY }
        }

        private fun nameInContacts(label: String): Boolean {
            val toks = label.lowercase().split(' ', '.').filter { it.isNotBlank() }
            if (toks.none { it.length >= 3 }) return false
            return inp.contactNames.any { cn -> toks.all { t -> cn.any { it.startsWith(t) } } }
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------------------------
    private fun who(p: Party?) = p?.label ?: "a sender the SMS doesn't name"
    private fun maskSender(s: String) = if (s.count { it.isDigit() } >= 10) "a mobile number ending ${s.filter { it.isDigit() }.takeLast(4)}" else s
    private fun snippet(body: String, n: Int = 140) = "“" + Fmt.maskDigits(if (body.length > n) body.take(n - 1) + "…" else body) + "”"
    private fun mentionLabel(m: String) = when {
        m.startsWith("vpa:") -> m.removePrefix("vpa:")
        m.startsWith("ph:") -> "mobile number ending " + m.takeLast(4)
        m.startsWith("acc:") -> "account ending " + m.removePrefix("acc:")
        else -> m
    }
    private fun outLine(o: Txn) = if (o.channel == Channel.ATM) "${Fmt.time(o.t)} · ${Fmt.inr(o.amount)} withdrawn in cash" + (o.place?.let { " in $it" } ?: "")
        else "${Fmt.time(o.t)} · sent ${Fmt.inr(o.amount)} to ${who(o.party)}"

    // ---- 1. money in from strangers, most of it straight out --------------------------------------------------------
    private fun receiveForward(inp: Input, fam: Familiarity): List<Indicator> {
        val credits = inp.txns.filter { it.dir == Dir.CREDIT && it.source == Source.BANK_SMS && it.amount >= 1000 && !fam.isOwn(it.party) && !fam.known(it.party, it.t) }.sortedBy { it.t }
        val debits = inp.txns.filter {
            it.dir == Dir.DEBIT && it.source == Source.BANK_SMS && !fam.isOwn(it.party) &&
                (it.channel == Channel.ATM || (it.party != null && it.channel != Channel.CARD && !fam.known(it.party, it.t)))
        }.sortedBy { it.t }
        val consumed = mutableSetOf<String>()
        val used = mutableSetOf<String>()
        val res = mutableListOf<Indicator>()
        for (d in debits) {
            if (d.id in used) continue
            val pool = credits.filter { it.id !in consumed && it.t <= d.t && d.t - it.t <= DAY && (d.party == null || it.party?.id != d.party.id) }
            if (pool.isEmpty()) continue
            val inAmt = pool.sumOf { it.amount }
            val outs = mutableListOf(d)
            var out = d.amount
            for (e in debits) {
                if (e.t <= d.t || e.id in used) continue
                if (e.t - d.t > 6 * H || out >= 0.95 * inAmt) break
                if (pool.any { c -> c.party != null && c.party.id == e.party?.id }) continue      // paying the sender back is not forwarding
                outs += e; out += e.amount
            }
            if (out < 0.7 * inAmt) continue
            consumed += pool.map { it.id }; used += outs.map { it.id }
            val last = pool.maxBy { it.t }
            val lag = d.t - last.t
            val share = (out / inAmt * 100).roundToInt().coerceAtMost(100)
            val cash = outs.any { it.channel == Channel.ATM }
            val senders = pool.map { it.party?.id ?: it.id }.distinct().size
            res += Indicator(
                id = "RF:" + d.id, kind = IndKind.RECEIVE_FORWARD,
                severity = if (lag <= 2 * H || share >= 90) Severity.HIGH else Severity.MEDIUM,
                strength = Strength.OBSERVED, t = d.t,
                title = "Money in from a stranger, straight back out",
                summary = "${Fmt.inr(inAmt)} arrived from ${if (senders == 1) "someone you don't know" else "$senders people you don't know"} and ${Fmt.inr(out)} ($share%) " +
                    (if (cash) "was sent on or withdrawn" else "was sent on") + " ${Fmt.gap(lag)} later.",
                evidence = pool.map { "${Fmt.time(it.t)} · received ${Fmt.inr(it.amount)} from ${who(it.party)} (not in your contacts, no earlier payments)" } + outs.map(::outLine),
                why = "Receiving money from someone you don't know and passing most of it on quickly is the pattern banks look for in mule accounts: " +
                    "accounts used to move money taken from scam victims, often without the owner realising. The account that passed the money on can be frozen while the bank investigates.",
                steps = listOf(
                    "Don't send on or withdraw any more of this money, even if someone is pressing you to.",
                    STEP_BANK + " Say you received money you didn't expect and passed it on.",
                    "If someone promised you a job, commission or loan for doing this, stop replying to them.",
                    STEP_1930, STEP_KEEP,
                ),
                parties = (pool.mapNotNull { it.party?.id } + outs.mapNotNull { it.party?.id }).distinct(),
                txnIds = pool.map { it.id } + outs.map { it.id }, amount = out,
            )
        }
        return res
    }

    // ---- 2. many strangers paying in within a day -------------------------------------------------------------------
    private fun fanIn(inp: Input, fam: Familiarity): List<Indicator> {
        val cr = inp.txns.filter { it.dir == Dir.CREDIT && it.source == Source.BANK_SMS && !fam.isOwn(it.party) && !fam.known(it.party, it.t) }.sortedBy { it.t }
        val res = mutableListOf<Indicator>()
        var i = 0
        while (i < cr.size) {
            val win = cr.filter { it.t >= cr[i].t && it.t - cr[i].t <= DAY }
            val distinct = win.map { it.party?.id ?: it.id }.distinct().size
            if (distinct >= 3) {
                res += Indicator(
                    id = "FI:" + cr[i].id, kind = IndKind.FAN_IN, severity = if (distinct >= 5) Severity.HIGH else Severity.MEDIUM,
                    strength = Strength.OBSERVED, t = win.last().t,
                    title = "Payments from $distinct people you don't know",
                    summary = "$distinct unfamiliar senders paid ${Fmt.inr(win.sumOf { it.amount })} into your account within ${Fmt.gap(win.last().t - win.first().t)}.",
                    evidence = win.map { "${Fmt.time(it.t)} · received ${Fmt.inr(it.amount)} from ${who(it.party)}" },
                    why = "Scam money is often split across several victims or several 'collection' accounts and paid into one account before being moved again. " +
                        "Many first-time senders in a short time is one of the signs banks use to spot accounts being used this way.",
                    steps = listOf(
                        "Check whether you expected each of these payments (sales, refunds, friends splitting a bill). If you did, mark the senders as known.",
                        "If you didn't, don't move or withdraw the money: " + STEP_BANK.replaceFirstChar { it.lowercase() },
                        STEP_KEEP,
                    ),
                    parties = win.mapNotNull { it.party?.id }.distinct(), txnIds = win.map { it.id }, amount = win.sumOf { it.amount },
                )
                i += win.size
            } else i++
        }
        return res
    }

    // ---- 3. "I sent it by mistake, please return it" ----------------------------------------------------------------
    private fun returnRequests(inp: Input, fam: Familiarity): List<Indicator> = inp.msgs.filter { MsgKind.REFUND_REQUEST in it.kinds && !it.fromBank }.map { m ->
        val c = inp.txns.filter { it.dir == Dir.CREDIT && it.t in (m.t - 72 * H)..(m.t + H) && !fam.known(it.party, it.t) }.minByOrNull { abs(m.t - it.t) }
        val other = m.mentions.filter { men -> c?.party == null || (men != c.party.id && !(men.startsWith("ph:") && men.removePrefix("ph:") == c.party.phone)) }
        val sentBack = inp.txns.filter { tx ->
            tx.dir == Dir.DEBIT && tx.t in m.t..(m.t + 72 * H) && tx.party != null &&
                (tx.party.id in m.mentions || (tx.party.phone != null && "ph:" + tx.party.phone in m.mentions))
        }
        val fake = c?.source == Source.UNVERIFIED_SMS
        val ev = buildList {
            if (c != null) add("${Fmt.time(c.t)} · ${Fmt.inr(c.amount)} credited from ${who(c.party)}" + if (fake) " (this 'alert' came from a mobile number, not your bank)" else "")
            add("${Fmt.time(m.t)} · message from ${maskSender(m.sender)}: ${snippet(m.body)}")
            if (other.isNotEmpty()) add("It asks you to pay ${other.joinToString { mentionLabel(it) }}" + if (c?.party != null) ", not the account the money came from." else ".")
            sentBack.forEach { add("${Fmt.time(it.t)} · you sent ${Fmt.inr(it.amount)} to ${who(it.party)}") }
        }
        Indicator(
            id = "RR:" + m.id, kind = IndKind.RETURN_REQUEST, severity = if (c != null || sentBack.isNotEmpty()) Severity.HIGH else Severity.MEDIUM,
            strength = if (c?.source == Source.BANK_SMS) Strength.OBSERVED else Strength.UNVERIFIED, t = m.t,
            title = if (fake) "A 'mistaken payment' that may not exist" else "Asked to send back money you didn't expect",
            summary = if (c != null) "${Fmt.inr(c.amount)} arrived from ${who(c.party)}, and ${Fmt.gap(abs(m.t - c.t))} later a stranger asked for it back" +
                (if (other.isNotEmpty() && c.party != null) ", to a different account." else ".") else "A stranger says they paid you by mistake and asks you to send it back.",
            evidence = ev,
            why = "A common trick: someone sends money (often taken from a scam victim), or just a fake credit SMS, then asks you to 'return' it to another account. " +
                "If you pay, you become the link that moves the stolen money and your account can be reported or frozen. Genuine mistaken transfers are reversed by the banks, not by you.",
            steps = buildList {
                if (sentBack.isNotEmpty()) add("You already sent money: contact your bank now, report it at cybercrime.gov.in or on 1930, and keep every message.")
                if (fake) add("Check your balance in your bank's official app: the 'credit' may never have happened.")
                add("Don't send the money back yourself, especially not to a different UPI ID, number or account.")
                add("Tell the person to ask their own bank for a reversal. Banks handle genuine mistaken transfers between themselves.")
                add(STEP_BANK + " Report the unexpected credit.")
                add(STEP_CHAKSHU)
            },
            parties = listOfNotNull(c?.party?.id) + other, txnIds = listOfNotNull(c?.id) + sentBack.map { it.id }, msgIds = listOf(m.id), amount = c?.amount,
        )
    }

    // ---- 4. credit "alerts" from personal numbers -------------------------------------------------------------------
    private fun fakeCredits(inp: Input): List<Indicator> = inp.txns.filter { it.dir == Dir.CREDIT && it.source == Source.UNVERIFIED_SMS }.map { t ->
        val notMine = t.accountLast4 != null && inp.profile.accounts.isNotEmpty() && inp.profile.accounts.none { it.last4 == t.accountLast4 }
        val m = inp.msgs.firstOrNull { it.id == t.msgId }
        Indicator(
            id = "FC:" + t.id, kind = IndKind.FAKE_CREDIT_SMS, severity = Severity.HIGH, strength = Strength.UNVERIFIED, t = t.t,
            title = "Credit message from a mobile number",
            summary = "A message claiming ${Fmt.inr(t.amount)} was credited to your account came from ${maskSender(t.sender)}, not from a bank sender ID.",
            evidence = listOfNotNull(
                "${Fmt.time(t.t)} · from ${maskSender(t.sender)}: ${snippet(m?.body ?: "")}",
                "Bank alerts come from sender IDs such as AX-HDFCBK or JM-SBIINB, not from a personal mobile number.",
                if (notMine) "It names account ending ${t.accountLast4}, which is not one of the accounts you saved." else null,
            ),
            why = "Fake credit SMS are sent to make you believe money arrived, followed by a call or message asking you to 'return' it. " +
                "Nothing arrived, so anything you send is your own money, or you end up forwarding someone else's stolen money.",
            steps = listOf(
                "Check your balance in your bank's official app or net banking before doing anything.",
                "Don't send any money back and don't click links in the message.",
                STEP_CHAKSHU,
            ),
            txnIds = listOf(t.id), msgIds = listOf(t.msgId), amount = t.amount,
        )
    }

    // ---- 5. "earn from home by processing payments" -----------------------------------------------------------------
    private fun recruitment(inp: Input, found: List<Indicator>): List<Indicator> = inp.msgs.filter { MsgKind.RECRUITMENT in it.kinds && !it.fromBank }.map { m ->
        val followed = found.filter { it.kind == IndKind.RECEIVE_FORWARD && it.t in m.t..(m.t + 7 * DAY) }
        Indicator(
            id = "RC:" + m.id, kind = IndKind.RECRUITMENT, severity = if (followed.isNotEmpty()) Severity.HIGH else Severity.MEDIUM,
            strength = Strength.INFERRED, t = m.t,
            title = "Offer to use your account for payments",
            summary = "A message from ${maskSender(m.sender)} offers money for work that involves receiving or moving payments." +
                if (followed.isNotEmpty()) " Money then passed through your account." else "",
            evidence = listOf("${Fmt.time(m.t)} · ${snippet(m.body)}") + followed.map { "${Fmt.time(it.t)} · ${it.summary}" },
            why = "Paying people to receive money and pass it on, or to 'rent' their account, UPI ID or SIM, is how mule networks recruit. " +
                "The money is usually stolen from scam victims, and the account that moved it is the one banks and police trace first.",
            steps = listOf(
                "Don't reply, and don't accept any money for 'processing' or 'tasks'.",
                "Never let anyone else use your account, UPI ID, debit card or SIM for their payments, whatever they pay.",
                STEP_CHAKSHU, "Report job and task scams at cybercrime.gov.in.",
            ),
            msgIds = listOf(m.id),
        )
    }

    // ---- 6. KYC / OTP / "digital arrest" messages -------------------------------------------------------------------
    private fun phishing(inp: Input): List<Indicator> = inp.msgs.filter { MsgKind.PHISHING in it.kinds && !it.fromBank && MsgKind.RECRUITMENT !in it.kinds }.map { m ->
        Indicator(
            id = "PH:" + m.id, kind = IndKind.PHISHING, severity = Severity.MEDIUM, strength = Strength.INFERRED, t = m.t,
            title = "Message asking for details or threatening your account",
            summary = "${maskSender(m.sender).replaceFirstChar { it.uppercase() }} sent a message that pressures you about your account, KYC, an OTP or a legal case.",
            evidence = listOf("${Fmt.time(m.t)} · ${snippet(m.body)}"),
            why = "Banks, police and courts never ask for an OTP, PIN, password or a payment through an SMS link or call. These messages are used to take over accounts, " +
                "and taken-over accounts are then used to move scam money.",
            steps = listOf("Don't open the link or call back the number in the message.", "Never share an OTP, PIN or password with anyone.", "Check anything about your account only in your bank's official app.", STEP_CHAKSHU),
            msgIds = listOf(m.id),
        )
    }

    // ---- 7. bank security notices the user didn't confirm -----------------------------------------------------------
    private fun accountAccess(inp: Input, fam: Familiarity): List<Indicator> = inp.sec.filter { it.id !in inp.confirmedSec }.map { s ->
        val after = inp.txns.filter { it.dir == Dir.DEBIT && it.t in s.t..(s.t + 48 * H) && (it.channel == Channel.ATM || !fam.known(it.party, it.t)) }
        val what = when (s.kind) {
            SecKind.NEW_DEVICE_LOGIN -> "A new device signed in to your bank"
            SecKind.CREDENTIAL_CHANGE -> "Your bank password or PIN was changed"
            SecKind.BENEFICIARY_ADDED -> "A new payee was added to your account"
            SecKind.CONTACT_DETAILS_CHANGED -> "Your bank contact details were changed"
        }
        Indicator(
            id = "AA:" + s.id, kind = IndKind.ACCOUNT_ACCESS, severity = if (after.isNotEmpty()) Severity.HIGH else Severity.MEDIUM,
            strength = Strength.OBSERVED, t = s.t, title = what,
            summary = "$what at ${Fmt.clock(s.t)}." + if (after.isNotEmpty()) " Money left the account ${Fmt.gap(after.first().t - s.t)} later." else " If this wasn't you, someone else may have access.",
            evidence = listOf("${Fmt.time(s.t)} · ${snippet(s.text)}") + after.map(::outLine),
            why = "Mule networks also use accounts they have taken over: they sign in from their own phone, add a payee and move money through it. " +
                "A security notice you didn't trigger is the earliest warning you get.",
            steps = listOf(
                "If this wasn't you: change your net-banking password and UPI PIN in the official app now.",
                STEP_BANK + " Ask them to block access and check recent logins.",
                "Never share an OTP: anyone asking for one is not your bank.",
                "If it was you, tap \"This was me\" so it stops counting.",
            ),
            txnIds = after.map { it.id }, msgIds = listOf(s.msgId), amount = after.sumOf { it.amount }.takeIf { it > 0 },
        )
    }

    // ---- 8. card or ATM used far from the phone ---------------------------------------------------------------------
    private fun impossibleTravel(inp: Input): List<Indicator> = inp.txns.filter { it.source == Source.BANK_SMS && it.place != null && (it.channel == Channel.ATM || it.channel == Channel.CARD) }.mapNotNull { t ->
        val city = Geo.byName(t.place!!) ?: return@mapNotNull null
        val loc = inp.locs.filter { abs(it.t - t.t) <= H }.minByOrNull { abs(it.t - t.t) } ?: return@mapNotNull null
        val km = Geo.km(loc.lat, loc.lon, city.lat, city.lon)
        if (km < 250) return@mapNotNull null
        val near = Geo.nearest(loc.lat, loc.lon)
        val what = if (t.channel == Channel.ATM) "ATM withdrawal" else "card payment"
        Indicator(
            id = "IT:" + t.id, kind = IndKind.IMPOSSIBLE_TRAVEL, severity = Severity.HIGH, strength = Strength.OBSERVED, t = t.t,
            title = "Your card used far from your phone",
            summary = "A ${Fmt.inr(t.amount)} $what in ${city.name} while this phone was near ${near.first.name}, about ${km.roundToInt()} km away.",
            evidence = listOf(
                "${Fmt.time(t.t)} · $what of ${Fmt.inr(t.amount)} in ${city.name} (from your bank's SMS)",
                "${Fmt.time(loc.t)} · this phone was near ${near.first.name}" + (if (loc.demo) " (demo location)" else "") + ", ${km.roundToInt()} km from ${city.name}",
            ),
            why = "Unless someone you trust has your card, this means your card or account details are being used by someone else. " +
                "Cloned cards and taken-over accounts are a common way mule networks cash out stolen money.",
            steps = listOf("Block the card in your bank's app now.", STEP_BANK + " Report an unauthorised transaction.", "Change your card PIN and UPI PIN.", STEP_1930),
            txnIds = listOf(t.id), amount = t.amount,
        )
    }

    // ---- 10. money with a contact the user chose to stop dealing with (monitoring after a plan) ----------------------
    private fun stoppedContacts(inp: Input): List<Indicator> = inp.txns.filter { t ->
        t.source == Source.BANK_SMS && t.t > inp.planAt && t.party != null &&
            (t.party.id in inp.stopped || (t.party.phone != null && "ph:" + t.party.phone.takeLast(10) in inp.stopped))
    }.map { t ->
        val paid = t.dir == Dir.DEBIT
        Indicator(
            id = "SC:" + t.id, kind = IndKind.STOPPED_CONTACT, severity = if (paid) Severity.HIGH else Severity.MEDIUM, strength = Strength.OBSERVED, t = t.t,
            title = if (paid) "You paid a contact on your stop list" else "Money from a contact on your stop list",
            summary = if (paid) "${Fmt.inr(t.amount)} went to ${who(t.party)}, whom you planned to stop paying on ${Fmt.time(inp.planAt)}."
                else "${who(t.party)} sent you ${Fmt.inr(t.amount)} after you put them on your stop list. Don't pass it on.",
            evidence = listOf(
                "${Fmt.time(t.t)} · " + (if (paid) "sent ${Fmt.inr(t.amount)} to ${who(t.party)}" else "received ${Fmt.inr(t.amount)} from ${who(t.party)}"),
                "${Fmt.time(inp.planAt)} · you added them to your stop list in the escape simulator",
            ),
            why = "Your plan was to stop all money with this contact because they were part of a flagged pattern. " +
                (if (paid) "A new payment means the pattern may be continuing, or someone may be pressuring you."
                else "Money arriving again is the first half of the same pattern: if you pass it on, the path opens again."),
            steps = buildList {
                if (paid) add("If you didn't make this payment, your account may not be under your control: change your UPI PIN and password in the official app.")
                else add("Don't send on or withdraw this money. Ask your bank to return it to the sender.")
                add("Block them in your UPI app and on your phone.")
                add(STEP_BANK)
                add(STEP_1930)
            },
            parties = listOfNotNull(t.party?.id), txnIds = listOf(t.id), amount = t.amount,
        )
    }

    // ---- 9. far more money than usual from strangers ----------------------------------------------------------------
    private fun spike(inp: Input, fam: Familiarity, found: List<Indicator>): List<Indicator> {
        val verified = inp.txns.filter { it.dir == Dir.CREDIT && it.source == Source.BANK_SMS }
        val recent = verified.filter { it.t in (inp.now - DAY)..inp.now && !fam.known(it.party, it.t) }
        val inflow = recent.sumOf { it.amount }
        if (recent.isEmpty() || inflow < 25_000) return emptyList()
        val daily = (1..30).map { k -> verified.filter { it.t in (inp.now - (k + 1) * DAY) until (inp.now - k * DAY) }.sumOf { it.amount } }.sorted()
        val median = daily[daily.size / 2]
        val covered = found.any { f -> (f.kind == IndKind.RECEIVE_FORWARD || f.kind == IndKind.FAN_IN) && f.txnIds.any { id -> recent.any { it.id == id } } }
        if (covered || inflow <= 5 * median) return emptyList()
        return listOf(Indicator(
            id = "SP:" + recent.first().id, kind = IndKind.SPIKE, severity = Severity.LOW, strength = Strength.INFERRED, t = recent.last().t,
            title = "More money than usual from people you don't know",
            summary = "${Fmt.inr(inflow)} arrived from unfamiliar senders in the last 24 hours; on a typical day you receive ${Fmt.inr(median)}.",
            evidence = recent.map { "${Fmt.time(it.t)} · received ${Fmt.inr(it.amount)} from ${who(it.party)}" },
            why = "A sudden jump in money from new senders is worth a second look. On its own it is often harmless (a sale, a refund, a gift).",
            steps = listOf("If you expected these payments, mark the senders as known.", "If you didn't, don't move the money and ask your bank about it."),
            parties = recent.mapNotNull { it.party?.id }.distinct(), txnIds = recent.map { it.id }, amount = inflow,
        ))
    }
}
