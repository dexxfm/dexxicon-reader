package net.dexxicon.reader.shared.share

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Each network's own mark on its own colour (the owner's decision, 2026-12-05).
private const val X_MARK = "M18.901 1.153h3.68l-8.04 9.19L24 22.846h-7.406l-5.8-7.584-6.638 7.584H.474l8.6-9.83L0 1.154h7.594l5.243 6.932ZM17.61 20.644h2.039L6.486 3.24H4.298Z"
private const val BLUESKY_MARK = "M12 11.2C10.6 8.5 6.9 3.6 4.8 4.9c-1.9 1.2-.2 6.3 2.9 6.9-2.6.6-3.9 2.7-1.7 4.6 2.6 2.2 4.6-.9 6-3.4 1.4 2.5 3.4 5.6 6 3.4 2.2-1.9.9-4-1.7-4.6 3.1-.6 4.8-5.7 2.9-6.9-2.1-1.3-5.8 3.6-7.2 6.3z"
private const val FACEBOOK_MARK = "M13.5 21v-7.5h2.6l.4-3h-3V8.6c0-.9.3-1.5 1.5-1.5h1.6V4.4c-.3 0-1.2-.1-2.3-.1-2.3 0-3.9 1.4-3.9 4v2.2H8v3h2.4V21z"

private val InstagramGround = Brush.linearGradient(
    listOf(Color(0xFFFEDA75), Color(0xFFFA7E1E), Color(0xFFD62976), Color(0xFF962FBF), Color(0xFF4F5BD5)),
    start = Offset(0f, Float.POSITIVE_INFINITY),
    end = Offset(Float.POSITIVE_INFINITY, 0f),
)

/** issue #567 — X, Bluesky, Facebook, Instagram and More, as in the mockup. */
@Composable
fun ShareTargetRow(enabled: Boolean, onShare: (ShareTarget) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ShareTarget.entries.forEach { target ->
            TargetButton(target, enabled) { onShare(target) }
        }
    }
}

@Composable
private fun TargetButton(target: ShareTarget, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val what = if (target == ShareTarget.MORE) "More ways to share" else "Share to ${target.label}"
    Column(
        Modifier
            .width(64.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = what },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val circle = Modifier.size(54.dp).clip(CircleShape)
        val ground = when (target) {
            ShareTarget.X -> circle.background(Color.Black).border(1.dp, colors.outlineVariant, CircleShape)
            ShareTarget.BLUESKY -> circle.background(Color(0xFF1185FE))
            ShareTarget.FACEBOOK -> circle.background(Color(0xFF0866FF))
            ShareTarget.INSTAGRAM -> circle.background(InstagramGround)
            ShareTarget.MORE -> circle.background(colors.surfaceContainerHighest)
        }
        Box(ground, contentAlignment = Alignment.Center) {
            when (target) {
                ShareTarget.X -> Mark(X_MARK, 22)
                ShareTarget.BLUESKY -> Mark(BLUESKY_MARK, 26)
                ShareTarget.FACEBOOK -> Mark(FACEBOOK_MARK, 26)
                ShareTarget.INSTAGRAM -> Canvas(Modifier.size(24.dp)) { instagram() }
                ShareTarget.MORE -> {
                    val dot = colors.onSurface
                    Canvas(Modifier.size(24.dp)) {
                        val r = size.width / 12f
                        listOf(5f, 12f, 19f).forEach { x -> drawCircle(dot, r, Offset(size.width * x / 24f, size.height / 2)) }
                    }
                }
            }
        }
        Text(target.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** A white mark drawn from its 24-unit path. */
@Composable
private fun Mark(path: String, sizeDp: Int) {
    val shape = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(Modifier.size(sizeDp.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) { drawPath(shape, Color.White) }
    }
}

private fun DrawScope.instagram() {
    val unit = size.width / 24f
    val stroke = Stroke(width = 2f * unit)
    drawRoundRect(Color.White, topLeft = Offset(3.5f * unit, 3.5f * unit), size = Size(17f * unit, 17f * unit), cornerRadius = CornerRadius(5f * unit), style = stroke)
    drawCircle(Color.White, radius = 4f * unit, center = Offset(12f * unit, 12f * unit), style = stroke)
    drawCircle(Color.White, radius = 1f * unit, center = Offset(17.2f * unit, 6.8f * unit))
}
