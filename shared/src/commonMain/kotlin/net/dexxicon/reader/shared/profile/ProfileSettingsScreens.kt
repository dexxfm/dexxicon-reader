package net.dexxicon.reader.shared.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.data.profile.Profile
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.settings.SettingDescription
import net.dexxicon.reader.shared.settings.SettingRow
import net.dexxicon.reader.shared.settings.SettingTitle

/** The line under a name in Settings › Profiles. */
internal fun profileLine(profile: Profile, active: Boolean): String = when {
    active && profile.locked -> "Using now. Locked with a PIN"
    active -> "Using now. No PIN"
    profile.locked -> "Locked with a PIN"
    else -> "No PIN"
}

/** Why [profile] can't be deleted from here, or null when it can. */
internal fun whyNotDelete(profile: Profile, active: Boolean): String? = when {
    profile.isFirst -> "This is the device’s first profile, so it can’t be deleted. You can rename it."
    active -> "To delete this profile, switch to another one first."
    else -> null
}

/** issue #937 — Settings › Profiles: everyone on this device, adding one, and asking at start. */
@Composable
internal fun ProfilesScreen(profiles: ProfilesController, onAdd: () -> Unit, onEdit: (String) -> Unit, onBack: () -> Unit) {
    val list by profiles.list.collectAsState()
    DefaultsScaffold("Profiles", onBack) {
        list.profiles.forEach { profile ->
            PersonRow(
                avatar = { ProfileAvatar(profile.name, profile.color, 48.dp) },
                title = profile.name,
                line = profileLine(profile, active = profile.id == profiles.activeId),
                onClick = { onEdit(profile.id) },
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
        }
        PersonRow(
            avatar = {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            title = "Add a profile",
            line = "Its own servers, downloads and settings",
            onClick = onAdd,
        )
        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
        SettingRow(
            title = "Ask who’s reading at start",
            subtitle = "When this is off, the app opens in the profile used last.",
        ) {
            Switch(checked = list.askAtStart, onCheckedChange = profiles::setAskAtStart)
        }
        SettingDescription(
            "Deleting a profile removes its servers and downloads from this device. Nothing changes on the servers.",
            Modifier.padding(top = 18.dp, bottom = 24.dp),
        )
    }
}

@Composable
private fun PersonRow(
    avatar: @Composable () -> Unit,
    title: String,
    line: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        avatar()
        Column(Modifier.weight(1f)) {
            SettingTitle(title)
            SettingDescription(line)
        }
        trailing()
    }
}

/**
 * issue #937 — a new profile, which then opens to add its first server. Offers to lock the one
 * being left, since handing the device over is what a second profile is most often for.
 */
@Composable
internal fun NewProfileScreen(profiles: ProfilesController, onBack: () -> Unit) {
    val list by profiles.list.collectAsState()
    val me = list.find(profiles.activeId) ?: list.active
    var name by rememberSaveable { mutableStateOf("") }
    var color by rememberSaveable { mutableStateOf(nextProfileColor(list.profiles)) }
    var lockMine by rememberSaveable { mutableStateOf(false) }
    var choosingPin by remember { mutableStateOf(false) }

    fun create() {
        // A second tap while the first is still opening it would make another.
        if (profiles.opening.value == null) profiles.open(profiles.create(name, color))
    }

    if (choosingPin) {
        ChoosePin(
            profile = me,
            onChosen = { pin ->
                profiles.setPin(me, pin)
                create()
            },
            onCancel = { choosingPin = false },
        )
        return
    }

    DefaultsScaffold("New profile", onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            ProfileAvatar(name, color, 88.dp)
            SettingDescription(
                "It starts empty. Next, you’ll add its first server, and it can be one you already use " +
                    "with a different account.",
            )
            ProfileFields(name, { name = it }, color, { color = it })
            if (!me.locked) {
                SettingRow(
                    title = "Lock ${me.name} with a PIN",
                    subtitle = "You’ll need it to switch back to your own profile.",
                ) {
                    Switch(checked = lockMine, onCheckedChange = { lockMine = it })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 52.dp)) { Text("Cancel") }
                Button(
                    onClick = { if (lockMine && !me.locked) choosingPin = true else create() },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) { Text("Create profile", fontWeight = FontWeight.ExtraBold) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** issue #937 — a profile's name, colour and PIN, and deleting it. A locked one asks for its PIN first. */
@Composable
internal fun EditProfileScreen(profiles: ProfilesController, id: String, onBack: () -> Unit) {
    val list by profiles.list.collectAsState()
    val profile = list.find(id) ?: return
    var unlocked by rememberSaveable { mutableStateOf(!profile.locked) }
    if (!unlocked) {
        EnterPin(profiles, profile, onRight = { unlocked = true }, onCancel = onBack)
        return
    }
    var choosingPin by remember { mutableStateOf(false) }
    if (choosingPin) {
        ChoosePin(
            profile = profile,
            onChosen = { pin ->
                profiles.setPin(profile, pin)
                choosingPin = false
            },
            onCancel = { choosingPin = false },
        )
        return
    }
    var name by rememberSaveable { mutableStateOf(profile.name) }
    var color by rememberSaveable { mutableStateOf(profile.color) }
    var deleting by remember { mutableStateOf(false) }

    DefaultsScaffold("Edit profile", onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            ProfileAvatar(name, color, 88.dp)
            ProfileFields(name, { name = it }, color, { color = it })
            Button(
                onClick = {
                    profiles.edit(profile, name, color)
                    onBack()
                },
                enabled = name.isNotBlank() && (name.trim() != profile.name || color != profile.color),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text("Save", fontWeight = FontWeight.ExtraBold) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingRow(
                title = "Lock with a PIN",
                subtitle = "Asked when someone switches to this profile, or edits it.",
            ) {
                Switch(
                    checked = profile.locked,
                    onCheckedChange = { on -> if (on) choosingPin = true else profiles.removePin(profile) },
                )
            }
            if (profile.locked) TextButton(onClick = { choosingPin = true }) { Text("Change PIN") }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val whyNot = whyNotDelete(profile, active = profile.id == profiles.activeId)
            if (whyNot != null) {
                SettingDescription(whyNot)
            } else {
                OutlinedButton(onClick = { deleting = true }) {
                    Text("Delete profile", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${profile.name}?") },
            text = {
                Text(
                    "Its servers, downloads and settings are removed from this device, along with any reading " +
                        "that hasn’t been synced. This can’t be undone. Nothing changes on the servers.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = false
                        onBack()
                        profiles.delete(profile)
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}
