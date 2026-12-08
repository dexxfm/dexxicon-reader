package net.dexxicon.reader.shared.social

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.sites.MalTrendingBook
import net.dexxicon.reader.core.data.sites.MalTrendingRules
import net.dexxicon.reader.core.data.sites.TrendingService
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.data.social.TrendingBook
import net.dexxicon.reader.core.data.social.TrendingDetails
import net.dexxicon.reader.core.data.social.TrendingRepository
import net.dexxicon.reader.core.data.social.TrendingRules
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverTrendingPeriod
import net.dexxicon.reader.core.serverapi.mal.MalRankingType
import net.dexxicon.reader.shared.hardcover.HardcoverLoadingLine
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.hardcover.ReviewCard
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.sites.SiteBadge
import net.dexxicon.reader.shared.sites.SiteBrand

private val CARD = RoundedCornerShape(16.dp)

/** issue #576 — My feed | Trending, at the top of Social. */
@Composable
internal fun SocialViewSwitch(trending: Boolean, onPick: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceContainerHigh)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(false to "My feed", true to "Trending").forEach { (value, label) ->
            val on = value == trending
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (on) colors.primary else colors.surfaceContainerHigh)
                    .selectable(selected = on, role = Role.Tab) { onPick(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold,
                    color = if (on) colors.onPrimary else colors.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * issues #576, #595 — Social › Trending: the service and its option side by side (Hardcover's
 * period, MyAnimeList's ranking), then that list in the site's order, loading more as you scroll.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrendingPane(
    state: TrendingState,
    onOpenBook: (TrendingBook) -> Unit,
    onOpenManga: (MalTrendingBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) { state.shown() }
    Column(modifier.fillMaxSize()) {
        val services = state.services
        if (services != null && services.isEmpty()) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Message(
                    "Trending comes from Hardcover and MyAnimeList",
                    "Sign in to either in Settings › Reading sites to see what their readers are reading most.",
                )
            }
            return@Column
        }
        val service = state.service ?: return@Column
        val period = state.period ?: TrendingRules.DEFAULT_PERIOD
        val ranking = state.ranking ?: MalTrendingRules.DEFAULT_RANKING
        val mal = service == TrendingService.MYANIMELIST
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 520.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ServiceField(service, services.orEmpty(), state::pickService, Modifier.weight(1.15f))
            if (mal) {
                OptionField("RANKING", ranking, MalRankingType.entries, { it.label }, state::pick, Modifier.weight(1f))
            } else {
                OptionField("PERIOD", period, HardcoverTrendingPeriod.entries, TrendingRules::periodLabel, state::pick, Modifier.weight(1f))
            }
        }
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = state::refresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            val list = rememberLazyListState()
            val count = if (mal) state.manga.size else state.books.size
            val nearEnd by remember {
                derivedStateOf {
                    val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    last >= list.layoutInfo.totalItemsCount - 4
                }
            }
            LaunchedEffect(nearEnd, count) { if (nearEnd) state.loadMore() }
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 2.dp, bottom = FloatingNavClearance),
            ) {
                item(key = "line") {
                    Muted(
                        if (mal) MalTrendingRules.rankingLine(ranking) else TrendingRules.periodLine(period),
                        Modifier.padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
                    )
                }
                if (mal) {
                    itemsIndexed(state.manga, key = { _, book -> "mal:${book.id}" }) { _, book ->
                        LaunchedEffect(book.library) { state.countVolumes(book) }
                        MalTrendingRow(book, state.volumesOf(book), state.aniListFriends[book.id], onClick = { onOpenManga(book) })
                    }
                } else {
                    itemsIndexed(state.books, key = { _, book -> book.id }) { _, book ->
                        TrendingRow(book, state.friendsLine(book), onClick = { onOpenBook(book) })
                    }
                }
                val problem = state.problem
                when {
                    problem != null -> item(key = "problem") {
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                            HardcoverProblem("Couldn't load Trending", problem, state::retry)
                        }
                    }
                    state.loading -> item(key = "loading") {
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                            HardcoverLoadingLine(if (count == 0) "Loading Trending…" else "Loading more…")
                        }
                    }
                    count == 0 && !state.hasMore -> item(key = "empty") {
                        Box(Modifier.padding(horizontal = 8.dp)) {
                            if (mal) {
                                Message("Nothing ranked", "MyAnimeList has no ${ranking.label.lowercase()} list right now.")
                            } else {
                                Message("Nothing trending", "Hardcover has no list for ${TrendingRules.periodLabel(period).lowercase()} right now.")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun TrendingService.brand(): SiteBrand = when (this) {
    TrendingService.HARDCOVER -> SiteBrand.HARDCOVER
    TrendingService.MYANIMELIST -> SiteBrand.MYANIMELIST
}

/** A dropdown field: a small heading over the value, the chevron only when it opens a menu. */
@Composable
private fun FieldBox(
    heading: String,
    value: String,
    onClickLabel: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    badge: SiteBrand? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(CARD)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, CARD)
            .then(if (onClick != null) Modifier.clickable(role = Role.DropdownList, onClickLabel = onClickLabel, onClick = onClick) else Modifier)
            .padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        badge?.let { SiteBadge(it, 24) }
        Column(Modifier.weight(1f)) {
            Text(
                heading,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                color = colors.onSurfaceVariant,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onClick != null) Icon(Icons.Filled.ExpandMore, contentDescription = null)
    }
}

/** issue #595 — the sites you're signed in to; with only one it's a label, not a menu. */
@Composable
private fun ServiceField(
    service: TrendingService,
    services: List<TrendingService>,
    onPick: (TrendingService) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val menuWidth = rememberFieldMenuWidth()
    Box(modifier) {
        val menu = services.size > 1
        FieldBox(
            "SERVICE", service.label,
            onClickLabel = "Choose a site",
            onClick = if (menu) ({ open = true }) else null,
            modifier = menuWidth.field,
            badge = service.brand(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu) {
            services.forEach { option ->
                DropdownMenuItem(
                    leadingIcon = { SiteBadge(option.brand(), 26) },
                    text = {
                        Column {
                            Text(option.label, fontWeight = FontWeight.SemiBold)
                            Muted(option.line)
                        }
                    },
                    trailingIcon = { if (option == service) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
            Muted(
                "Only sites you're signed in to are listed. Comic Vine and Metron have no trending lists.",
                Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

/** The service's own option: Hardcover's period, MyAnimeList's ranking. */
@Composable
private fun <T> OptionField(
    heading: String,
    value: T,
    options: List<T>,
    label: (T) -> String,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val menuWidth = rememberFieldMenuWidth()
    Box(modifier) {
        FieldBox(heading, label(value), onClickLabel = "Choose", onClick = { open = true }, modifier = menuWidth.field)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option), fontWeight = if (option == value) FontWeight.ExtraBold else FontWeight.SemiBold) },
                    trailingIcon = { if (option == value) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

/** issue #595 — one manga: rank, cover, title, authors, score and members, then In your library. */
@Composable
private fun MalTrendingRow(book: MalTrendingBook, volumes: Int?, friends: String?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CARD)
            .clickable(role = Role.Button, onClickLabel = "Open", onClick = onClick)
            .heightIn(min = 84.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            book.rank.toString(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.ExtraBold,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            // Three digits fit: rankings run into the hundreds (issue #595).
            modifier = Modifier.width(36.dp),
        )
        Box(Modifier.width(46.dp)) {
            CoverImage(coverUrl = book.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            book.authors.take(2).joinToString(", ").ifEmpty { null }?.let { Muted(it) }
            MalTrendingRules.rowLine(book)?.let { RatingLine(it, book.mean != null) }
            val here = book.library
            when {
                here != null -> Text(
                    MalTrendingRules.libraryLine(here, volumes),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                // issue #603 — people you follow on AniList.
                friends != null -> Text(
                    friends,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One book: rank, cover, title, author, rating and readers, then In your library or friends. */
@Composable
private fun TrendingRow(book: TrendingBook, friends: String?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CARD)
            .clickable(role = Role.Button, onClickLabel = "Open", onClick = onClick)
            .heightIn(min = 84.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            book.rank.toString(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.ExtraBold,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            // Three digits fit: rankings run into the hundreds (issue #595).
            modifier = Modifier.width(36.dp),
        )
        Box(Modifier.width(46.dp)) {
            CoverImage(coverUrl = book.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            book.author?.let { Muted(it) }
            TrendingRules.rowLine(book)?.let { RatingLine(it, book.rating != null) }
            val here = book.library
            when {
                here != null -> Text(
                    TrendingRules.libraryLine(here),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                friends != null -> Text(
                    friends,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "★ 4.3 · 14,193 readers", the star drawn only when there's a rating. */
@Composable
internal fun RatingLine(text: String, rated: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clearAndSetSemantics { contentDescription = if (rated) "Rated $text" else text },
    ) {
        if (rated) {
            Icon(Icons.Filled.Star, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        }
        Muted(text, Modifier.padding(start = if (rated) 3.dp else 0.dp))
    }
}

/**
 * issue #576 — a trending book you don't have open in your library: Hardcover's details,
 * whether a server has it (searched by title and author), Want to read and Open on
 * Hardcover, then your friends with it and the most liked reviews.
 */
@Composable
fun TrendingBookScreen(
    repository: TrendingRepository,
    bookId: Int,
    onBack: () -> Unit,
    onOpenBook: (SocialLibraryLink) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var attempt by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf<TrendingBook?>(null) }
    var details by remember { mutableStateOf<SocialLoad<TrendingDetails>>(SocialLoad.Loading) }
    var library by remember { mutableStateOf<SocialLoad<SocialLibraryLink?>>(SocialLoad.Loading) }
    var status by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(bookId) { shown = repository.shown(bookId) }
    LaunchedEffect(bookId, attempt) {
        details = SocialLoad.Loading
        val loaded = repository.details(bookId)
        details = loaded
        if (loaded is SocialLoad.Ready) {
            shown = loaded.value.book
            status = loaded.value.yourStatus
        }
    }
    LaunchedEffect(bookId, attempt, shown != null) {
        val book = shown ?: return@LaunchedEffect
        library = SocialLoad.Loading
        library = repository.findInLibrary(book)
    }
    val book = shown
    DefaultsScaffold(book?.takeIf { it.rank > 0 }?.let { "Trending · #${it.rank}" } ?: "Trending", onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 32.dp)) {
            if (book == null) {
                when (val load = details) {
                    is SocialLoad.Failed -> HardcoverProblem("Couldn't load this book", load.message) {
                        repository.retryNow()
                        attempt++
                    }
                    else -> HardcoverLoadingLine("Loading…")
                }
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.width(96.dp)) {
                    CoverImage(coverUrl = book.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    TrendingRules.byLine(book)?.let { Muted(it) }
                    TrendingRules.ratingLine(book)?.let { RatingLine(it, book.rating != null) }
                }
            }
            Surface(shape = CARD, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (val here = library) {
                        SocialLoad.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Looking for it on your servers…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
                        }
                        is SocialLoad.Ready -> {
                            val link = here.value
                            if (link != null) {
                                Text(
                                    TrendingRules.libraryLine(link),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Button(onClick = { onOpenBook(link) }, modifier = Modifier.fillMaxWidth()) { Text("Open book") }
                            } else {
                                Text(
                                    "Not on your servers. They were searched by title and author.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        is SocialLoad.Failed -> Text(here.message, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val onShelf = status
                        if (onShelf == null) {
                            val primary = (library as? SocialLoad.Ready)?.value == null
                            val add: () -> Unit = {
                                adding = true
                                addProblem = null
                                scope.launch {
                                    when (val result = repository.wantToRead(book.id)) {
                                        is SocialLoad.Ready -> status = result.value
                                        is SocialLoad.Failed -> addProblem = result.message
                                        SocialLoad.Loading -> Unit
                                    }
                                    adding = false
                                }
                            }
                            if (primary) {
                                Button(onClick = add, enabled = !adding, modifier = Modifier.weight(1f)) { Text(if (adding) "Adding…" else "Want to read") }
                            } else {
                                OutlinedButton(onClick = add, enabled = !adding, modifier = Modifier.weight(1f)) { Text(if (adding) "Adding…" else "Want to read") }
                            }
                        }
                        OutlinedButton(onClick = { runCatching { uriHandler.openUri(book.webUrl) } }, modifier = Modifier.weight(1f)) {
                            Text("Open on Hardcover")
                        }
                    }
                    val onShelf = status
                    when {
                        addProblem != null -> Text(addProblem.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        onShelf != null -> Muted("On your Hardcover shelves: $onShelf.")
                        else -> Muted("Want to read puts it on your Want to Read shelf on Hardcover.")
                    }
                }
            }
            book.description?.let { Description(it) }
            when (val load = details) {
                SocialLoad.Loading -> HardcoverLoadingLine("Loading friends and reviews…")
                is SocialLoad.Failed -> HardcoverProblem("Couldn't load friends and reviews", load.message) {
                    repository.retryNow()
                    attempt++
                }
                is SocialLoad.Ready -> {
                    FriendsSection(load.value.friends, Modifier.padding(top = 4.dp))
                    val reviews = load.value.reviews
                    if (reviews.isNotEmpty()) {
                        Text(
                            "MOST LIKED ON HARDCOVER",
                            style = MaterialTheme.typography.labelLarge,
                            letterSpacing = 1.2.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        val spoilers = remember(load) { mutableStateMapOf<Int, Boolean>() }
                        reviews.forEach { review ->
                            ReviewCard(review, spoilerShown = spoilers[review.id] == true, onShowSpoiler = { spoilers[review.id] = true })
                        }
                        TextButton(onClick = { runCatching { uriHandler.openUri(book.webUrl) } }) { Text("More reviews on Hardcover") }
                    }
                }
            }
        }
    }
}

/** Hardcover's description, four lines until tapped. */
@Composable
internal fun Description(text: String) {
    var expanded by remember(text) { mutableStateOf(false) }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = if (expanded) Int.MAX_VALUE else 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clickable(role = Role.Button, onClickLabel = if (expanded) "Show less" else "Show all") { expanded = !expanded },
    )
}
