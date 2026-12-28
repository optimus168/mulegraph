package xyz.mulegraph.shield.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.mulegraph.shield.core.Demo
import xyz.mulegraph.shield.core.Fmt
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.Level
import xyz.mulegraph.shield.core.Severity
import xyz.mulegraph.shield.core.Strength
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.data.Repo
import xyz.mulegraph.shield.device.Perms

@Composable
fun HomeScreen(repo: Repo, s: AppState, open: (String) -> Unit, goSettings: () -> Unit, nav: Nav) {
    val demo by repo.demoRunning.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Header(
                if (s.profile.name.isBlank()) "Your account check" else "Hi, ${s.profile.name}",
                "Watches the bank SMS on this phone for signs your account is being used to move someone else's money.",
            )
        }
        demo?.let { id -> item { DemoBanner(Demo.SCENARIOS.firstOrNull { it.id == id }?.title ?: id) } }
        item { ExposureCard(s) }
        if (s.plan != null || s.exposure.open.isNotEmpty()) item { PlanCard(s, nav) }
        item { SourcesRow(s, goSettings) }
        if (s.exposure.open.isEmpty()) item { AllClear(s, goSettings) } else item { ListTitle("Needs your attention", s.exposure.open.size) }
        items(s.exposure.open, key = { it.id }) { IndicatorRow(s, it, isNew = s.plan != null && it.t > s.plan.t) { open(it.id) } }
        if (s.exposure.resolved.isNotEmpty()) {
            item { ListTitle("Marked as handled", s.exposure.resolved.size) }
            items(s.exposure.resolved, key = { "h:" + it.id }) { IndicatorRow(s, it, dim = true) { open(it.id) } }
        }
        item { SafetyCard() }
    }
}

@Composable
private fun DemoBanner(title: String) {
    Surface(shape = RoundedCornerShape(14.dp), color = Violet.copy(alpha = 0.14f), border = BorderStroke(1.dp, Violet.copy(alpha = 0.4f))) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Violet, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("Playing demo: $title. Messages arrive every few seconds.", color = Violet, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun ExposureCard(s: AppState) {
    val e = s.exposure
    val c = levelColor(e.level)
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(e.score, c)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Muted("Potential network exposure")
                Text(
                    when (e.level) { Level.LOW -> "Low exposure"; Level.REVIEW -> "Needs a look"; Level.HIGH -> "High exposure" },
                    color = c, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                )
                Text(
                    when (e.level) {
                        Level.LOW -> "Nothing on this phone looks like your account is moving someone else's money."
                        Level.REVIEW -> "Some messages need a look. Nothing has been decided about you."
                        Level.HIGH -> "Your account shows a pattern used to pass on scam money. Follow the steps in each alert."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("High risk", e.open.count { it.severity == Severity.HIGH }, Crimson)
            Stat("To check", e.open.count { it.severity != Severity.HIGH }, Amber)
            Stat("Handled", e.resolved.size, Emerald)
        }
        if (e.open.isNotEmpty()) {
            val bank = e.open.count { it.strength == Strength.OBSERVED }
            val words = e.open.count { it.strength == Strength.INFERRED }
            val other = e.open.size - bank - words
            Muted(
                "Evidence: " + listOfNotNull(
                    bank.takeIf { it > 0 }?.let { "$it from your bank's SMS" }, words.takeIf { it > 0 }?.let { "$it from message wording" },
                    other.takeIf { it > 0 }?.let { "$it unverified or reported" },
                ).joinToString(" · ") + ". " + when {
                    bank == e.open.size -> "Confidence: higher (bank records)."
                    bank == 0 -> "Confidence: lower (no bank record yet)."
                    else -> "Confidence: mixed."
                },
            )
        }
        Muted("A pattern check on messages on this phone, not a verdict. Only your bank can block, unblock or clear an account.")
    }
}

/** The escape plan at a glance: checklist progress, and alerts that arrived after the plan was saved (monitoring). */
@Composable
private fun PlanCard(s: AppState, nav: Nav) {
    val plan = s.plan
    SectionCard {
        if (plan == null) {
            Text("Find a way out", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Muted("Compare safe steps with today in the escape simulator, then turn them into a checklist. It never changes your history.")
            Button(onClick = { nav.recover(0) }) {
                Icon(Icons.AutoMirrored.Rounded.AltRoute, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open the simulator")
            }
        } else {
            val items = s.checklist()
            val done = items.count { it.done }
            val fresh = s.newSincePlan()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your escape plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (fresh.isNotEmpty()) Pill("${fresh.size} new since your plan", Crimson)
            }
            Text("$done of ${items.size} steps done", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { done / items.size.toFloat() }, modifier = Modifier.fillMaxWidth())
            Muted(
                if (fresh.isEmpty()) "Saved ${Fmt.time(plan.t)}. Shield keeps watching: money with a contact on your stop list raises a new alert."
                else "New activity after your plan (${Fmt.time(plan.t)}). Open the alerts marked New.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { nav.recover(1) }) { Text("Checklist") }
                OutlinedButton(onClick = { nav.recover(0) }) { Text("Simulator") }
                OutlinedButton(onClick = { nav.recover(2) }) { Text("Review") }
            }
        }
    }
}

@Composable
private fun RowScope.Stat(label: String, n: Int, c: Color) {
    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text("$n", color = c, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ScoreRing(score: Int, color: Color) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val sweep by animateFloatAsState(score / 100f * 360f, label = "ring")
    Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 9.dp.toPx()
            val tl = Offset(w / 2, w / 2)
            val sz = Size(size.width - w, size.height - w)
            drawArc(track, 0f, 360f, false, topLeft = tl, size = sz, style = Stroke(w))
            if (sweep > 0f) drawArc(color, -90f, sweep, false, topLeft = tl, size = sz, style = Stroke(w, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$score", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = color)
            Text("of 100", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesRow(s: AppState, goSettings: () -> Unit) {
    val sms = rememberGranted(Perms.SMS)
    val contacts = rememberGranted(Perms.CONTACTS)
    val loc = rememberGranted(Perms.LOCATION)
    val email = s.profile.emailToken.isNotBlank()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SourceChip(Icons.Rounded.Sms, "Bank SMS", sms, goSettings)
        SourceChip(Icons.Rounded.Contacts, "Contacts", contacts && s.profile.useContacts, goSettings)
        SourceChip(Icons.Rounded.LocationOn, "Location", loc && s.profile.useLocation, goSettings)
        SourceChip(Icons.Rounded.Email, "Email alerts", email, goSettings)
    }
}

@Composable
private fun SourceChip(icon: ImageVector, label: String, ok: Boolean, onClick: () -> Unit) {
    val c = if (ok) Emerald else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = c.copy(alpha = 0.10f), border = BorderStroke(1.dp, c.copy(alpha = 0.35f))) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = c, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 13.sp, color = c)
            Spacer(Modifier.width(4.dp))
            Icon(if (ok) Icons.Rounded.Check else Icons.Rounded.Close, if (ok) "on" else "off", tint = c, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun AllClear(s: AppState, goSettings: () -> Unit) {
    val sms = rememberGranted(Perms.SMS)
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Emerald, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text("Nothing to act on", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Muted(
            if (sms) "Shield checks each bank SMS as it arrives. ${s.txns.size} bank transactions checked so far."
            else "Allow SMS access so Shield can check your bank messages.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!sms) Button(onClick = goSettings) { Text("Allow SMS") }
            OutlinedButton(onClick = goSettings) {
                Icon(Icons.Rounded.Science, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Try a demo")
            }
        }
    }
}

@Composable
fun IndicatorRow(s: AppState, ind: Indicator, dim: Boolean = false, isNew: Boolean = false, onClick: () -> Unit) {
    val c = sevColor(ind.severity)
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().alpha(if (dim) 0.6f else 1f),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = CardDefaults.outlinedCardBorder(),
    ) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(c))
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(sevLabel(ind.severity), c)
                    if (isNew) Pill("New", Crimson)
                    if (s.isDemo(ind)) Pill("Demo", Violet)
                    Spacer(Modifier.weight(1f))
                    Muted(Fmt.time(ind.t))
                }
                Text(ind.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(ind.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SafetyCard() {
    val ctx = LocalContext.current
    SectionCard("Stay safe") {
        Bullet("Money you weren't expecting? Don't send it back yourself, even if someone begs. Ask your bank to reverse it.", Amber)
        Bullet("Never let anyone use your account to receive and pass on money, even for a commission. The account can be frozen and you can be held responsible.", Crimson)
        Bullet("Banks, police and courts never ask for an OTP, PIN or password, or ask you to move money to \"keep it safe\".", Cyan)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { dial(ctx, "1930") }) {
                Icon(Icons.Rounded.Phone, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Call 1930")
            }
            OutlinedButton(onClick = { openUrl(ctx, "https://cybercrime.gov.in") }) { Text("cybercrime.gov.in") }
        }
    }
}
