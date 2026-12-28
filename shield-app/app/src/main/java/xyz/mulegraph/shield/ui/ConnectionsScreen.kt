package xyz.mulegraph.shield.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mulegraph.shield.core.Connections
import xyz.mulegraph.shield.core.Fmt
import xyz.mulegraph.shield.core.Severity
import xyz.mulegraph.shield.core.Strength
import xyz.mulegraph.shield.core.WhatIf
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.data.Repo
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private fun nodeColor(n: Connections.Node, neutral: Color) = when {
    n.severity == Severity.HIGH -> Crimson
    n.severity == Severity.MEDIUM -> Amber
    n.severity == Severity.LOW -> Cyan
    n.known -> Emerald
    else -> neutral
}

@Composable
fun ConnectionsScreen(repo: Repo, s: AppState, open: (String) -> Unit, nav: Nav) {
    val nodes = remember(s) { Connections.build(s.exposure.open, s.txns, s.msgs, s.profile, s.plan?.what?.stop.orEmpty()) }
    var sel by remember { mutableStateOf<String?>(null) }
    var know by remember { mutableStateOf<Connections.Node?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("My connections", "Everyone around your account that the messages on this phone show. Tap someone to see why they are here.") }
        if (nodes.isEmpty()) {
            item { SectionCard { Muted("No connections yet. They appear as bank SMS arrive. To try it, play a demo story in Settings → Demo.") } }
        } else {
            item {
                SectionCard {
                    Graph(nodes.filter { it.direct }.take(8) + nodes.filterNot { it.direct }.take(6), sel) { sel = it }
                    Legend()
                }
            }
            nodes.firstOrNull { it.id == sel }?.let { n -> item(key = "detail") { Detail(s, n, open, onKnow = { know = n }, simulate = { nav.simulate((s.plan?.what ?: WhatIf()) + WhatIf(stop = setOf(n.id))) }) } }
            item { ListTitle("Everyone", nodes.size) }
            items(nodes, key = { it.id }) { n -> NodeRow(n, n.id == sel) { sel = n.id } }
        }
    }
    know?.let { n ->
        KnowDialog(n.label, onDismiss = { know = null }) { r, note -> repo.launch { trustWith(n.id, r, note) }; know = null }
    }
}

@Composable
private fun Graph(nodes: List<Connections.Node>, sel: String?, onSel: (String?) -> Unit) {
    val tm = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val neutral = cs.outline
    val label = TextStyle(fontSize = 10.sp, color = cs.onSurfaceVariant)
    val you = TextStyle(fontSize = 12.sp, color = cs.onPrimary, fontWeight = FontWeight.Bold)
    val flagged = nodes.count { it.severity != null }
    BoxWithConstraints(Modifier.fillMaxWidth().height(330.dp)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val pos = remember(nodes, w, h) {
            val c = Offset(w / 2, h / 2)
            val r1 = minOf(w, h) * 0.27f
            val r2 = minOf(w, h) * 0.43f
            val direct = nodes.filter { it.direct }
            val linked = nodes.filterNot { it.direct }
            buildMap {
                // direct contacts half a step off the vertical, linked ones on it, so a linked node never sits behind a direct one
                direct.forEachIndexed { i, n -> val a = -PI / 2 + 2 * PI * (i + 0.5) / direct.size; put(n.id, c + Offset((cos(a) * r1).toFloat(), (sin(a) * r1).toFloat())) }
                linked.forEachIndexed { i, n -> val a = -PI / 2 + 2 * PI * i / linked.size; put(n.id, c + Offset((cos(a) * r2).toFloat(), (sin(a) * r2 * 0.92f).toFloat())) }
            }
        }
        val maxAmt = nodes.maxOfOrNull { it.inAmount + it.outAmount }?.takeIf { it > 0 } ?: 1.0
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(pos) {
                    detectTapGestures { p ->
                        val hit = pos.minByOrNull { (it.value - p).getDistance() }?.takeIf { (it.value - p).getDistance() < 34.dp.toPx() }?.key
                        onSel(hit)
                    }
                }
                .semantics { contentDescription = "Graph of ${nodes.size} connections around you, $flagged flagged. The same people are listed below." },
        ) {
            val c = Offset(size.width / 2, size.height / 2)
            for (n in nodes) {
                val p = pos[n.id] ?: continue
                val col = nodeColor(n, neutral)
                if (n.direct) {
                    val wpx = 1.5.dp.toPx() + 4.dp.toPx() * sqrt(((n.inAmount + n.outAmount) / maxAmt).toFloat())
                    drawLine(col.copy(alpha = 0.55f), c, p, wpx)
                    if ((n.inCount > 0) != (n.outCount > 0)) {      // one-way money: arrow in the direction it moved
                        val from = if (n.outCount > 0) c else p
                        val to = if (n.outCount > 0) p else c
                        val d = to - from
                        val len = d.getDistance().coerceAtLeast(1f)
                        val u = Offset(d.x / len, d.y / len)
                        val mid = from + d * 0.58f
                        val s = 6.dp.toPx()
                        val path = Path().apply {
                            moveTo(mid.x + u.x * s, mid.y + u.y * s)
                            lineTo(mid.x - u.x * s - u.y * s, mid.y - u.y * s + u.x * s)
                            lineTo(mid.x - u.x * s + u.y * s, mid.y - u.y * s - u.x * s)
                            close()
                        }
                        drawPath(path, col)
                    }
                } else {
                    drawLine(col.copy(alpha = 0.5f), c, p, 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
                }
            }
            drawCircle(cs.primary, 24.dp.toPx(), c)
            val yl = tm.measure("You", you)
            drawText(yl, topLeft = Offset(c.x - yl.size.width / 2f, c.y - yl.size.height / 2f))
            for (n in nodes) {
                val p = pos[n.id] ?: continue
                val col = nodeColor(n, neutral)
                val r = (if (n.severity != null) 15 else 12).dp.toPx()
                if (n.id == sel) drawCircle(cs.primary, r + 5.dp.toPx(), p, style = Stroke(3.dp.toPx()))
                drawCircle(cs.surface, r, p)
                drawCircle(col.copy(alpha = if (n.direct) 0.9f else 0.35f), r, p)
                drawCircle(col, r, p, style = Stroke(2.dp.toPx()))
                if (n.stopped) drawLine(cs.onSurface, p + Offset(-r * 0.6f, -r * 0.6f), p + Offset(r * 0.6f, r * 0.6f), 2.5.dp.toPx())
                val text = shortLabel(n.label)
                val l = tm.measure(text, label)
                val x = (p.x - l.size.width / 2f).coerceIn(0f, size.width - l.size.width)
                val above = p.y < c.y - 1f      // lines come from the centre: put the label on the far side of the node
                val y = (if (above) p.y - r - 3.dp.toPx() - l.size.height else p.y + r + 3.dp.toPx()).coerceIn(0f, size.height - l.size.height)
                drawText(l, topLeft = Offset(x, y))
            }
        }
    }
}

private fun shortLabel(l: String) = when {
    l.startsWith("mobile number ending ") -> "Phone …" + l.takeLast(4)
    l.startsWith("account ending ") -> "A/c …" + l.takeLast(4)
    l.length > 16 -> l.take(15) + "…"
    else -> l
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Key(Crimson, "High risk"); Key(Amber, "Needs a look"); Key(Emerald, "You know them"); Key(MaterialTheme.colorScheme.outline, "Not flagged")
        Muted("Solid line: money moved · dashed: named in a message · line through: on your stop list")
    }
}

@Composable
private fun Key(c: Color, t: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(5.dp))
        Muted(t)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Detail(s: AppState, n: Connections.Node, open: (String) -> Unit, onKnow: () -> Unit, simulate: () -> Unit) {
    SectionCard(n.label) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (n.direct) "Direct" else "Linked", Cyan)
            n.severity?.let { Pill(sevLabel(it), sevColor(it)) }
            if (n.known) Pill("You know them", Emerald)
            if (n.stopped) Pill("On your stop list", Crimson)
        }
        Text(n.kind.label, style = MaterialTheme.typography.bodyMedium)
        Muted(if (n.strength == Strength.OBSERVED) "Seen in your bank's SMS." else "Only from the wording of a message: the app can't confirm who they are.")
        if (n.inCount > 0) Text("They paid you ${Fmt.inr(n.inAmount)} in ${n.inCount} transfer${if (n.inCount == 1) "" else "s"}.", style = MaterialTheme.typography.bodyMedium)
        if (n.outCount > 0) Text(
            (if (n.id.startsWith("atm:")) "Cash withdrawn: ${Fmt.inr(n.outAmount)}" else "You paid them ${Fmt.inr(n.outAmount)}") +
                " in ${n.outCount} transaction${if (n.outCount == 1) "" else "s"}.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Muted("First seen ${Fmt.time(n.first)} · last ${Fmt.time(n.last)}")
        s.known.lastOrNull { it.partyId == n.id && n.known }?.let { Muted("You said: ${it.reason.label}" + (it.note.takeIf { x -> x.isNotBlank() }?.let { x -> " ($x)" } ?: "")) }
        n.alerts.mapNotNull { id -> s.indicators.firstOrNull { it.id == id } }.forEach { ind ->
            TextButton(onClick = { open(ind.id) }, contentPadding = PaddingValues(0.dp)) { Text("Alert: ${ind.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (s.canTrust(n.id)) {
            OutlinedButton(onClick = onKnow, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("I know them")
            }
        }
        if (n.severity != null && !n.stopped && !n.id.startsWith("atm:")) {
            Button(onClick = simulate, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Rounded.AltRoute, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Try stopping them in the simulator")
            }
        }
    }
}

@Composable
private fun NodeRow(n: Connections.Node, selected: Boolean, onClick: () -> Unit) {
    val col = nodeColor(n, MaterialTheme.colorScheme.outline)
    Card(
        onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer),
        border = CardDefaults.outlinedCardBorder(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(col))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(n.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted(
                    if (n.direct) listOfNotNull(
                        n.inCount.takeIf { it > 0 }?.let { "in ${Fmt.inr(n.inAmount)}" }, n.outCount.takeIf { it > 0 }?.let { "out ${Fmt.inr(n.outAmount)}" },
                    ).joinToString(" · ") else n.kind.label,
                )
            }
            n.severity?.let { Pill(sevLabel(it), sevColor(it)) } ?: if (n.known) Pill("Known", Emerald) else Unit
        }
    }
}
