package id.agent.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import id.agent.app.ui.theme.LocalAgentPalette

/**
 * Indikator "sedang berpikir" yang halus: orb berdenyut dengan gradien aksen,
 * tiga titik memantul, dan teks status yang berkedip lembut.
 */
@Composable
fun ThinkingIndicator(
    status: String = "Sedang berpikir…",
    modifier: Modifier = Modifier
) {
    val p = LocalAgentPalette.current
    val transition = rememberInfiniteTransition(label = "thinking")
    val pulse by transition.animateFloat(
        initialValue = 0.92f, targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    val shimmer by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmer"
    )
    val dots = List(3) { i ->
        val phase by transition.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(900, delayMillis = i * 180, easing = LinearEasing), RepeatMode.Reverse
            ),
            label = "dot$i"
        )
        phase
    }

    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.glass)
            .border(1.dp, p.accent.copy(alpha = 0.22f), shape)
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Orb berdenyut
            Box(
                Modifier
                    .size(34.dp)
                    .scale(pulse)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(p.accent, p.accentSecond, p.accent.copy(alpha = 0.7f)),
                            start = androidx.compose.ui.geometry.Offset(shimmer * 60f, 0f),
                            end = androidx.compose.ui.geometry.Offset(shimmer * 60f + 60f, 60f)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text("✦", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.alpha(0.75f + shimmer * 0.25f)
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
                    dots.forEach { ph ->
                        Box(
                            Modifier
                                .padding(end = 4.dp)
                                .size(6.dp)
                                .scale(0.7f + ph * 0.5f)
                                .clip(CircleShape)
                                .background(p.accent.copy(alpha = 0.45f + ph * 0.55f))
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Agent sedang bekerja", style = MaterialTheme.typography.labelSmall, color = p.muted)
                }
            }
        }
    }
}

/** Baris status tipis (mis. "Langkah 3: menghubungi model…") di bawah header chat. */
@Composable
fun StatusRibbon(text: String, modifier: Modifier = Modifier) {
    val p = LocalAgentPalette.current
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(p.accent.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(p.accentSecond))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = p.accent, maxLines = 1)
    }
}
