package xyz.mulegraph.shield.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocalAtm
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.SouthWest
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.mulegraph.shield.core.Channel
import xyz.mulegraph.shield.core.Dir
import xyz.mulegraph.shield.core.Fmt
import xyz.mulegraph.shield.core.Geo
import xyz.mulegraph.shield.core.LocSample
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.Msg
import xyz.mulegraph.shield.core.MsgKind
import xyz.mulegraph.shield.core.Source
import xyz.mulegraph.shield.core.Txn
import xyz.mulegraph.shield.data.AppState

private sealed class Entry(val t: Long, val key: String, val flags: List<Indicator>) {
    class Tx(val tx: Txn, f: List<Indicator>) : Entry(tx.t, "t" + tx.id, f)
    class Sms(val m: Msg, f: List<Indicator>) : Entry(m.t, "m" + m.id, f)
    class Loc(val l: LocSample) : Entry(l.t, "l" + l.t + l.lat, emptyList())
}

@Composable
fun ActivityScreen(s: AppState, open: (String) -> Unit) {
    var flaggedOnly by rememberSaveable { mutableStateOf(false) }
    val all = remember(s.txns, s.msgs, s.exposure) {
        val byTxn = s.exposure.open.flatMap { i -> i.txnIds.map { it to i } }.groupBy({ it.first }, { it.second })
        val byMsg = s.exposure.open.flatMap { i -> i.msgIds.map { it to i } }.groupBy({ it.first }, { it.second })
        val txMsg = s.txns.map { it.msgId }.toHashSet()
        val tx = s.txns.map { Entry.Tx(it, (byTxn[it.id].orEmpty() + byMsg[it.msgId].orEmpty()).distinctBy { i -> i.id }) }
        val ms = s.msgs.filter { it.id !in txMsg && it.kinds.any { k -> k != MsgKind.OTHER && k != MsgKind.TRANSACTION } }
            .map { Entry.Sms(it, byMsg[it.id].orEmpty()) }
        val ls = (if (s.profile.useLocation) s.locs else s.locs.filter { it.demo }).map { Entry.Loc(it) }
        (tx + ms + ls).sortedByDescending { it.t }
    }
    val rows = if (flaggedOnly) all.filter { it.flags.isNotEmpty() } else all
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Header("Activity", "Bank SMS and scam-like messages Shield has read. Amounts and names are as the SMS states them.") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !flaggedOnly, onClick = { flaggedOnly = false }, label = { Text("All (${all.size})") })
                FilterChip(selected = flaggedOnly, onClick = { flaggedOnly = true }, label = { Text("Flagged (${all.count { it.flags.isNotEmpty() }})") })
            }
        }
        if (rows.isEmpty()) item {
            SectionCard {
                Text(if (flaggedOnly) "Nothing flagged" else "No bank SMS yet", style = MaterialTheme.typography.titleMedium)
                Muted("New bank SMS appear here as they arrive. In Settings you can check the last 30 days of SMS or play a demo.")
            }
        }
        items(rows, key = { it.key }) { e ->
            when (e) {
                is Entry.Tx -> TxRow(e, open)
                is Entry.Sms -> SmsRow(e, open)
                is Entry.Loc -> LocRow(e)
            }
        }
    }
}

@Composable
private fun RowCard(flag: Indicator?, open: (String) -> Unit, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = flag != null) { flag?.let { open(it.id) } },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = CardDefaults.outlinedCardBorder(),
    ) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TxRow(e: Entry.Tx, open: (String) -> Unit) {
    val t = e.tx
    val credit = t.dir == Dir.CREDIT
    val tone = if (credit) Emerald else Amber
    val flag = e.flags.maxByOrNull { it.severity }
    RowCard(flag, open) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(tone.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(
                    when { t.channel == Channel.ATM -> Icons.Rounded.LocalAtm; credit -> Icons.Rounded.SouthWest; else -> Icons.Rounded.NorthEast },
                    if (credit) "money in" else "money out", tint = tone,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    t.party?.label ?: if (t.channel == Channel.ATM) "Cash withdrawal" else if (credit) "Money received" else "Money sent",
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Muted(listOfNotNull(Fmt.time(t.t), t.channel.name, t.accountLast4?.let { "A/c XX$it" }, t.place).joinToString(" · "))
                if (t.source == Source.UNVERIFIED_SMS || t.demo || flag != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (t.source == Source.UNVERIFIED_SMS) Pill("Not from a bank", Crimson)
                        if (t.demo) Pill("Demo", Violet)
                        flag?.let { Pill(kindLabel(it.kind), sevColor(it.severity)) }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Text((if (credit) "+" else "−") + Fmt.inr(t.amount), color = if (credit) Emerald else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun LocRow(e: Entry.Loc) {
    val (city, km) = Geo.nearest(e.l.lat, e.l.lon)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.LocationOn, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Muted(
            "${Fmt.time(e.l.t)} · phone location noted: " + (if (km <= 60) "near ${city.name}" else "%.2f, %.2f".format(e.l.lat, e.l.lon)) +
                if (e.l.demo) " (demo)" else "",
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmsRow(e: Entry.Sms, open: (String) -> Unit) {
    val m = e.m
    val flag = e.flags.maxByOrNull { it.severity }
    val tone = flag?.let { sevColor(it.severity) } ?: MaterialTheme.colorScheme.onSurfaceVariant
    RowCard(flag, open) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(tone.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(if (MsgKind.SECURITY in m.kinds) Icons.Rounded.Lock else Icons.Rounded.Sms, null, tint = tone)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(msgLabel(m.kinds), fontWeight = FontWeight.Medium)
                Muted(Fmt.time(m.t) + " · from " + maskSender(m.sender))
                val body = Fmt.maskDigits(m.body)
                Text(if (body.length > 160) body.take(159) + "…" else body, style = MaterialTheme.typography.bodySmall)
                if (m.demo || flag != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (m.demo) Pill("Demo", Violet)
                        flag?.let { Pill(kindLabel(it.kind), sevColor(it.severity)) }
                    }
                }
            }
        }
    }
}
