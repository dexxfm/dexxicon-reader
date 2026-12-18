package net.dexxicon.reader.shared.endofbook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.model.IssueEntry
import net.dexxicon.reader.core.model.IssueText
import net.dexxicon.reader.shared.cawpile.RateWithCawpileButton
import net.dexxicon.reader.shared.library.MagazineRef
import net.dexxicon.reader.shared.library.magazineRefOf

// issue #784 — the words of the end of an issue, kept apart so they can be tested.

/** The up-to-date card's text: which issue is the newest, and where the next one will show. */
fun upToDateText(newest: String, serverName: String): String =
    "$newest is the newest issue on $serverName. New issues show first in Library › Magazines when they arrive."

/** "No. 28 · Field & Lantern": the next issue's number and its magazine. */
fun issueNumberLine(issue: IssueEntry, magazine: String?): String =
    listOfNotNull(IssueText.number(issue.issue), magazine).joinToString(" · ")

/** "Downloaded · 96 pages", or whichever of the two is known; null for neither. */
fun issueFileLine(issue: IssueEntry, downloaded: Boolean): String? =
    listOfNotNull("Downloaded".takeIf { downloaded }, issue.pageCount?.takeIf { it > 0 }?.let { "$it pages" })
        .joinToString(" · ").ifEmpty { null }

/** A row's second line: "No. 29", "No. 31 · Special issue", "Downloaded". */
fun issueRowLine(issue: IssueEntry, downloaded: Boolean, usualMonths: Int? = null): String? =
    listOfNotNull(IssueText.number(issue.issue), IssueText.note(issue.issue, usualMonths), "Downloaded".takeIf { downloaded })
        .joinToString(" · ").ifEmpty { null }

/** "5 more unread". */
fun moreUnreadText(n: Int): String = "$n more unread"

/**
 * issue #784 — What's next after an issue (boards 7 and 8): the banner with Undo, the next issue
 * with Read and the unread ones after it, or "You're up to date" with the older ones not read
 * yet; then the optional stars, kept on the issue's own server.
 */
@Composable
internal fun IssueWhatsNext(
    state: EndOfBookState,
    onClose: () -> Unit,
    onOpenBook: (SocialLibraryLink) -> Unit,
    onRead: (SocialLibraryLink) -> Unit,
    onOpenMagazine: (MagazineRef) -> Unit,
    /** issue #802 — the CAWPILE editor, from "Rate with CAWPILE" under the stars. */
    onOpenCawpile: () -> Unit,
) {
    val detail = state.detail ?: return
    val issue = detail.summary.issue ?: return
    val colors = MaterialTheme.colorScheme
    val magazine = issue.magazineName
    val link: (IssueEntry) -> SocialLibraryLink = { SocialLibraryLink(it.serverId, state.serverName, bookId = it.bookId) }
    Frame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "What's next",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            FilledTonalButton(onClick = onClose, modifier = Modifier.heightIn(min = 44.dp)) { Text("Done", fontWeight = FontWeight.Bold) }
        }
        finishedBanner(IssueText.title(issue, detail.summary.title), state.serverName, state.markedRead, state.undone)?.let { line ->
            Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                    if (state.markedRead && !state.undone) {
                        TextButton(onClick = state::undo) { Text("Undo", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }

        val plan = state.issuePlan
        when {
            state.issuePlanFailed -> Text(
                "Couldn't load the other issues${magazine?.let { " of $it" }.orEmpty()}.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            plan == null -> Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            plan.upToDate -> {
                Card {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = colors.primary, modifier = Modifier.size(40.dp))
                        Text("You're up to date", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        Text(
                            upToDateText(plan.newest?.name ?: IssueText.title(issue, detail.summary.title), state.serverName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (plan.olderUnread.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        IssueSectionTitle("OLDER ISSUES YOU HAVEN'T READ")
                        plan.olderUnread.forEach { older ->
                            IssueRow(older, state.downloadedIssues, plan.usualMonths, onOpen = { onOpenBook(link(older)) }, onRead = { onRead(link(older)) })
                        }
                    }
                }
            }
            else -> {
                plan.next?.let { next ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        IssueSectionTitle("NEXT ISSUE")
                        NextIssueCard(next, magazine, downloaded = next.bookId in state.downloadedIssues, onOpen = { onOpenBook(link(next)) }, onRead = { onRead(link(next)) })
                    }
                }
                if (plan.afterThat.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        IssueSectionTitle("AFTER THAT", moreUnreadText(plan.moreUnread))
                        plan.afterThat.forEach { after ->
                            IssueRow(after, state.downloadedIssues, plan.usualMonths, onOpen = { onOpenBook(link(after)) }, onRead = null)
                        }
                    }
                }
            }
        }
        magazineRefOf(detail.summary.serverId, issue)?.let { ref ->
            TextButton(onClick = { onOpenMagazine(ref) }) {
                Text("All issues of ${ref.name}", fontWeight = FontWeight.Bold)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            IssueSectionTitle("RATE THIS ISSUE", "optional · on ${state.serverName}", trailingEnd = false)
            StarPicker(state.stars) { state.rateIssue(it) }
            if (state.cawpileOn) RateWithCawpileButton(onOpenCawpile)
        }
    }
}

@Composable
private fun IssueSectionTitle(title: String, note: String? = null, trailingEnd: Boolean = true) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            letterSpacing = 1.sp,
            fontWeight = FontWeight.Bold,
            modifier = (if (trailingEnd) Modifier.weight(1f) else Modifier).semantics { heading() },
        )
        note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun NextIssueCard(next: IssueEntry, magazine: String?, downloaded: Boolean, onOpen: () -> Unit, onRead: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceContainer, modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.width(96.dp)) { CoverImage(next.coverUrl, contentDescription = null, aspectRatio = next.coverAspect ?: (3f / 4f)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(next.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                issueNumberLine(next, magazine).takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                issueFileLine(next, downloaded)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Button(onClick = onRead, modifier = Modifier.padding(top = 6.dp).heightIn(min = 44.dp)) {
                    Text("Read", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun IssueRow(issue: IssueEntry, downloaded: Set<String>, usualMonths: Int?, onOpen: () -> Unit, onRead: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(40.dp)) { CoverImage(issue.coverUrl, contentDescription = null, aspectRatio = issue.coverAspect ?: (3f / 4f)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(issue.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            issueRowLine(issue, issue.bookId in downloaded, usualMonths)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        onRead?.let { read ->
            Button(onClick = read, modifier = Modifier.heightIn(min = 40.dp)) { Text("Read", fontWeight = FontWeight.Bold) }
        }
    }
}
