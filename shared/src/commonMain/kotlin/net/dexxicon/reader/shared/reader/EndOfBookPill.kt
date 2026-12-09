package net.dexxicon.reader.shared.reader

import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * issue #583 — "The end · Review & what's next", over the last page of an EPUB or PDF. Readium
 * says nothing when you swipe past the last page, so this is the way on for a swipe reader;
 * a tap on the right edge of the last page goes on too. Shown while [onClick] is set.
 */
@Composable
fun EndOfBookPill(onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = onClick != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut(),
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shadowElevation = einkShadow(6.dp),
            border = einkBorder(),
            modifier = Modifier.clickable(role = Role.Button) { onClick?.invoke() },
        ) {
            Row(Modifier.padding(start = 18.dp, end = 14.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("The end · ", style = MaterialTheme.typography.labelLarge)
                Text("Review & what's next", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.padding(start = 8.dp).size(18.dp))
            }
        }
    }
}
