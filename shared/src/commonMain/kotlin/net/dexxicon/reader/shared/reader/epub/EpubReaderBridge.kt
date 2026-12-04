package net.dexxicon.reader.shared.reader.epub

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.data.OpeningPositionHold
import net.dexxicon.reader.core.data.cfiSpineIndex
import net.dexxicon.reader.core.data.PendingReaderJump
import net.dexxicon.reader.core.data.resumeStart
import net.dexxicon.reader.core.data.toStart
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.model.Bookmark
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.epubCoverAlone

/**
 * The iOS EPUB reader's native-authoritative state (issue #183 Phase 2) — everything only the
 * real Readium Swift navigator knows, pushed into `:shared`'s Compose chrome the same way
 * [net.dexxicon.reader.shared.player.PlayerUiSnapshot] already is for the audiobook player.
 * Android's equivalent native embed (`feature/reader-epub`'s `EpubReaderScreen.kt`) needs no
 * such push — it's Kotlin too, so it reads the real `EpubNavigatorFragment`'s state directly —
 * this type exists only because Swift can't be that Kotlin code.
 */
data class EpubReaderNativeState(
    val screenState: EpubReaderUiState,
    /** A Readium `Locator`, serialised via `jsonString()`/`Locator(jsonString:)` (issue #183 —
     * confirmed symmetric with Android's `Locator.toJSON()`/`Locator.fromJSON()`). Null until
     * the navigator reports its first position. */
    val currentLocatorJson: String?,
)

/**
 * Commands the shared chrome sends back to the real Swift navigator — the answer to every
 * `onGoTo*`/`onUpdatePreferences` callback [net.dexxicon.reader.shared.reader.epub.EpubReaderScreen]
 * exposes that needs a real `Locator`/`Publication`/navigator call. Portable [Bookmark]/
 * [Highlight]/[TocEntry] objects cross the boundary directly (issue #183's "closure-boxing"
 * pattern already proven for [net.dexxicon.reader.shared.player.PlayerActions] etc.) rather
 * than plain strings, so Swift can read `.locatorJson`/`.isForeign`/`.ref` itself — the
 * foreign-bookmark-by-title-match branch Android's own embed needs stays native either way.
 */
data class EpubReaderActions(
    val goToBookmark: (Bookmark) -> Unit,
    val goToHighlight: (Highlight) -> Unit,
    val goToToc: (TocEntry) -> Unit,
    val jumpToRemoteResume: () -> Unit,
    /** Applies [ReaderDisplayPreferences] to the real navigator — the Swift-side equivalent
     * of `EpubPreferencesMapping.kt`'s `toEpubPreferences()`, since Readium Swift's own
     * `EPUBPreferences` isn't a KMP type. */
    val submitPreferences: (ReaderDisplayPreferences, EpubMarginGeometry) -> Unit,
    val onMarginTap: (String) -> Unit,
    /** Called whenever the collected highlights list changes, so the native navigator can
     * rebuild and re-apply its `Decoration`s — the Swift-side mirror of Android's own
     * `LaunchedEffect(navigator, highlights) { nav.applyDecorations(...) }`, needed here only
     * because Swift can't collect a Kotlin `Flow` directly (untested in this project; see
     * [net.dexxicon.reader.shared.reader.AudiobookProgressSync]'s doc comment for the same
     * caution applied to `suspend` functions). */
    val applyHighlights: (List<Highlight>) -> Unit,
)

/**
 * Non-`suspend`, closure-based bridge to [ReadingProgressRepository] for the iOS EPUB reader —
 * the exact shape [net.dexxicon.reader.shared.reader.AudiobookProgressSync] already
 * established and its doc comment explains: Swift calling a Kotlin `suspend` function directly
 * is untested in this project, so every entry point here is a plain function plus a completion
 * closure instead. Unlike that class, this doesn't need its own remote-sync reimplementation —
 * [ReadingProgressRepository] already has a portable `Locator`-JSON-based API (issue #126),
 * so this is a thin adapter, not a parallel implementation.
 */
class EpubProgressBridge(
    private val progressRepository: ReadingProgressRepository,
    private val scope: CoroutineScope,
) {
    /** issues #266/#275 — per open book, the hold on the spot the reader opened at. */
    private val positionHolds = mutableMapOf<String, OpeningPositionHold>()

    /**
     * Where a fresh `EPUBNavigatorViewController` should open — for Swift to resolve against the
     * publication, same order as Android's `EpubReaderViewModel`: a tapped highlight's jump
     * (issue #266; a BookOrbit CFI opens its chapter, issue #274), else the resume point — the
     * saved locator, or the row's percent when that's newer (issue #275, see [resumeStart]).
     * [EpubStart.isJump] tells Swift to skip the "Continue from NN%" offer.
     */
    fun initialStart(serverId: String, bookId: String, digestUrl: String?, onResolved: (EpubStart) -> Unit) {
        scope.launch {
            positionHolds["$serverId::$bookId"] = OpeningPositionHold()
            val jump = PendingReaderJump.take(serverId, bookId)?.toStart()?.takeUnless { it.isEmpty }
            val bookOrbit = progressRepository.usesBookOrbitEpubCfi(serverId)
            val sourceUrl = progressRepository.epubSourceUrl(serverId, bookId, digestUrl)
            val progress = if (jump == null && bookOrbit && sourceUrl != null) {
                progressRepository.refreshBookOrbitEpubOnOpen(serverId, bookId, sourceUrl)
            } else {
                progressRepository.get(serverId, bookId)
            }
            val changedFile = bookOrbit && progress?.digestUrl != null &&
                sourceUrl != null && progress.digestUrl != sourceUrl
            val start = (jump ?: progress.resumeStart()).let {
                if (bookOrbit && (sourceUrl == null || progress?.digestUrl != sourceUrl)) {
                    it.copy(epubCfi = null)
                } else it
            }
            if (changedFile) {
                progressRepository.save(ReadingProgress(serverId = serverId, bookId = bookId, digestUrl = sourceUrl))
            }
            val result = EpubStart(
                start.locatorJson, start.spineIndex, start.progression, start.text, jump != null,
                start.epubCfi, bookOrbit && sourceUrl != null,
                progress?.takeIf { !changedFile && jump == null && it.syncFromPercent != null && it.percent != null },
                sourceUrl,
            )
            withContext(Dispatchers.Main) { onResolved(result) }
        }
    }

    /** A resume percentage the server has that's meaningfully ahead of [localPercent] — same
     * "Continue from NN% (synced)" banner Android's reader shows. Null on any failure. */
    fun remoteResume(
        serverId: String,
        bookId: String,
        digestUrl: String?,
        localPercent: Double?,
        onResolved: (EpubRemoteResume?) -> Unit,
    ) {
        scope.launch {
            val remote = progressRepository.remoteResumeProgress(serverId, bookId, ContentFormat.EPUB, digestUrl, localPercent)
                ?.let { EpubRemoteResume(it.percent, it.epubCfi) }
            withContext(Dispatchers.Main) { onResolved(remote) }
        }
    }

    /** Saves the current position — fire-and-forget, called on every (debounced, Swift-side)
     * `locationDidChange`, same cadence as Android's `locatorUpdates.debounce(1_500)`. */
    fun save(serverId: String, bookId: String, locatorJson: String, percent: Double?, epubCfi: String?) {
        // issues #266/#275 — same "don't save the spot it merely opened at" rule as Android.
        val hold = positionHolds["$serverId::$bookId"]
        if (hold != null) {
            val (href, progression) = hrefAndProgressionFromLocatorJson(locatorJson)
            if (href != null && !hold.shouldSave(href, progression ?: 0.0)) return
        }
        scope.launch {
            progressRepository.save(
                ReadingProgress(serverId = serverId, bookId = bookId, percent = percent, locator = locatorJson, epubCfi = epubCfi),
            )
        }
    }

    fun consumeSyncNotice(progress: ReadingProgress) {
        scope.launch { progressRepository.consumeSyncNotice(progress) }
    }
}

/**
 * issues #274/#275 — [EpubProgressBridge.initialStart]'s answer, a Swift-friendly copy of
 * [net.dexxicon.reader.core.data.ReaderStart]: Swift opens at the first usable of [locatorJson],
 * the reading-order item at [spineIndex] (pinned to [text], issue #278), then whole-book
 * [progression]; none means the start.
 */
class EpubStart(
    val locatorJson: String?,
    val spineIndex: Int?,
    val progression: Double?,
    val text: String?,
    val isJump: Boolean,
    val epubCfi: String?,
    val captureBookOrbitPosition: Boolean,
    val syncNotice: ReadingProgress?,
    val sourceUrl: String?,
)

class EpubRemoteResume(val percent: Double, val epubCfi: String?)

/** issue #278 — the reading-order index a BookOrbit (CFI-only) highlight sits in, for Swift to
 *  build its locator from; null for a highlight with its own locator, or no usable CFI. */
fun cfiChapterIndex(highlight: Highlight): Int? = highlight.cfi?.let(::cfiSpineIndex)

/** issue #467 — the first file of a reflowable EPUB, kept to one column when it's a cover so
 *  two-page mode shows it alone and centred; null to leave the file as it is. Android applies
 *  the same rule in `PublicationStreamer`. */
fun epubCoverAloneHtml(html: String): String? = epubCoverAlone(html)

/** A Readium `Locator` JSON string's `locations.totalProgression` (0.0–1.0) — pure string
 * parsing so the iOS embed can compute [Bookmark]-matching progress without a real `Locator`
 * type, the same field Android's own code already reads this way (e.g.
 * [net.dexxicon.reader.core.data.ReadingProgressRepository]'s `pageOf`). */
/** issue #266 — a Readium `Locator` JSON string's `href` and in-resource `locations.progression`. */
internal fun hrefAndProgressionFromLocatorJson(json: String): Pair<String?, Double?> = runCatching {
    val obj = Json.parseToJsonElement(json).jsonObject
    obj["href"]?.jsonPrimitive?.content to obj["locations"]?.jsonObject?.get("progression")?.jsonPrimitive?.double
}.getOrDefault(null to null)

internal fun progressionFromLocatorJson(json: String): Double? = runCatching {
    Json.parseToJsonElement(json).jsonObject["locations"]?.jsonObject?.get("totalProgression")?.jsonPrimitive?.double
}.getOrNull()

/** A Readium `Locator` JSON string's top-level `title` — the chapter/section title a new
 * [Bookmark] is labelled with, mirroring Android's `locator.title.orEmpty()`. */
internal fun titleFromLocatorJson(json: String): String? = runCatching {
    Json.parseToJsonElement(json).jsonObject["title"]?.jsonPrimitive?.contentOrNull
}.getOrNull()
