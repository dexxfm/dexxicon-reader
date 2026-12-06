package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.DEFAULT_SHARE_HASHTAGS
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.share.postText

/** The post the preview shows the hashtags on (the mockup's). */
private const val PREVIEW_POST = "I’m 64% of the way through Ivanhoe by Walter Scott."

/**
 * issue #567 — Settings › Sharing: the hashtags added to every post, as typed (they're tidied —
 * a # each, no repeats — when a post is written), with a way back to the app's own.
 */
@Composable
fun SharingSettingsScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val saved by container.appPreferences.shareHashtags.collectAsState(initial = null)
    var text by remember { mutableStateOf<String?>(null) }
    // The field starts from what's saved, once it's read.
    LaunchedEffect(saved) { if (text == null) text = saved }
    val tags = text ?: saved ?: DEFAULT_SHARE_HASHTAGS

    DefaultsScaffold("Sharing", onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSubsectionTitle("Hashtags")
            Text("Added to every post", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = tags,
                onValueChange = { value ->
                    text = value
                    scope.launch { container.appPreferences.setShareHashtags(value) }
                },
                singleLine = true,
                placeholder = { Text("No hashtags") },
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Separate them with spaces. Leave it empty to post without hashtags. " +
                    "You can still edit each post before it goes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = {
                    text = DEFAULT_SHARE_HASHTAGS
                    scope.launch { container.appPreferences.resetShareHashtags() }
                },
                enabled = tags != DEFAULT_SHARE_HASHTAGS,
            ) { Text("Reset to $DEFAULT_SHARE_HASHTAGS") }
        }
        Spacer(Modifier.height(24.dp))
        SettingsSubsectionTitle("Preview")
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                postText(PREVIEW_POST, tags),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(16.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
