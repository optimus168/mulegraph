package xyz.mulegraph.shield.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import xyz.mulegraph.shield.core.CaseFile
import xyz.mulegraph.shield.core.Dir
import xyz.mulegraph.shield.core.Fmt
import xyz.mulegraph.shield.core.Items
import xyz.mulegraph.shield.core.Level
import xyz.mulegraph.shield.core.Links
import xyz.mulegraph.shield.core.Simulator
import xyz.mulegraph.shield.core.Stage
import xyz.mulegraph.shield.core.Txn
import xyz.mulegraph.shield.core.WhatIf
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.data.Repo
import xyz.mulegraph.shield.export.CaseExport

fun plural(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"

fun levelLabel(l: Level) = when (l) { Level.LOW -> "Low"; Level.REVIEW -> "Needs a look"; Level.HIGH -> "High" }

fun txnTitle(t: Txn, txns: List<Txn>) = "${Fmt.inr(t.amount)} " + when {
    t.channel == xyz.mulegraph.shield.core.Channel.ATM -> "cash withdrawal" + (t.place?.let { " in $it" } ?: "")
    t.dir == Dir.CREDIT -> "from " + (t.party?.let { Links.label(it.id, txns) } ?: "an unnamed sender")
    else -> "to " + (t.party?.let { Links.label(it.id, txns) } ?: "an unnamed payee")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecoverScreen(repo: Repo, s: AppState, nav: Nav, open: (String) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        SecondaryTabRow(selectedTabIndex = nav.page) {
            listOf("Simulate", "Checklist", "Review").forEachIndexed { i, t ->
                Tab(selected = nav.page == i, onClick = { nav.page = i }, text = { Text(t) })
            }
        }
        when (nav.page) {
            0 -> SimulatePage(repo, s, nav, open)
            1 -> ChecklistPage(repo, s, nav)
            else -> ReviewPage(repo, s, nav)
        }
    }
}

// ---- Simulate -------------------------------------------------------------------------------------------------------------

@Composable
private fun SimulatePage(repo: Repo, s: AppState, nav: Nav, open: (String) -> Unit) {
    val inp = remember(s) { s.simInput() }
    var what by remember { mutableStateOf(nav.seed ?: s.plan?.what ?: WhatIf()) }
    LaunchedEffect(nav.seed) { nav.seed?.let { what = it; nav.seed = null } }
    val res = remember(inp, what) { Simulator.run(inp, what) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Header("Escape simulator", "Try safe steps in a sandbox and see which future risks they could reduce. Nothing here changes your history, blocks anyone or contacts your bank.")
        }
        if (inp.open.isEmpty()) {
            item {
                SectionCard("Nothing to simulate") {
                    Muted("There are no open alerts. To try the simulator, play a demo story in Settings → Demo, for example the wrong-transfer refund trap.")
                }
            }
            return@LazyColumn
        }
        item { Situation(res) }
        item { Actions(inp, what) { what = it } }
        item { Compare(res) }
        if (res.steps.isNotEmpty()) item { StepByStep(res) }
        item { Changes(res) }
        item { Outcomes(res, open) }
        item { Assumptions(res) }
        item {
            SectionCard {
                Button(onClick = { repo.launch { savePlan(what, res) }; nav.page = 1 }, enabled = !what.isEmpty, modifier = Modifier.fillMaxWidth()) {
                    Text(if (s.plan == null) "Save as my plan" else "Update my plan")
                }
                Muted("Saving turns these actions into your checklist and watches for new money with the contacts you chose. It doesn't block anyone or contact your bank: you do those steps yourself.")
                if (s.plan != null) Muted("Current plan saved ${Fmt.time(s.plan.t)}.")
            }
        }
        if (s.runs.isNotEmpty()) item { Runs(s) }
    }
}

@Composable
private fun Situation(res: Simulator.Result) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Muted("Projected future exposure")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(levelLabel(res.levelBefore), levelColor(res.levelBefore))
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, "with these actions", Modifier.padding(horizontal = 8.dp).size(18.dp))
                    Pill(levelLabel(res.levelAfter), levelColor(res.levelAfter))
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Muted("History")
                Pill(levelLabel(res.history), levelColor(res.history))
            }
        }
        Muted("Future exposure is what could still happen from here. History is what already happened: it stays the same in every scenario.")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(inp: Simulator.Input, what: WhatIf, set: (WhatIf) -> Unit) {
    val contacts = remember(inp) { Simulator.contacts(inp) }
    val flagged = remember(inp) { Simulator.flagged(inp) }
    val access = inp.open.any(Links::needsSecure)
    SectionCard("Choose actions") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AssistChip(onClick = { set(WhatIf(stop = contacts.map { it.id }.toSet() - inp.done.stop)) }, label = { Text("A: stop contacts") })
            AssistChip(onClick = { set(WhatIf(secure = access && !inp.done.secure, dispute = flagged.map { it.id }.toSet() - inp.done.dispute)) }, label = { Text("B + C: secure and dispute") })
            AssistChip(onClick = { set(Simulator.combined(inp)) }, label = { Text("E: combined plan") })
            AssistChip(onClick = { set(WhatIf()) }, label = { Text("Clear") })
        }
        ActHeader(Simulator.Act.STOP, "Don't pay them again or pass on money they send. You block them in your UPI app.")
        if (contacts.isEmpty()) Muted("No flagged contacts.")
        contacts.forEach { c ->
            val done = c.id in inp.done.stop
            CheckRow(
                checked = done || c.id in what.stop, enabled = !done, title = c.label,
                sub = if (done) "Already blocked (reported by you)" else c.roles.joinToString { it.label }.replaceFirstChar { it.uppercase() },
                dot = sevColor(c.severity),
            ) { on -> set(what.copy(stop = if (on) what.stop + c.id else what.stop - c.id)) }
        }
        HorizontalDivider()
        ActHeader(Simulator.Act.SECURE, "New net-banking password and UPI PIN, unknown devices signed out, in your bank's official app.")
        if (!access) Muted("No account-access alerts right now.")
        CheckRow(
            checked = inp.done.secure || what.secure, enabled = !inp.done.secure,
            title = "I'll secure my account", sub = if (inp.done.secure) "Already done (reported by you)" else "Customer-reported: the app can't verify it",
        ) { on -> set(what.copy(secure = on)) }
        HorizontalDivider()
        ActHeader(Simulator.Act.DISPUTE, "Your statement to the bank. The transaction stays exactly as it is.")
        if (flagged.isEmpty()) Muted("No flagged bank transactions.")
        flagged.forEach { t ->
            val done = t.id in inp.done.dispute
            CheckRow(
                checked = done || t.id in what.dispute, enabled = !done, title = txnTitle(t, inp.txns),
                sub = Fmt.time(t.t) + if (done) " · already disputed" else "",
            ) { on -> set(what.copy(dispute = if (on) what.dispute + t.id else what.dispute - t.id)) }
        }
        HorizontalDivider()
        ActHeader(Simulator.Act.REVIEW, "A case file with the evidence, for you to send to your bank.")
        CheckRow(
            checked = inp.done.review || what.review, enabled = !inp.done.review,
            title = "Prepare a review request", sub = if (inp.done.review) "Already sent (reported by you)" else "Disputed links, evidence and your steps, in one file",
        ) { on -> set(what.copy(review = on)) }
    }
}

@Composable
private fun ActHeader(a: Simulator.Act, sub: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Letter(a.letter)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(a.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Muted(sub)
        }
    }
}

@Composable
fun Letter(l: String, c: Color = MaterialTheme.colorScheme.primary) {
    Box(Modifier.size(24.dp).clip(CircleShape).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Text(l, color = c, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CheckRow(checked: Boolean, enabled: Boolean = true, title: String, sub: String, dot: Color? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        if (dot != null) { Box(Modifier.size(8.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(8.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Muted(sub)
        }
    }
}

@Composable
private fun Compare(res: Simulator.Result) {
    val b = res.baseline
    val a = res.scenario
    SectionCard("Today vs with these actions") {
        Bars("Flagged contacts you could still pay", b.contacts, a.contacts)
        Bars("Money paths that could repeat", b.paths, a.paths)
        Bars("Account-access alerts not secured", b.access, a.access)
        Bars("Flagged transactions not raised with the bank", b.unraised, a.unraised)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Legend(MaterialTheme.colorScheme.outline, "Today")
            Legend(MaterialTheme.colorScheme.primary, "With these actions")
        }
        HorizontalDivider()
        Text("History: the same in every scenario", style = MaterialTheme.typography.titleSmall)
        Muted(
            "${b.historyTxns} flagged transaction${if (b.historyTxns == 1) "" else "s"} (${Fmt.inr(b.historyAmount)}) · ${b.openAlerts} open alert${if (b.openAlerts == 1) "" else "s"} · " +
                "bank decision: ${if (b.decided) "recorded" else "none yet"}",
        )
        Muted("The simulator never removes history and can't change what your bank has on record.")
    }
}

@Composable
private fun Bars(label: String, before: Int, after: Int) {
    val max = maxOf(before, after, 1).toFloat()
    val f by animateFloatAsState(after / max, label = "bar")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("$before → $after", fontWeight = FontWeight.Bold, color = if (after < before) Emerald else MaterialTheme.colorScheme.onSurface)
        }
        Bar(before / max, MaterialTheme.colorScheme.outline)
        Bar(f, MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Bar(f: Float, c: Color) {
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))) {
        if (f > 0f) Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(c))
    }
}

@Composable
private fun Legend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(c))
        Spacer(Modifier.width(6.dp))
        Muted(label)
    }
}

@Composable
private fun StepByStep(res: Simulator.Result) {
    SectionCard("Combined plan, step by step") {
        Muted("Each row adds one action to the rows above it.")
        res.steps.forEach { st ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(st.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Muted("contacts ${st.metrics.contacts} · paths ${st.metrics.paths} · access ${st.metrics.access} · not raised ${st.metrics.unraised}")
                }
                Pill(levelLabel(st.level), levelColor(st.level))
            }
        }
    }
}

@Composable
private fun Changes(res: Simulator.Result) {
    SectionCard("What changes, and why") {
        if (res.changes.isEmpty()) Muted("Pick actions above to see what they could change.")
        res.changes.forEachIndexed { i, c ->
            if (i > 0) HorizontalDivider()
            Row(verticalAlignment = Alignment.Top) {
                Letter(c.act.letter)
                Spacer(Modifier.width(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${c.area}: ${c.item}", style = MaterialTheme.typography.titleSmall)
                    Text("${c.before} → ${c.after}", color = Emerald, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Muted("Why: ${c.because} (assumption ${c.assumption + 1})")
                    Muted("Still true: ${c.stillTrue}")
                }
            }
        }
    }
}

@Composable
private fun Outcomes(res: Simulator.Result, open: (String) -> Unit) {
    SectionCard("Alert by alert") {
        res.outcomes.forEachIndexed { i, o ->
            if (i > 0) HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(o.ind.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Pill(o.status.label, when (o.status) { Simulator.Status.MAY_REDUCE -> Emerald; Simulator.Status.PARTLY -> Amber; Simulator.Status.REMAINS -> sevColor(o.ind.severity) })
                }
                if (o.inReview) Pill("Raised with your bank", Violet)
                Text(o.reason, style = MaterialTheme.typography.bodyMedium)
                Muted("Still in your history: ${o.stillTrue}")
                TextButton(onClick = { open(o.ind.id) }, contentPadding = PaddingValues(0.dp)) { Text("Open alert") }
            }
        }
    }
}

@Composable
private fun Assumptions(res: Simulator.Result) {
    SectionCard("Assumptions") {
        res.assumptions.forEach { Numbered(it + 1, Simulator.ASSUMPTIONS[it]) }
    }
}

@Composable
private fun Runs(s: AppState) {
    SectionCard("Saved plans") {
        Muted("Each saved comparison is kept with its inputs, time and engine version, apart from your evidence.")
        s.runs.asReversed().take(5).forEach { r ->
            val acts = listOfNotNull(
                r.what.stop.size.takeIf { it > 0 }?.let { "A×$it" }, "B".takeIf { r.what.secure },
                r.what.dispute.size.takeIf { it > 0 }?.let { "C×$it" }, "D".takeIf { r.what.review },
            ).joinToString(" · ")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${Fmt.time(r.t)} · $acts", style = MaterialTheme.typography.bodyMedium)
                    Muted("${r.engine} · contacts ${r.before.contacts}→${r.after.contacts} · paths ${r.before.paths}→${r.after.paths}" + if (r.demo) " · demo" else "")
                }
                Pill(levelLabel(r.levelBefore), levelColor(r.levelBefore))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.padding(horizontal = 4.dp).size(14.dp))
                Pill(levelLabel(r.levelAfter), levelColor(r.levelAfter))
            }
        }
    }
}

// ---- Checklist ------------------------------------------------------------------------------------------------------------

@Composable
private fun ChecklistPage(repo: Repo, s: AppState, nav: Nav) {
    val items = s.checklist()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var askNote by remember { mutableStateOf<String?>(null) }
    var dispute by remember { mutableStateOf<Txn?>(null) }
    val flagged = remember(s) { Simulator.flagged(s.simInput()) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("Recovery checklist", "Steps you take yourself. Tick them as you go: they are recorded as reported by you and go into your case file.") }
        item {
            val done = items.count { it.done }
            SectionCard {
                Text("$done of ${items.size} steps done", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { done / items.size.toFloat() }, modifier = Modifier.fillMaxWidth())
                if (s.plan == null) {
                    Muted("These are the standard steps. Save a plan in Simulate to add the contacts you chose to stop.")
                    TextButton(onClick = { nav.page = 0 }, contentPadding = PaddingValues(0.dp)) { Text("Open the simulator") }
                } else Muted("From your plan of ${Fmt.time(s.plan.t)}.")
            }
        }
        items(items, key = { it.id }) { ci ->
            Step(ci, s, onTick = { on ->
                when {
                    on && (ci.id == Items.BANK || ci.id == Items.REPORT_1930 || ci.id == Items.REVIEW) -> askNote = ci.id
                    else -> repo.launch { tick(ci.id, on) }
                }
            }) {
                when (ci.id) {
                    Items.SECURE -> {
                        Bullet("In your bank's official app: change your net-banking password and UPI PIN.")
                        Bullet("Sign out devices you don't recognise. Check the mobile number and email registered with the bank.")
                        Bullet("If your card was used: block it in the app and ask for a new one.")
                        Bullet("Never share an OTP, PIN or password, even with someone who says they are from the bank.", Crimson)
                    }
                    Items.BANK -> {
                        Bullet("Use the number on your card or in the bank's official app. Don't search the web for helpline numbers: scammers post fake ones.")
                        Bullet("Say which transactions you don't recognise, and ask for a complaint or reference number.")
                    }
                    Items.DISPUTE -> {
                        if (flagged.isEmpty()) Muted("No flagged bank transactions to dispute.")
                        flagged.forEach { t ->
                            val d = s.disputes.lastOrNull { d -> d.txnId == t.id && d.active }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(txnTitle(t, s.txns), style = MaterialTheme.typography.bodyMedium)
                                    Muted(Fmt.time(t.t) + (d?.let { " · disputed (${it.reason.label})" } ?: ""))
                                }
                                if (d == null) TextButton(onClick = { dispute = t }) { Text("Dispute") }
                                else TextButton(onClick = { repo.launch { withdrawDispute(d.id) } }) { Text("Withdraw") }
                            }
                        }
                    }
                    Items.EVIDENCE -> {
                        Bullet("Don't delete the SMS, chats or call logs.")
                        Bullet("Take screenshots of chats and payment screens.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { scope.launch { CaseExport.sharePdf(ctx, repo) } }) {
                                Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Case file")
                            }
                            OutlinedButton(onClick = { scope.launch { CaseExport.copyText(ctx, repo) } }) {
                                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy text")
                            }
                        }
                    }
                    Items.REVIEW -> {
                        Bullet("Send the case file to your bank by email or at the branch, and ask for an acknowledgement.")
                        FilledTonalButton(onClick = { scope.launch { CaseExport.sharePdf(ctx, repo) } }) {
                            Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share case file")
                        }
                    }
                    Items.REPORT_1930 -> {
                        Bullet("If money was lost, call 1930 or report at cybercrime.gov.in as soon as you can: the sooner, the better the chance of holding the money.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { dial(ctx, "1930") }) { Icon(Icons.Rounded.Phone, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Call 1930") }
                            OutlinedButton(onClick = { openUrl(ctx, "https://cybercrime.gov.in") }) { Text("cybercrime.gov.in") }
                        }
                    }
                    else -> Bullet("Block them in your UPI app and on your phone. Don't reply and don't pay, whatever they say.")
                }
            }
        }
    }
    askNote?.let { id ->
        NoteDialog(
            title = when (id) { Items.REVIEW -> "Case file sent?"; Items.REPORT_1930 -> "Reported?"; else -> "Bank contacted?" },
            text = when (id) {
                Items.REVIEW -> "Mark the review request as sent. If the bank gave you a reference, add it."
                Items.REPORT_1930 -> "If you got an acknowledgement number, add it. It goes into your case file."
                else -> "If the bank gave you a complaint or reference number, add it. It goes into your case file."
            },
            label = "Reference number or note (optional)", confirm = "Mark done",
            onDismiss = { askNote = null },
            onConfirm = { note -> repo.launch { tick(id, true, note) }; askNote = null },
        )
    }
    dispute?.let { t ->
        DisputeDialog("${Fmt.time(t.t)} · ${txnTitle(t, s.txns)}", onDismiss = { dispute = null }) { r, note -> repo.launch { addDispute(t.id, r, note) }; dispute = null }
    }
}

private fun stepTitle(id: String, s: AppState) = when (id) {
    Items.SECURE -> "Secure account access"
    Items.BANK -> "Contact your bank"
    Items.DISPUTE -> "Dispute transactions you don't recognise"
    Items.EVIDENCE -> "Keep the evidence"
    Items.REVIEW -> "Send a review request to your bank"
    Items.REPORT_1930 -> "Report to the cyber-crime helpline"
    else -> "Block " + Links.label(id.removePrefix("block:"), s.txns)
}

@Composable
private fun Step(ci: CheckItem, s: AppState, onTick: (Boolean) -> Unit, body: @Composable () -> Unit) {
    SectionCard {
        Row(
            Modifier.fillMaxWidth().toggleable(value = ci.done, enabled = ci.id != Items.REVIEW || !ci.done, role = Role.Checkbox, onValueChange = onTick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = ci.done, onCheckedChange = null)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(stepTitle(ci.id, s), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Muted(if (ci.done) "Done${ci.at?.let { t -> " " + Fmt.time(t) } ?: ""} · reported by you" else "Not done yet")
            }
        }
        body()
    }
}

// ---- Review -----------------------------------------------------------------------------------------------------------------

@Composable
private fun ReviewPage(repo: Repo, s: AppState, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf<Stage?>(null) }
    val case = remember(s) { CaseFile.build(s.caseInput()) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("Review tracker", "Follow your request to the bank. You record each step; only the bank decides.") }
        item {
            SectionCard("Case file") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.review?.ref ?: "No reference yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (case.demo) Pill("Demo data", Violet)
                }
                if (s.review == null) Muted("A reference is created when you first share the case file or save a plan with a review request.")
                Muted(listOf(
                    plural(s.exposure.open.size, "open alert"), plural(s.disputes.count { it.active }, "disputed transaction"),
                    plural(s.checklist().count { it.done }, "step") + " done", plural(case.evidenceCount, "evidence item"),
                ).joinToString(" · "))
                Muted("Evidence fingerprint: " + case.fingerprint.take(16).chunked(4).joinToString(" ") + "…")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { scope.launch { CaseExport.sharePdf(ctx, repo) } }) {
                        Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share PDF")
                    }
                    OutlinedButton(onClick = { scope.launch { CaseExport.copyText(ctx, repo) } }) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy text")
                    }
                }
                Muted("Prepared by you, not an official finding. It quotes the original SMS and lists your disputes and steps.")
            }
        }
        item {
            SectionCard("Status") {
                val r = s.review
                val reported = s.log.filter { it.done }.minOfOrNull { it.t }
                Stage.entries.forEach { st ->
                    val e = r?.at(st)
                    val doneAt = if (st == Stage.REPORTED) reported else e?.t
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(if (doneAt != null) Icons.Rounded.TaskAlt else Icons.Rounded.RadioButtonUnchecked, null,
                            tint = if (doneAt != null) Emerald else MaterialTheme.colorScheme.outline, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(st.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (doneAt != null) {
                                Muted("${st.done} · ${Fmt.time(doneAt)}")
                                e?.decision?.let { Text(it.label, style = MaterialTheme.typography.bodyMedium) }
                                e?.note?.takeIf { it.isNotBlank() }?.let { Muted("Note: $it") }
                            } else when (st) {
                                Stage.REPORTED -> TextButton(onClick = { nav.page = 1 }, contentPadding = PaddingValues(0.dp)) { Text("Tick steps in the checklist") }
                                Stage.SUBMITTED -> TextButton(onClick = { ask = st }, contentPadding = PaddingValues(0.dp)) { Text("I've sent the case file") }
                                Stage.PENDING -> TextButton(onClick = { ask = st }, enabled = r?.at(Stage.SUBMITTED) != null, contentPadding = PaddingValues(0.dp)) { Text("The bank acknowledged it") }
                                Stage.DECIDED -> TextButton(onClick = { ask = st }, enabled = r?.at(Stage.SUBMITTED) != null, contentPadding = PaddingValues(0.dp)) { Text("Record the bank's decision") }
                            }
                        }
                    }
                }
                if (r?.at(Stage.DECIDED) != null) {
                    Muted("Recorded as told to you by your bank. Your history and the alerts stay as they are: mark alerts as handled yourself when you're satisfied.")
                }
            }
        }
        item {
            SectionCard("What the app can't do") {
                Bullet("It can't remove an account from a bank's list, clear a flag, freeze or unfreeze an account, or reverse a payment. Only your bank or the police can.", Amber)
                Bullet("It never marks a case as resolved by itself. Every status here is what you recorded.", Amber)
                Bullet("It never asks for passwords, PINs, OTPs or card numbers.", Amber)
            }
        }
    }
    when (ask) {
        Stage.SUBMITTED -> NoteDialog("Case file sent?", "Mark the review request as sent. If the bank gave you a reference, add it.", "Reference number or note (optional)", "Mark sent",
            onDismiss = { ask = null }) { note -> repo.launch { tick(Items.REVIEW, true, note) }; ask = null }
        Stage.PENDING -> NoteDialog("Bank acknowledged it?", "Record that the bank confirmed it is reviewing your request. Add the ticket or reference number if you have one.",
            "Bank reference (optional)", "Record", onDismiss = { ask = null }) { note -> repo.launch { recordStage(Stage.PENDING, note) }; ask = null }
        Stage.DECIDED -> DecisionDialog(onDismiss = { ask = null }) { d, note -> repo.launch { recordStage(Stage.DECIDED, note, d) }; ask = null }
        else -> Unit
    }
}
