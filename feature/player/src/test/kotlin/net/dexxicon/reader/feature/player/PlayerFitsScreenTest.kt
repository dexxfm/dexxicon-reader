package net.dexxicon.reader.feature.player

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.google.common.truth.Truth.assertWithMessage
import net.dexxicon.reader.shared.player.PlayerActions
import net.dexxicon.reader.shared.player.PlayerChapter
import net.dexxicon.reader.shared.player.PlayerScreen
import net.dexxicon.reader.shared.player.PlayerUiSnapshot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * issue #698 — the player's cover gives up height so that every control is on screen without
 * scrolling. Set PLAYER_SHOTS to a folder to save what each size looks like.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerFitsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val noActions = PlayerActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun smallPhone() = everythingFits("small-phone")

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h866dp-xhdpi")
    fun phone() = everythingFits("phone")

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h1232dp-xhdpi")
    fun tabletUpright() = everythingFits("tablet")

    @Test
    @Config(sdk = [34], qualifiers = "w820dp-h852dp-xhdpi")
    fun foldable() = everythingFits("foldable")

    private fun everythingFits(name: String) {
        compose.setContent {
            MaterialTheme(darkColorScheme()) {
                PlayerScreen(
                    state = PlayerUiSnapshot(
                        serverId = "s", bookId = "b",
                        title = "The Lamplighter of Harrow Bay and Other Stories",
                        author = "Test Author", narrator = "Test Narrator", coverUrl = null,
                        isPlaying = true, isBuffering = false,
                        positionMs = 600_000, durationMs = 3_600_000, speed = 1f,
                        sleepTimerEndsAtEpochMs = null, sleepAtChapterEnd = false,
                        currentChapterIndex = 0, chapters = listOf(PlayerChapter("Chapter 1", 0)),
                    ),
                    actions = noActions,
                    onBack = {},
                    bookAction = { TextButton(onClick = {}) { Text("Read the book from Chapter 1") } },
                )
            }
        }
        compose.waitForIdle()
        System.getenv("PLAYER_SHOTS")?.let { folder ->
            File(folder, "$name.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val shown = listOf<Pair<String, SemanticsMatcher>>(
            "title" to hasText("The Lamplighter", substring = true),
            "position" to hasContentDescription("Playback position"),
            "play" to hasContentDescription("Pause"),
            "book" to hasText("Read the book from Chapter 1"),
            "speed" to hasText("1.0×"),
            "sleep" to hasText("Sleep timer"),
        )
        for ((what, matcher) in shown) {
            val node = compose.onNode(matcher).fetchSemanticsNode()
            val bottom = node.positionInRoot.y + node.size.height
            assertWithMessage("$what on $name").that(bottom).isAtMost(screen.bottom)
        }
        val scroll = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }
        for (range in scroll) assertWithMessage("scrolling on $name").that(range.maxValue()).isEqualTo(0f)
    }
}
