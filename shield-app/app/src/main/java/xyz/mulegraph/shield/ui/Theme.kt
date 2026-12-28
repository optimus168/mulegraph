package xyz.mulegraph.shield.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mulegraph.shield.core.Level
import xyz.mulegraph.shield.core.Severity
import xyz.mulegraph.shield.core.Strength

val Cyan = Color(0xFF22D3EE)
val Crimson = Color(0xFFFF3B5C)
val Amber = Color(0xFFFFB02E)
val Violet = Color(0xFFA78BFA)
val Emerald = Color(0xFF34D399)

private val Dark = darkColorScheme(
    primary = Cyan, onPrimary = Color(0xFF04121A), secondary = Color(0xFF67E8F9), tertiary = Amber, error = Crimson,
    secondaryContainer = Color(0xFF123544), onSecondaryContainer = Color(0xFFBDF2FC), primaryContainer = Color(0xFF123544), onPrimaryContainer = Color(0xFFBDF2FC),
    background = Color(0xFF0B1220), onBackground = Color(0xFFE2E8F0), surface = Color(0xFF0F1828), onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF16213A), onSurfaceVariant = Color(0xFF94A3B8), surfaceContainer = Color(0xFF111B2E),
    surfaceContainerHigh = Color(0xFF16213A), outline = Color(0xFF334155), outlineVariant = Color(0xFF1E293B),
)
private val Light = lightColorScheme(
    primary = Color(0xFF0E7490), onPrimary = Color.White, secondary = Color(0xFF0E7490), tertiary = Color(0xFFB45309), error = Color(0xFFDC2626),
    secondaryContainer = Color(0xFFD5F1F7), onSecondaryContainer = Color(0xFF0B4A57), primaryContainer = Color(0xFFD5F1F7), onPrimaryContainer = Color(0xFF0B4A57),
    background = Color(0xFFF4F7FC), onBackground = Color(0xFF0F172A), surface = Color.White, onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE8EEF8), onSurfaceVariant = Color(0xFF475569), surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEFF4FB), outline = Color(0xFFCBD5E1), outlineVariant = Color(0xFFE2E8F0),
)

@Composable
fun ShieldTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

fun sevColor(s: Severity) = when (s) { Severity.HIGH -> Crimson; Severity.MEDIUM -> Amber; Severity.LOW -> Cyan }
fun levelColor(l: Level) = when (l) { Level.HIGH -> Crimson; Level.REVIEW -> Amber; Level.LOW -> Emerald }
fun sevLabel(s: Severity) = when (s) { Severity.HIGH -> "High risk"; Severity.MEDIUM -> "Needs a look"; Severity.LOW -> "Worth knowing" }
fun strengthLabel(s: Strength) = when (s) {
    Strength.OBSERVED -> "Seen in bank SMS"
    Strength.INFERRED -> "Pattern in messages"
    Strength.UNVERIFIED -> "Not from a bank sender"
    Strength.REPORTED -> "Reported by you"
}

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = CardDefaults.outlinedCardBorder(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun Pill(text: String, color: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp),
    ) { Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun Bullet(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Numbered(i: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Text("$i", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 1.dp))
    }
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
