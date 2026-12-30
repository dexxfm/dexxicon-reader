package net.dexxicon.reader.shared.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.profile.Profile
import net.dexxicon.reader.core.data.profile.ProfileList

/** issue #937 — a colour to tell a profile by, and what it's called out loud. */
internal data class ProfileColor(val name: String, val color: Color)

/** All light enough for dark letters. Kept in this order: a profile remembers its place in it. */
internal val profileColors = listOf(
    ProfileColor("Mint", Color(0xFFB9E4D6)),
    ProfileColor("Yellow", Color(0xFFF2C14E)),
    ProfileColor("Blue", Color(0xFF8FBFF0)),
    ProfileColor("Coral", Color(0xFFF09A8A)),
    ProfileColor("Lilac", Color(0xFFC9A9EC)),
    ProfileColor("Green", Color(0xFFA9D36B)),
)

private val onProfileColor = Color(0xFF141716)

/** The letter in a profile's circle. A letter can be two characters long, as an emoji is. */
internal fun profileInitial(name: String): String {
    val first = name.trim().ifEmpty { return "?" }
    val end = if (first.length > 1 && first[0].isHighSurrogate()) 2 else 1
    return first.substring(0, end).uppercase()
}

/** The colour a new profile starts with: the first nobody has. */
internal fun nextProfileColor(taken: List<Profile>): Int =
    profileColors.indices.firstOrNull { i -> taken.none { it.color == i } } ?: (taken.size % profileColors.size)

/** A profile's circle, with its initial. Says nothing itself: the name is always beside it. */
@Composable
internal fun ProfileAvatar(name: String, color: Int, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .background(profileColors[color.mod(profileColors.size)].color, CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            profileInitial(name),
            color = onProfileColor,
            fontSize = (size.value * 0.44f).sp,
            lineHeight = (size.value * 0.5f).sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

/** issue #937 — whose profile is open, and the way to another: in the menu's column, or at the top of Home. */
@Composable
internal fun ProfileButton(profiles: ProfilesController, onClick: () -> Unit, size: Dp, modifier: Modifier = Modifier) {
    val active = profiles.active
    IconButton(
        onClick = onClick,
        modifier = modifier.size(maxOf(size, 48.dp))
            .semantics { contentDescription = "Switch profile. Now reading: ${active.name}" },
    ) {
        ProfileAvatar(active.name, active.color, size)
    }
}

/** A profile's name and colour, the same in the welcome, New profile and Edit profile. */
@Composable
internal fun ProfileFields(name: String, onName: (String) -> Unit, color: Int, onColor: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { onName(it.take(ProfileList.MAX_NAME)) },
            label = { Text("Name") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = "Color" },
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            profileColors.forEachIndexed { i, choice ->
                val on = i == color
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .selectable(selected = on, role = Role.RadioButton) { onColor(i) }
                        .semantics { contentDescription = choice.name }
                        .border(3.dp, if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                        .padding(7.dp)
                        .background(choice.color, CircleShape),
                )
            }
        }
    }
}
