package net.dexxicon.reader.shared.tour

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.shared.AddServerScreen
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.profile.ProfileAvatar
import net.dexxicon.reader.shared.profile.ProfileFields
import net.dexxicon.reader.shared.servers.ServerKind
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.Restore
import net.dexxicon.reader.core.data.backup.BackupLocation
import net.dexxicon.reader.shared.backup.BackupScreen
import net.dexxicon.reader.shared.backup.BackupWording
import net.dexxicon.reader.shared.backup.backupWebDavForm

/**
 * issue #557 — the first-open welcome: what the app is, add your first server (with Skip for
 * now), what Home, Library and Stats are for, the tour question, then Welcome and Start.
 *
 * [onTourAnswer] records the answer to "Turn on the tour?" as soon as it's given; [onFinish] is
 * Start. [onClose], when the welcome was opened again from Settings, lets Back leave it from the
 * first page; on a real first open there's nowhere to go back to.
 *
 * issue #937 — [serverOnly] is a profile added later: whoever is setting it up has seen the
 * welcome, so it's only asked for its first server.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun OnboardingScreen(
    container: AppContainer,
    onTourAnswer: (Boolean) -> Unit,
    onFinish: () -> Unit,
    onClose: (() -> Unit)? = null,
    serverOnly: Boolean = false,
) {
    var stepName by rememberSaveable { mutableStateOf((if (serverOnly) OnboardingStep.ADD else OnboardingStep.WELCOME).name) }
    var kindName by rememberSaveable { mutableStateOf(ServerKind.NATIVE.name) }
    val step = OnboardingStep.valueOf(stepName)
    // Past the server there's nothing to show an added profile: into the app.
    fun go(to: OnboardingStep) { if (serverOnly && to == OnboardingStep.HOME) onFinish() else stepName = to.name }
    val profiles = container.profiles
    var profileName by rememberSaveable { mutableStateOf(profiles?.active?.name.orEmpty()) }
    var profileColor by rememberSaveable { mutableStateOf(profiles?.active?.color ?: 0) }
    // issue #628 — a new install restoring from a backup instead of adding a server.
    var restoring by rememberSaveable { mutableStateOf(false) }
    if (restoring) {
        BackHandler { restoring = false }
        BackupScreen(
            container = container,
            onBack = { restoring = false },
            restoreFirst = true,
            onRestored = {
                restoring = false
                go(OnboardingStep.HOME)
            },
            webDavForm = backupWebDavForm(container),
        )
        return
    }

    val back = step.back.takeUnless { serverOnly && step == OnboardingStep.ADD }
    if (back != null) {
        BackHandler { go(back) }
    } else if (step == OnboardingStep.WELCOME && onClose != null) {
        BackHandler(onBack = onClose)
    }

    if (step == OnboardingStep.FORM) {
        // The same sign-in and test form as Add server, with the kind already picked.
        AddServerScreen(
            container = container,
            editingId = null,
            onBack = { go(OnboardingStep.ADD) },
            onSaved = { go(OnboardingStep.HOME) },
            initialKind = ServerKind.valueOf(kindName),
            onSkip = { go(OnboardingStep.HOME) },
            saveLabel = "Add and continue",
        )
        return
    }

    OnboardingFrame(
        label = step.label,
        onSkip = if (step.canSkip) ({ go(OnboardingStep.HOME) }) else null,
        dots = if (step == OnboardingStep.DONE || serverOnly) null else step.ordinal,
        onBack = back?.let { { go(it) } },
        nextLabel = step.nextLabel,
        onNext = {
            if (step == OnboardingStep.PROFILE) profiles?.let { it.edit(it.active, profileName, profileColor) }
            if (step == OnboardingStep.DONE) onFinish() else go(step.next)
        },
    ) {
        when (step) {
            OnboardingStep.WELCOME -> WelcomePage()
            OnboardingStep.PROFILE -> ProfilePage(profileName, { profileName = it }, profileColor, { profileColor = it })
            OnboardingStep.ADD -> AddPage(
                onPick = { row ->
                    kindName = row.kind.name
                    go(OnboardingStep.FORM)
                },
                restoreSubtitle = container.backupManager?.let { m ->
                    BackupWording.restoreFromBackupSubtitle(ios = BackupLocation.ICLOUD in m.locations)
                },
                onRestore = { restoring = true },
            )
            OnboardingStep.HOME, OnboardingStep.LIBRARY, OnboardingStep.STATS -> ExplainerPage(step)
            OnboardingStep.TOUR -> TourQuestion { on ->
                onTourAnswer(on)
                go(OnboardingStep.DONE)
            }
            OnboardingStep.DONE -> DonePage()
            OnboardingStep.FORM -> Unit
        }
    }
}

/**
 * issue #557 — for someone updating who already has servers: no welcome, just the tour offered
 * once. Either answer goes on into the app.
 */
@Composable
fun TourOfferScreen(onAnswer: (Boolean) -> Unit) {
    OnboardingFrame(label = "", onSkip = null, dots = null, onBack = null, nextLabel = null, onNext = {}) {
        TourQuestion(onAnswer)
    }
}

@Composable
private fun OnboardingFrame(
    label: String,
    onSkip: (() -> Unit)?,
    /** The step to mark in the dots, or null for none. */
    dots: Int?,
    onBack: (() -> Unit)?,
    nextLabel: String?,
    onNext: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (onSkip != null) TextButton(onClick = onSkip) { Text("Skip for now", fontWeight = FontWeight.Bold) }
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().align(Alignment.CenterHorizontally), content = content)
            }
            Column(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (dots != null) StepDots(dots, OnboardingStep.entries.size)
                if (onBack != null || nextLabel != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onBack != null) {
                            OutlinedButton(onClick = onBack, modifier = Modifier.height(54.dp)) {
                                Text("Back", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (nextLabel != null) {
                            Button(onClick = onNext, modifier = Modifier.weight(1f).height(54.dp)) {
                                Text(nextLabel, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepDots(current: Int, count: Int) {
    Row(
        Modifier.fillMaxWidth().semantics { contentDescription = "Step ${current + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        repeat(count) { i ->
            val on = i == current
            Box(
                Modifier
                    .size(width = if (on) 22.dp else 8.dp, height = 8.dp)
                    .background(
                        if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        CircleShape,
                    ),
            )
        }
    }
}

@Composable
private fun BigMark(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(26.dp)),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun Heading(text: String, size: Int) {
    Text(
        text,
        fontSize = size.sp,
        lineHeight = (size * 1.1f).sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.03f * size).sp,
        modifier = Modifier.semantics { heading() },
    )
}

/** The servers the welcome names. issue #668 — WebDAV folders too. */
internal val welcomeServers = listOf(
    "BookOrbit", "Grimmory", "Kavita", "Komga", "Calibre", "Audiobookshelf", "Stump", "Codex", "Storyteller",
    "OPDS catalogs", "WebDAV folders",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomePage() {
    Column(Modifier.padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        BigMark {
            Icon(
                Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(48.dp),
            )
        }
        Heading("Dexxicon Reader", 34)
        Text("One reader for all your book servers.", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp)
        Text(
            "Read books, comics and PDFs, and listen to audiobooks, from the servers you already run. " +
                "Your place, progress and highlights go back to the server.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            welcomeServers.forEach { name ->
                Text(
                    name,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .clip(RoundedCornerShape(15.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** issue #937 — the first profile: a name and a colour, both already filled in. */
@Composable
private fun ProfilePage(name: String, onName: (String) -> Unit, color: Int, onColor: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        ProfileAvatar(name, color, 96.dp)
        Heading("Create your profile", 28)
        Text(
            "Your servers, downloads, reading and settings are kept in it. It stays on this device.",
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurfaceVariant,
        )
        ProfileFields(name, onName, color, onColor)
        Row(
            Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Text(
                "Sharing this device? Add more profiles later in Settings, under Profiles.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun AddPage(onPick: (KindRow) -> Unit, restoreSubtitle: String?, onRestore: () -> Unit) {
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading("Add your first server", 28)
        Text(
            "Pick what you run. You can add more later in Settings, under Servers.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        Column {
            onboardingKinds.forEach { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onPick(row) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            row.mark,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(row.name, style = MaterialTheme.typography.titleMedium)
                        Text(row.sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // issue #628 — or bring everything back from a backup.
        if (restoreSubtitle != null) {
            OutlinedButton(
                onClick = onRestore,
                shape = RoundedCornerShape(30.dp),
                border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                contentPadding = PaddingValues(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(top = 8.dp),
            ) {
                Icon(Icons.Filled.Restore, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(
                        "Restore from backup",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(restoreSubtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun explainerTitle(step: OnboardingStep) = when (step) {
    OnboardingStep.LIBRARY -> "Library"
    OnboardingStep.STATS -> "Stats"
    else -> "Home"
}

private fun explainerText(step: OnboardingStep) = when (step) {
    OnboardingStep.LIBRARY ->
        "Every book on every server, in one place. Pick a library, search, show only one type, sort, " +
            "and switch between grid and list."
    OnboardingStep.STATS ->
        "Me is your own reading: time, books finished and your year in review. My Server is the " +
            "server’s side: what it holds and what’s being read."
    else ->
        "Pick up where you left off. Your books and audiobooks in progress, what’s On Deck, your " +
            "downloads, and any shelves you pin."
}

@Composable
private fun ExplainerPage(step: OnboardingStep) {
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        ScreenSketch(step)
        Heading(explainerTitle(step), 30)
        Text(explainerText(step), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// Sample cover colours for the sketches, as in the mockups.
private val sketchCovers = listOf(
    Color(0xFF1F4B3A), Color(0xFF17446E), Color(0xFFE3A72F), Color(0xFF8A5200), Color(0xFF233C9C),
    Color(0xFF5A0F1D), Color(0xFF6E3B54), Color(0xFF2F6670), Color(0xFF44505E), Color(0xFF2E4A7A),
    Color(0xFF6E2B35), Color(0xFF3D6B4F), Color(0xFF7A5A22), Color(0xFF5B3C73), Color(0xFF8C4A2F),
)

/** issue #557 — a small drawing of Home, Library or Stats in a phone, for its page. */
@Composable
private fun ScreenSketch(step: OnboardingStep) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .height(300.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainer)
            .semantics { contentDescription = "A picture of ${explainerTitle(step)}" },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier
                .padding(top = 24.dp)
                .width(190.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .border(5.dp, scheme.outlineVariant, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(scheme.background)
                .padding(start = 12.dp, end = 12.dp, top = 18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (step) {
                    OnboardingStep.LIBRARY -> LibrarySketch()
                    OnboardingStep.STATS -> StatsSketch()
                    else -> HomeSketch()
                }
            }
            NavSketch(
                on = when (step) { OnboardingStep.LIBRARY -> 1; OnboardingStep.STATS -> 2; else -> 0 },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            )
        }
    }
}

@Composable
private fun SketchLabel(text: String) {
    Text(text, fontSize = 9.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun CoverRow(from: Int, height: Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(46.dp, height).background(sketchCovers[from + i], RoundedCornerShape(4.dp)))
        }
    }
}

@Composable
private fun HomeSketch() {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF5B1532), RoundedCornerShape(12.dp)).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f).height(50.dp), verticalArrangement = Arrangement.Bottom) {
            Text("Jane Eyre", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 13.sp)
            Text("64% read", color = Color.White.copy(alpha = 0.8f), fontSize = 7.sp)
        }
        Box(Modifier.size(34.dp, 50.dp).background(Color(0xFF8C2F55), RoundedCornerShape(4.dp)))
    }
    SketchLabel("Continue reading")
    CoverRow(0, 62.dp)
    SketchLabel("Continue listening")
    CoverRow(3, 46.dp)
}

@Composable
private fun LibrarySketch() {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().height(20.dp).background(scheme.surfaceContainerHigh, CircleShape))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("View", "Type", "Sort").forEach { name ->
            Text(
                name,
                fontSize = 7.sp,
                modifier = Modifier.border(1.dp, scheme.outline, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
    }
    repeat(2) { r ->
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(3) { c ->
                Box(Modifier.size(46.dp, 64.dp).background(sketchCovers[6 + r * 3 + c], RoundedCornerShape(4.dp)))
            }
        }
    }
}

@Composable
private fun StatsSketch() {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh, CircleShape).padding(2.dp)) {
        Box(Modifier.weight(1f).height(18.dp).background(scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
            Text("Me", fontSize = 7.sp, color = scheme.onPrimary, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).height(18.dp), contentAlignment = Alignment.Center) {
            Text("My Server", fontSize = 7.sp, color = scheme.onSurfaceVariant)
        }
    }
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF0F3D35), RoundedCornerShape(10.dp)).padding(8.dp),
    ) {
        Text("YEAR IN REVIEW", color = Color.White.copy(alpha = 0.8f), fontSize = 6.sp, fontWeight = FontWeight.Bold)
        Text("Your year in books", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
    }
    Row(
        Modifier.fillMaxWidth().height(60.dp).background(scheme.surfaceContainerHigh, RoundedCornerShape(10.dp)).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        listOf(0.3f, 0.55f, 0.4f, 0.8f, 0.65f, 0.95f, 0.5f).forEach { h ->
            Box(Modifier.weight(1f).fillMaxHeight(h).background(scheme.primary, RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
private fun NavSketch(on: Int, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.background(scheme.secondaryContainer, CircleShape).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        repeat(4) { i ->
            Box(
                Modifier
                    .size(width = if (i == on) 40.dp else 22.dp, height = 22.dp)
                    .background(if (i == on) scheme.primary else Color.Transparent, CircleShape),
            )
        }
    }
}

/** issue #557 — "Turn on the tour?" Yes is highlighted already, with a ring and a tick. */
@Composable
private fun TourQuestion(onAnswer: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        BigMark {
            Icon(Icons.Filled.Explore, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(46.dp))
        }
        Heading("Turn on the tour?", 30)
        Text(
            "The first time you open Home, Library and Stats, a short tip shows what each part does. Each tip shows once.",
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurfaceVariant,
        )
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .border(3.dp, scheme.primary, CircleShape)
                    .padding(6.dp),
            ) {
                Button(
                    onClick = { onAnswer(true) },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Yes, show me around", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                }
            }
            OutlinedButton(
                onClick = { onAnswer(false) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(54.dp),
            ) {
                Text("No thanks", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Text(
                "Changed your mind? Turn it on or off any time in Settings, under Show the tour.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun DonePage() {
    Column(
        Modifier.fillMaxWidth().padding(top = 80.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            listOf(
                Triple(Color(0xFF8C2F55), 80.dp, -8f),
                Triple(Color(0xFF1F4B3A), 80.dp, 3f),
                Triple(Color(0xFF17446E), 80.dp, -2f),
                Triple(Color(0xFF8A5200), 54.dp, 6f),
            ).forEach { (color, height, angle) ->
                Box(Modifier.size(54.dp, height).rotate(angle).background(color, RoundedCornerShape(6.dp)))
            }
        }
        Heading("Welcome to Dexxicon Reader!", 34)
        Text(
            "Enjoy your reading experiences!",
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 27.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
