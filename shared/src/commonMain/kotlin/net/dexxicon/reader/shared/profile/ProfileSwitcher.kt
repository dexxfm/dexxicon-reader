package net.dexxicon.reader.shared.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.profile.Profile

/** What stands under a name in "Who's reading?". */
internal fun switcherNote(profile: Profile, active: Boolean, atStart: Boolean): String = when {
    active && !atStart -> "Reading now"
    active -> "Used last"
    profile.locked -> "PIN"
    else -> "No PIN"
}

/**
 * issue #937 — "Who's reading?": every profile, over the whole app. A locked one asks for its PIN
 * first. [onClose] is Cancel; null when the app has just opened, where someone has to be picked.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ProfileSwitcher(profiles: ProfilesController, onClose: (() -> Unit)?) {
    val list by profiles.list.collectAsState()
    var askingFor by rememberSaveable { mutableStateOf<String?>(null) }
    val atStart = onClose == null

    val locked = askingFor?.let(list::find)
    if (locked != null) {
        EnterPin(profiles, locked, onRight = { profiles.open(locked) }, onCancel = { askingFor = null })
        return
    }
    if (onClose != null) BackHandler(onBack = onClose)

    ProfileCover {
        Text(
            "Who’s reading?",
            fontSize = 32.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(28.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            list.profiles.forEach { profile ->
                val active = profile.id == profiles.activeId
                PersonCard(profile, active, switcherNote(profile, active, atStart)) {
                    when {
                        // Already open: nothing to unlock, unless the app only just started.
                        active && onClose != null -> onClose()
                        profile.locked -> askingFor = profile.id
                        else -> profiles.open(profile)
                    }
                }
            }
        }
        if (onClose != null) {
            Spacer(Modifier.height(28.dp))
            OutlinedButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PersonCard(profile: Profile, active: Boolean, note: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(152.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(if (active) scheme.surfaceContainerHigh else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ProfileAvatar(profile.name, profile.color, 96.dp)
        Text(
            profile.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 14.dp),
        )
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (profile.locked && note == "PIN") {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(note, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
    }
}

/** The moment it takes to change: on Android the app starts again. */
@Composable
internal fun OpeningProfile(profile: Profile) {
    ProfileCover {
        ProfileAvatar(profile.name, profile.color, 96.dp)
        Text(
            "Opening ${profile.name}…",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 18.dp, bottom = 22.dp),
        )
        CircularProgressIndicator()
    }
}
