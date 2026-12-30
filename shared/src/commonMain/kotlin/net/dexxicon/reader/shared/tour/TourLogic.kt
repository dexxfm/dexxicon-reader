package net.dexxicon.reader.shared.tour

import net.dexxicon.reader.core.datastore.TourPrefs
import net.dexxicon.reader.shared.servers.ServerKind

/**
 * issue #557 — the steps of the first-open welcome, in order: what the app is, your profile
 * (issue #937), add your first
 * server (the kind list, then the Add server form), what Home, Library and Stats are for, the tour
 * question, then Welcome and Start.
 */
enum class OnboardingStep {
    WELCOME, PROFILE, ADD, FORM, HOME, LIBRARY, STATS, TOUR, DONE;

    /** The next step. Adding a server, or skipping it, both go on to Home's page. */
    val next: OnboardingStep get() = entries.getOrElse(ordinal + 1) { DONE }

    /**
     * The step Back goes to, or null where there's no Back: the first page, the tour question
     * (answered with its own buttons) and the last page. Back from Home's page skips the form,
     * which is only reached by picking a kind of server.
     */
    val back: OnboardingStep?
        get() = when (this) {
            WELCOME, TOUR, DONE -> null
            HOME -> ADD
            else -> entries[ordinal - 1]
        }

    /** Skip for now, on both add steps. */
    val canSkip: Boolean get() = this == ADD || this == FORM

    /** The small label at the top. */
    val label: String
        get() = when (this) {
            WELCOME, DONE -> ""
            PROFILE -> "Your profile"
            ADD, FORM -> "Your first server"
            HOME, LIBRARY, STATS -> "What’s where"
            TOUR -> "Almost done"
        }

    /** The main button's words; null where the step has its own (the tour question, the form). */
    val nextLabel: String?
        get() = when (this) {
            WELCOME -> "Get started"
            PROFILE, ADD, HOME, LIBRARY, STATS -> "Next"
            DONE -> "Start"
            FORM, TOUR -> null
        }
}

/** issue #557 — what the app shows when it opens. */
enum class FirstOpen {
    /** Nothing: the welcome has been answered. */
    NONE,
    /** A new user: the welcome, from the start. */
    WELCOME,
    /** Someone updating, who already has servers: no welcome, but the tour is offered once. */
    TOUR_OFFER,
}

/** issue #557 — a new user gets the welcome; one who already has servers is offered the tour. */
fun firstOpen(welcomeDone: Boolean?, hasServers: Boolean): FirstOpen = when {
    welcomeDone == true -> FirstOpen.NONE
    hasServers -> FirstOpen.TOUR_OFFER
    else -> FirstOpen.WELCOME
}

/** issue #557 — the screens with a tip. [key] is what's stored once it has been shown. */
enum class TourStop(val key: String) { HOME("home"), LIBRARY("library"), STATS("stats") }

/** issue #557 — whether [stop]'s tip shows now: the tour is on and it hasn't been shown yet. */
fun TourPrefs.tipDue(stop: TourStop): Boolean =
    welcomeDone == true && tourOn && stop.key !in tourSeen

/** issue #557 — the Library tips, in the order the controls sit on the screen. */
enum class LibraryTip(val title: String, val text: String) {
    SEARCH("Search", "Find a book by its title or author, across every server."),
    VIEW("View", "Books, or your servers’ series and collections."),
    TYPE("Type", "Show only books, comics, audiobooks or PDFs. All shows everything."),
    SORT("Sort", "Recently added, by title, or by series."),
    LIBRARY("Library", "Browse one library or all of them together. Each server’s libraries are listed here."),
    LAYOUT("Grid or list", "Covers in a grid, or a list with more detail. Each screen remembers its own."),
}

/** The tips for the controls showing now (the library picker only shows with two libraries or more). */
fun libraryTips(showing: Set<LibraryTip>): List<LibraryTip> = LibraryTip.entries.filter { it in showing }

/** "2 OF 5". */
fun tipCount(index: Int, total: Int): String = "${index + 1} OF $total"

/** issue #557 — one row of the short kind list on "Add your first server". */
data class KindRow(val mark: String, val name: String, val sub: String, val kind: ServerKind)

/** The short list: one row per family, opening the Add server form with that kind picked. */
val onboardingKinds: List<KindRow> = listOf(
    KindRow("B", "BookOrbit or Grimmory", "Books, comics and audiobooks", ServerKind.NATIVE),
    KindRow("Kv", "Kavita", "Comics, manga and books", ServerKind.KAVITA),
    KindRow("Km", "Komga", "Comics and manga", ServerKind.KOMGA),
    KindRow("C", "Calibre", "The Calibre content server", ServerKind.CALIBRE),
    KindRow("A", "Audiobookshelf", "Audiobooks and podcasts", ServerKind.AUDIOBOOKSHELF),
    KindRow("S", "Stump, Codex or Storyteller", "Comics, books and read-along", ServerKind.STUMP),
    // issue #668 — WebDAV folders (#616) for books kept on Nextcloud, ownCloud or a NAS.
    KindRow("W", "WebDAV folder", "Nextcloud, ownCloud or a network drive (NAS)", ServerKind.WEBDAV),
    KindRow("O", "OPDS catalog", "Calibre-Web, Gutenberg and more", ServerKind.OPDS),
)
