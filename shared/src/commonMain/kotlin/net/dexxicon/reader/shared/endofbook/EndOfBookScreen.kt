package net.dexxicon.reader.shared.endofbook

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.EndReviewKind
import net.dexxicon.reader.shared.cawpile.CawpileTexts
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.shared.sites.SiteBadge
import net.dexxicon.reader.shared.sites.brand
import net.dexxicon.reader.core.data.REVIEW_MAX_CHARS
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.whatsnext.NextBook
import net.dexxicon.reader.core.data.whatsnext.NextKind
import net.dexxicon.reader.core.data.whatsnext.NextShelf
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.model.ContentFormat

/** Hardcover's own indigo, for its badge. */
private val HardcoverIndigo = Color(0xFF6366F1)

/**
 * issue #583 — the end of a book: the review page, then What's next. [onShowDetails] is called
 * when there's nothing to show here (both pages off, or the book couldn't be loaded).
 */
@Composable
fun EndOfBookScreen(
    state: EndOfBookState,
    onClose: () -> Unit,
    onShowDetails: () -> Unit,
    onConnectHardcover: () -> Unit,
    onCustomize: () -> Unit,
    onOpenBook: (SocialLibraryLink) -> Unit,
    onOpenHardcoverBook: (Int) -> Unit,
    /** issue #608 — a manga you don't have: its MyAnimeList id, and the page to open on the web otherwise. */
    onOpenMalBook: (malId: Int, webUrl: String?) -> Unit,
    onRead: (SocialLibraryLink) -> Unit,
    /** issue #783 — Rate with CAWPILE instead, under the stars. */
    onOpenCawpile: () -> Unit = {},
    /** issue #784 — "All issues of <magazine>". */
    onOpenMagazine: (net.dexxicon.reader.shared.library.MagazineRef) -> Unit = {},
) {
    LaunchedEffect(state.stage) {
        if (state.stage == EndStage.DONE) onShowDetails()
    }
    when (state.stage) {
        EndStage.LOADING, EndStage.DONE -> Frame { Box(Modifier.fillMaxWidth().padding(top = 64.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        EndStage.REVIEW -> ReviewPage(state, onConnectHardcover, onOpenCawpile)
        EndStage.WHATS_NEXT -> if (state.isIssue) {
            IssueWhatsNext(state, onClose, onOpenBook, onRead, onOpenMagazine)
        } else WhatsNext(state, onClose, onConnectHardcover, onCustomize, onOpenBook, onOpenHardcoverBook, onOpenMalBook, onRead)
    }
}

@Composable
private fun ReviewPage(state: EndOfBookState, onConnectHardcover: () -> Unit, onOpenCawpile: () -> Unit) {
    val detail = state.detail ?: return
    val kind = state.kind
    val colors = MaterialTheme.colorScheme
    Frame(imePadding = true) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = state::skip, enabled = !state.saving) { Text("Not now", fontWeight = FontWeight.Bold) }
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                endKicker(state.isAudiobook, kind, detail.summary.seriesIndex),
                style = MaterialTheme.typography.labelMedium,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.Bold,
                color = colors.primary,
            )
            Box(Modifier.width(132.dp).padding(vertical = 6.dp)) {
                CoverImage(coverUrl = detail.summary.coverUrl, contentDescription = null, aspectRatio = if (state.isAudiobook) 1f else 2f / 3f)
            }
            Text(
                detail.summary.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            if (detail.summary.authorLine.isNotBlank()) {
                Text(detail.summary.authorLine, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            if (state.markedRead) ReadLine(state)
        }

        val malOn = state.siteCards.firstOrNull { it.preview.site == ReadingSite.MYANIMELIST && it.preview.found && it.on }
        val metronOn = state.siteCards.any { it.preview.site == ReadingSite.METRON && it.preview.found && it.on }
        Section(ratingLabel(kind), ratingWhere(state.serverName, malOn?.preview?.score?.invoke(state.starsToSend), metronOn)) {
            StarPicker(state.stars) { state.stars = it }
            if (state.cawpileOn) {
                OutlinedButton(onClick = onOpenCawpile, modifier = Modifier.heightIn(min = 44.dp)) {
                    Icon(Icons.Filled.BarChart, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(CawpileTexts.END_BUTTON)
                }
            }
        }

        val showsReview = kind == EndReviewKind.BOOK || kind == EndReviewKind.SERIES ||
            (kind == EndReviewKind.STARS && state.hardcover == HardcoverReach.FOUND)
        if (showsReview) {
            Section(reviewLabel(kind), reviewWhere(kind, state.serverName)) {
                reviewNote(kind, state.serverName, reviewedBefore = state.seriesReview?.review != null)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = state.text,
                    onValueChange = { state.text = it.take(REVIEW_MAX_CHARS) },
                    placeholder = { Text("What did you think?") },
                    shape = RoundedCornerShape(18.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp).semantics { contentDescription = "Your review" },
                )
            }
        }

        HardcoverCard(state, detail.summary.format, onConnectHardcover)
        state.siteCards.forEach { SiteCard(state, it, wroteReview = showsReview && state.text.isNotBlank()) }

        state.saveError?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
        Button(
            onClick = state::save,
            enabled = state.canSave && !state.saving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        ) {
            if (state.saving) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.onPrimary)
            } else {
                Text(if (kind == EndReviewKind.SERIES && state.seriesReview?.review != null) "Update review" else "Save", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ReadLine(state: EndOfBookState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(readLine(state.serverName, state.undone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!state.undone) {
            TextButton(onClick = state::undo, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Undo", fontWeight = FontWeight.Bold) }
        }
    }
}

/** Post to Hardcover too, Connect Hardcover, or why it can't. */
@Composable
private fun HardcoverCard(state: EndOfBookState, format: ContentFormat, onConnectHardcover: () -> Unit) {
    val kind = state.kind
    if (kind == EndReviewKind.NONE) return
    val colors = MaterialTheme.colorScheme
    when (state.hardcover) {
        HardcoverReach.LOOKING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("Looking for it on Hardcover…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        HardcoverReach.FOUND -> Card {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HardcoverBadge()
                Column(Modifier.weight(1f)) {
                    Text(if (kind == EndReviewKind.STARS) "Posts to Hardcover" else "Also post to Hardcover", fontWeight = FontWeight.Bold)
                    Text("Public on your profile", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (kind != EndReviewKind.STARS) {
                    Switch(checked = state.postToHardcover, onCheckedChange = { state.postToHardcover = it })
                }
            }
            if (kind == EndReviewKind.STARS || state.postToHardcover) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Checkbox) { state.spoilers = !state.spoilers },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = state.spoilers, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                    Text("Contains spoilers", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        HardcoverReach.SIGNED_OUT -> Card {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HardcoverBadge()
                Column(Modifier.weight(1f)) {
                    Text(if (kind == EndReviewKind.STARS) "Write a review on Hardcover" else "Post it on Hardcover too", fontWeight = FontWeight.Bold)
                    Text(
                        "Sign in to Hardcover on the next screen. You come back here with your review as you left it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            OutlinedButton(onClick = onConnectHardcover, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                Text("Connect Hardcover", fontWeight = FontWeight.Bold)
            }
        }
        HardcoverReach.NOT_FOUND, HardcoverReach.UNAVAILABLE -> Card {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HardcoverBadge()
                Column(Modifier.weight(1f)) {
                    Text(
                        if (state.hardcover == HardcoverReach.NOT_FOUND) "Not found on Hardcover" else "Hardcover didn't answer",
                        fontWeight = FontWeight.Bold,
                    )
                    val comic = format == ContentFormat.COMIC
                    Text(
                        "Saved on ${state.serverName} only." + if (comic && state.hardcover == HardcoverReach.NOT_FOUND) " Comics often aren't on Hardcover." else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** issues #585, #587 (boards 5 and 15) — Update MyAnimeList / Update Metron, or Not found there. */
@Composable
private fun SiteCard(state: EndOfBookState, card: SiteEndCard, wroteReview: Boolean) {
    val colors = MaterialTheme.colorScheme
    val site = card.preview.site
    val uri = LocalUriHandler.current
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SiteBadge(site.brand(), 34)
            Column(Modifier.weight(1f)) {
                if (card.preview.found) {
                    Text("Update ${site.label}", fontWeight = FontWeight.Bold)
                    Text(
                        if (card.on) card.preview.line(state.starsToSend) else "Left as it is on ${site.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    Text("Not found on ${site.label}", fontWeight = FontWeight.Bold)
                    Text(
                        "Match it by hand under Settings › Reading sites › ${site.label}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (card.preview.found) {
                Switch(
                    checked = card.on,
                    onCheckedChange = { card.on = it },
                    modifier = Modifier.semantics { contentDescription = "Update ${site.label}" },
                )
            }
        }
        if (card.preview.found && card.on && wroteReview) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    siteReviewNote(site, state.serverName),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                val url = card.preview.webUrl
                if ((site == ReadingSite.MYANIMELIST || site == ReadingSite.ANILIST) && url != null) {
                    TextButton(onClick = { runCatching { uri.openUri(url) } }) { Text("Write there ↗", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun WhatsNext(
    state: EndOfBookState,
    onClose: () -> Unit,
    onConnectHardcover: () -> Unit,
    onCustomize: () -> Unit,
    onOpenBook: (SocialLibraryLink) -> Unit,
    onOpenHardcoverBook: (Int) -> Unit,
    onOpenMalBook: (malId: Int, webUrl: String?) -> Unit,
    onRead: (SocialLibraryLink) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val detail = state.detail ?: return
    val uri = LocalUriHandler.current
    val open: (NextBook) -> Unit = { book ->
        val link = book.library
        val hc = book.hardcoverId
        val mal = book.malId
        val web = book.webUrl
        when {
            link?.bookId != null -> onOpenBook(link)
            hc != null -> onOpenHardcoverBook(hc)
            mal != null -> onOpenMalBook(mal, web)
            web != null -> runCatching { uri.openUri(web) }
        }
    }
    Frame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "What's next",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = onCustomize) { Text("Customize", fontWeight = FontWeight.Bold) }
            FilledTonalButton(onClick = onClose, modifier = Modifier.heightIn(min = 44.dp)) { Text("Done", fontWeight = FontWeight.Bold) }
        }
        val line = state.banner ?: finishedBanner(detail.summary.title, state.serverName, state.markedRead, state.undone)
        if (line != null) {
            Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                    if (state.markedRead && !state.undone && state.banner == null) {
                        TextButton(onClick = state::undo) { Text("Undo", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        val page = state.next
        when {
            page == null -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> {
                page.shelves.forEach { shelf ->
                    if (shelf.kind == WhatsNextShelf.SERIES) SeriesShelf(state, shelf, open, onRead) else CoverShelf(shelf, open)
                }
                if (page.shelves.isEmpty() && !state.nextLoading) {
                    Text(
                        "Nothing to suggest after this one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                // issue #608 — after a manga, the suggestions come from MyAnimeList and AniList.
                if (!page.hardcoverConnected && page.kind != NextKind.MANGA) {
                    Card {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            HardcoverBadge()
                            Text(
                                "Connect Hardcover for books like this one and more in its genre.",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedButton(onClick = onConnectHardcover, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                            Text("Connect Hardcover", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                page.hardcoverError?.let {
                    Text("Hardcover: $it", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                page.siteError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                state.shelveError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error) }
                if (state.nextLoading) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SeriesShelf(state: EndOfBookState, shelf: NextShelf, open: (NextBook) -> Unit, onRead: (SocialLibraryLink) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ShelfTitle(shelf)
        shelf.books.forEach { book ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClickLabel = "Open", onClick = { open(book) })
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.width(46.dp)) {
                    CoverImage(coverUrl = book.coverUrl, contentDescription = null, aspectRatio = if (book.audiobook) 1f else 2f / 3f)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(nextBookLine(book), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val link = book.library
                val hc = book.hardcoverId
                val shelved = hc?.let { state.shelved[it] } ?: book.hardcoverShelf
                when {
                    link?.bookId != null -> Button(onClick = { onRead(link) }, modifier = Modifier.heightIn(min = 40.dp)) {
                        Text(if (book.audiobook) "Listen" else "Read", fontWeight = FontWeight.Bold)
                    }
                    shelved != null -> Text(shelved, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    hc != null -> OutlinedButton(onClick = { state.wantToRead(hc) }, modifier = Modifier.heightIn(min = 40.dp)) {
                        Text("Want to read", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverShelf(shelf: NextShelf, open: (NextBook) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ShelfTitle(shelf)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shelf.books, key = { it.key }) { book ->
                Column(
                    Modifier
                        .width(108.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClickLabel = "Open", onClick = { open(book) }),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    CoverImage(coverUrl = book.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
                    Text(book.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    book.author?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val mark = book.library?.serverName ?: book.hardcoverShelf
                    if (mark != null) {
                        Text(mark, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    } else {
                        // issue #608 — where a manga came from ("MAL · AniList"), or the creator's part in it ("Story & Art").
                        book.note?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfTitle(shelf: NextShelf) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            shelf.title.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            letterSpacing = 1.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(top = 8.dp).semantics { heading() },
        )
        Text(shelf.source, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Section(title: String, where: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
            Text(where, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

@Composable
internal fun Card(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun HardcoverBadge() {
    Box(Modifier.size(34.dp).clip(CircleShape).background(HardcoverIndigo), contentAlignment = Alignment.Center) {
        Text("H", color = Color.White, fontWeight = FontWeight.ExtraBold)
    }
}

/** Tap star N for N stars. */
@Composable
internal fun StarPicker(rating: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (star in 1..5) {
            val filled = star <= rating
            Icon(
                if (filled) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "Rate $star star${if (star == 1) "" else "s"}",
                tint = if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onPick(star) }.padding(5.dp).size(36.dp),
            )
        }
    }
}

/** A scrolling column, as wide as book details at most. */
@Composable
internal fun Frame(imePadding: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Scaffold { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).let { if (imePadding) it.imePadding() else it },
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}
