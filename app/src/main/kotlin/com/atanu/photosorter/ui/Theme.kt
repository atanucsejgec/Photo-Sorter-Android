package com.atanu.photosorter.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The desktop app's colours (its ui/theme.py), so both apps look alike. */
object Colors {
    val bg = Color(0xFF0D1117)
    val panel = Color(0xFF161B22)
    val deep = Color(0xFF0A0E14)
    val raised = Color(0xFF21262D)
    val border = Color(0xFF30363D)
    val borderSoft = Color(0xFF262C36)
    val text = Color(0xFFE6EDF3)
    val muted = Color(0xFF8B949E)
    val accent = Color(0xFF22D3EE)
    val accentDeep = Color(0xFF06B6D4)
    val danger = Color(0xFFF85149)
}

private val scheme = darkColorScheme(
    primary = Colors.accent,
    onPrimary = Colors.bg,
    secondary = Colors.accentDeep,
    background = Colors.bg,
    onBackground = Colors.text,
    surface = Colors.panel,
    onSurface = Colors.text,
    surfaceVariant = Colors.raised,
    onSurfaceVariant = Colors.muted,
    surfaceContainer = Colors.panel,
    surfaceContainerHigh = Colors.raised,
    outline = Colors.border,
    outlineVariant = Colors.borderSoft,
    error = Colors.danger,
)

@Composable
fun PhotoSorterTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

val PanelShape = RoundedCornerShape(12.dp)
val PanelBorder = BorderStroke(1.dp, Colors.borderSoft)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = Colors.muted, style = MaterialTheme.typography.bodyMedium)
}

/** A page's main action (Go, Home). */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick, modifier, enabled = enabled, shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp)) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(onClick, modifier, enabled = enabled, shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Colors.border),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Colors.text),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Text(text)
    }
}
