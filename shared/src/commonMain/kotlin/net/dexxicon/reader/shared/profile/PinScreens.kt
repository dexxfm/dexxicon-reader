package net.dexxicon.reader.shared.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.dexxicon.reader.core.data.profile.PinCheck
import net.dexxicon.reader.core.data.profile.Profile
import net.dexxicon.reader.core.data.profile.ProfilePins

/** issue #937 — the words on the PIN screens. */
internal object PinText {
    const val WRONG = "That’s not the PIN. Try again."
    const val DIFFERENT = "Those two didn’t match. Choose a PIN again."
    const val NO_SCREEN_LOCK = "This device has no screen lock, so it can’t open the profile without the PIN."

    fun wait(seconds: Int) = "Too many tries. Try again in ${if (seconds == 1) "1 second" else "$seconds seconds"}."
}

/** The whole screen, opaque and taking every tap, with its content in the middle. */
@Composable
internal fun ProfileCover(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
    }
}

/** issue #937 — asks for [profile]'s PIN, or for the device's screen lock when it's forgotten. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun EnterPin(profiles: ProfilesController, profile: Profile, onRight: () -> Unit, onCancel: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableStateOf(profiles.waitLeft(profile)) }
    val unlock = rememberDeviceUnlock()
    BackHandler(onBack = onCancel)
    LaunchedEffect(wait) {
        if (wait == null) return@LaunchedEffect
        delay(500)
        wait = profiles.waitLeft(profile)
        if (wait == null) message = null
    }
    PinPad(
        header = { ProfileAvatar(profile.name, profile.color, 72.dp) },
        title = "Enter ${profile.name}’s PIN",
        message = wait?.let(PinText::wait) ?: message,
        enabled = wait == null,
        onPin = { pin ->
            when (val check = profiles.checkPin(profile, pin)) {
                PinCheck.Right -> onRight()
                PinCheck.Wrong -> message = PinText.WRONG
                is PinCheck.Wait -> wait = check.seconds
            }
        },
        onCancel = onCancel,
    ) {
        TextButton(
            onClick = {
                unlock.ask { result ->
                    when (result) {
                        DeviceUnlockResult.UNLOCKED -> {
                            // Forgotten, so it's no use any more: a new one is chosen in Settings.
                            profiles.removePin(profile)
                            onRight()
                        }
                        DeviceUnlockResult.CANCELLED -> Unit
                        DeviceUnlockResult.NO_SCREEN_LOCK -> message = PinText.NO_SCREEN_LOCK
                    }
                }
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Forgot PIN? Use this device’s screen lock", fontWeight = FontWeight.Bold) }
        Text(
            "That also removes the PIN.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** issue #937 — a new PIN for [profile], typed twice. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ChoosePin(profile: Profile, onChosen: (String) -> Unit, onCancel: () -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onCancel)
    PinPad(
        header = { ProfileAvatar(profile.name, profile.color, 72.dp) },
        title = if (first == null) "Choose a PIN for ${profile.name}" else "Enter it again",
        message = message,
        enabled = true,
        onPin = { pin ->
            when (first) {
                null -> {
                    first = pin
                    message = null
                }
                pin -> onChosen(pin)
                else -> {
                    first = null
                    message = PinText.DIFFERENT
                }
            }
        },
        onCancel = onCancel,
    ) {
        Text(
            "The PIN keeps others out of this profile in the app. It doesn’t encrypt your books.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
    }
}

/** Four dots and twelve keys. [onPin] is called with the digits once there are four, and they clear. */
@Composable
private fun PinPad(
    header: @Composable () -> Unit,
    title: String,
    message: String?,
    enabled: Boolean,
    onPin: (String) -> Unit,
    onCancel: () -> Unit,
    foot: @Composable ColumnScope.() -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    fun add(digit: String) {
        if (!enabled || typed.length >= ProfilePins.LENGTH) return
        typed += digit
        if (typed.length == ProfilePins.LENGTH) {
            val pin = typed
            typed = ""
            onPin(pin)
        }
    }
    val scheme = MaterialTheme.colorScheme
    ProfileCover {
        header()
        Text(
            title,
            fontSize = 26.sp,
            lineHeight = 31.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp).semantics { heading() },
        )
        Row(
            Modifier.padding(top = 20.dp).semantics(mergeDescendants = true) {
                contentDescription = "${typed.length} of ${ProfilePins.LENGTH} digits entered"
            },
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            repeat(ProfilePins.LENGTH) { i ->
                Box(
                    Modifier
                        .size(18.dp)
                        .background(if (i < typed.length) scheme.primary else Color.Transparent, CircleShape)
                        .border(2.dp, scheme.primary, CircleShape),
                )
            }
        }
        Box(Modifier.heightIn(min = 44.dp).widthIn(max = 320.dp), contentAlignment = Alignment.Center) {
            Text(
                message.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("123", "456", "789").forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { digit -> PinKey(digit.toString(), enabled) { add(digit.toString()) } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PinKey("Cancel", true, onCancel)
                PinKey("0", enabled) { add("0") }
                PinKey("Delete", enabled) { typed = typed.dropLast(1) }
            }
        }
        Spacer(Modifier.height(16.dp))
        foot()
    }
}

@Composable
private fun PinKey(text: String, enabled: Boolean, onClick: () -> Unit) {
    val digit = text.length == 1
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(width = 88.dp, height = 64.dp)
            .clip(CircleShape)
            .background(if (digit) scheme.surfaceContainerHigh else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = if (digit) 26.sp else 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.38f),
        )
    }
}
