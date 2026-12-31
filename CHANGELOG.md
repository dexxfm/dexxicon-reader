# Changelog

## 2.7.3 — 2026-12-31

**Profiles**

- **Share one device** (#937): each profile has its own servers, sign-ins, downloads, reading and settings, so a tablet can be handed over without your books showing. Add one in Settings › Profiles. With two or more, switch with the round button at the top of Home, or at the foot of the side menu on a tablet.
  - What's on your device now becomes the first profile, "My profile". Nothing moves and nothing has to be set up again.
  - A profile can have a 4-digit PIN, and the app can ask who's reading each time it starts. The PIN keeps people out inside the app; it doesn't encrypt anything.

**Books**

- **Pick a book's format** (#932), suggested by RobinD42: a book your BookOrbit or Grimmory server has in several formats, such as EPUB and PDF, shows a Format list above Read. Each format keeps its own download, reading position and bookmarks.
- **Audiobooks ask about their book too** (#931), reported by RobinD42: "Make available offline" on an audiobook with a paired book now offers both, or the audiobook only.

**Fixes**

- **Home fills in after the first setup** (#930), reported by RobinD42: it stayed empty until pulled down to refresh. When there's nothing to show yet, it has a button that opens the Library.
- **An X clears a search field** (#933), suggested by RobinD42.
- **Android: the EPUB reader's header and footer sit at the screen's edge** (#940), reported by sdewer: with "Always show header/footer" on, they no longer leave room for hidden system buttons. Books are split into pages again once, because the page is a little taller. With the E-ink theme their text is now black, in every reader.
- **Android 10 to 14: the clock and icons are light on the dark status bar** (#922) in the light theme too.

## 2.7.2 — 2026-12-28

- **CBR comics open much sooner** (#923): a CBR is now read page by page, and one on your server opens while it's still downloading. Before, the app downloaded the whole file and converted it before showing page 1. The converted copies it kept are deleted, which frees space.
- **Guided view answers taps at once** (#924): a tap at the side of the page moves to the next or previous panel straight away, like a swipe. Double-tapping a panel to go to it now works in the middle half of the screen.
- **A new app icon** (#927): the fox now has a book.

On iPhone and iPad this follows 2.7.0. On Android it also has the PDF fix from 2.7.1.

## 2.7.1 — 2026-12-24

- **Android: PDFs open again on Android 12 to 14** (#919): on phones with a recent Google system update, opening any PDF crashed the app.

This is 2.7.0 plus the fix from 2.6.5, for Android. If you moved from 2.7.0 to 2.6.5, this brings back Read Along (AI) and the other new features. The iPhone and iPad app doesn't have this problem and stays at 2.7.0.

## 2.7.0 — 2026-12-23

**Read Along (AI)**

- **Listen to an audiobook and follow it in the book** (#870): when a book is paired with its audiobook, or your server keeps them as one book, each sentence is shaded as it's read and the pages turn by themselves. Open the book, tap the headphones button and choose Read Along (AI).
  - It runs on your device. A listening model is downloaded once (60 MB, after asking), and nothing you listen to is sent anywhere.
  - It starts within seconds and matches the rest while you listen. What it has matched is kept for the next time.
  - If the audiobook doesn't match the book, it says so and plays without shading.
  - It works in Chinese, Japanese and Thai too (#898).
  - Settings has a switch for it and a way to remove the model.
- The headphones button now opens a **Listen** menu, with Read Along (AI) and Read aloud.

**Books and phones that aren't in English**

- **Arabic and Hebrew titles, descriptions, highlights and reviews** read in the right order, from the right (#895).
- **Russian, Greek and Vietnamese** titles match the rest of the app (#899). The missing letters come from the Manrope typeface.
- **Sorting** follows your device's alphabet: "Émile" stands with the E's, not after Z (#900).
- **The book page names the language**: "Chinese" instead of "zho" (#901).
- **X-Ray** works with AI in languages without capital letters, such as Chinese and Arabic. Without AI it now says why it can't find names there, and it no longer lists everyday German nouns (#897).
- **Android phones set to Arabic or Hebrew:** swipes in comics go the same way as taps (#896).

**Fixes**

- **The end of a book opens on tablets and with small text** (#908): "Review & what's next" didn't appear when the last page held a lot of text. On iPhone and iPad it could also open one page early.
- **Android, Curl:** a short swipe on a book's last page no longer goes back a page (#904).

## 2.6.5 — 2026-12-24

- **Android: PDFs open again on Android 12 to 14** (#919): on phones with a recent Google system update, opening any PDF crashed the app. This has been so since 2.6.0.

This is 2.6.4 with only this fix, for Android. Read Along (AI) and the other new features of 2.7.0 are not in it. The iPhone and iPad app doesn't have this problem.

## 2.6.4 — 2026-12-23

- **Books with titles in Chinese and other non-Latin scripts all show** (#888), reported by mel2oo: the Library took them for copies of one book and showed only the first. Matching a book with its audiobook now works for these titles too.
- **Broken EPUB chapters show their text** (#889), reported by mel2oo: a chapter with a mistake in its code showed a red error box instead of the page. The app now repairs it as you read; your file isn't changed. Chapters saved in GBK, Big5, UTF-16 and other older encodings show too.
- **Read-along no longer crashes on long books with word-by-word highlighting** (#890): BookOrbit's list of words for such a book could use up the device's memory.
- **Descriptions show accented letters** (#893): "très célèbre" instead of "tr&egrave;s c&eacute;l&egrave;bre".
- **Android: edge taps follow right-to-left EPUBs** (#894): in Arabic and Hebrew books, and manga EPUBs that read right to left, the left edge goes to the next page. Swipes in the margins follow too.

## 2.6.3 — 2026-12-21

- **iPhone and iPad: SSO stays signed in across app updates** (#878): the app now keeps the cookie BookOrbit uses to renew a sign-in, so an SSO sign-in no longer asks again after an update or a long break.
- **iPhone and iPad: SSO can use passkeys** (#867), reported by Waffull: single sign-on opens in Apple's sign-in sheet, which shares Safari's passkeys and saved passwords. Your identity provider (Authentik, Keycloak and others) must allow the app's address. Add it beside the one you already have:
  - Grimmory: `grimmory://oauth2-callback`
  - BookOrbit: `bookorbit://oauth2-callback`
  - Audiobookshelf: `dexxicon://oauth`, in Allowed Mobile Redirect URIs
  If it isn't allowed, the app signs in in its own window as before and tells you which address to add. The README has step-by-step instructions.
- **iPhone and iPad: Settings › Report a problem** (#874): send the app's logs by email, as on Android. On both platforms "Preparing the report…" shows while the logs are gathered.
- **X-Ray on Pixel 9 and other phones with Google's built-in AI** (#871): X-Ray uses it even after a translation, and translation works after X-Ray.
- **Audiobookshelf: books with both an audiobook and an EPUB offer both** (#873), Read and Listen. Audiobooks already downloaded from such books need downloading again.
- **Very long single-file audiobooks play** (#872): an audiobook of 60 hours or more no longer runs out of memory on Android.
- **Clearer audiobook errors** (#880): "Couldn't reach the server" shows only when the connection really failed; otherwise the message says the audiobook couldn't be played, or is too large for the device.

## 2.6.2 — 2026-12-20 (iPhone and iPad only)

- **iPhone Duo: EPUB pages turn past the end of a chapter** (#864): on screens where the page came out a fraction of a point wide, a turn on a chapter's last page played the curl (or slide) but stayed on the same page, so the first pages of a book seemed stuck.

## 2.6.1 — 2026-12-19

- **X-Ray says why there's no summary** (#852): when the built-in AI can't write a summary, the card tells you why, and offers Try again when it might work later.
- **Curl pages turn on slanting drags** (#854): a drag that isn't straight across still turns the page, and a drag never counts as a tap that opens the controls.
- **Curl stays between the bars while the controls show** (#861), on Android and iPhone, and on iPhone an EPUB page curls from its margins then too (#856).
- **Reader settings take 40% of the screen** (#857), up from a third, so the switches are easier to reach and scroll.
- **Book page: Read keeps its label on one line** (#859): beside Track / Peek when there's room, and stacked above it on narrow panes such as a tablet's book page.

## 2.6.0 — 2026-12-19

- **New: X-Ray** (#811): the people, places and things in a book are underlined, and a tap shows a card about them with where they come up. The book's cast list sits behind one button, and X-Ray only shows what you've read so far. Summaries are written on the phone by its built-in AI: Gemini Nano on Android and Apple Intelligence on iPhone. A phone that can get Gemini Nano downloads it (#844), and an iPhone waits for Apple Intelligence to be ready or turned on (#848). Phones without built-in AI and with 6 GB of memory or more can download a small AI model (Qwen3.5 2B, 1.3 GB) once. X-Ray works in EPUB and PDF books.
- **New: Peek** (#822), suggested by RobinD42: read a book without saving your place or syncing your progress. A Track / Peek switch sits beside Read on the book's page; bookmarks, highlights and notes still save.
- **Audiobooks** (#819, #821), suggested by RobinD42: a book's page shows an audiobook's length, and the player can show the current chapter's progress, with a button to swap between chapter and whole book.
- **One reader button for Chapters, Bookmarks and Highlights** (#828, #830).
- **Library: an Unread only switch** (#832) in the Type menu shows the books you haven't finished or put aside.
- **Text fills the width your margins allow** (#839): on small text and tablets, lines are no longer cut short. The E-ink theme starts with narrow margins and justified text.
- **Reader settings take the bottom third of the screen** (#840), so you can see each change on the page as you make it. A tap on the page closes them.
- **Fixes**: BookOrbit Stats no longer mistakes a server error for an older server (#841).

## 2.5.1 — 2026-12-18

- **"Read" is now "Finished"** (#820), suggested by RobinD42: the reading status matches BookOrbit and Grimmory, and "Mark as finished" replaces "Mark as read". Hardcover, MyAnimeList and AniList keep their own names.
- **iPhone and iPad: a PDF opens at your page** (#823): it no longer sometimes jumps back to page 1 just after opening.

## 2.5.0 — 2026-12-18

- **New: Curl page turn** (#805, #807, #813): the page folds back under your finger like paper, in comics, PDFs and EPUB books, on phones and tablets. Drag, flick or tap. A PDF page curls from its own corner. Curl is now the default, listed Curl, Slide, Instant; the E-ink theme uses Instant (#814). If you were using Slide, the app asks once whether to switch (#817).
- **New: export highlights to Readwise** (#796, #618): send your highlights and notes to Readwise with your Readwise token, from a book or from Settings › Export highlights.
- **New: BookOrbit reading history** (#798): every finished read by month, with a year or quarter summary, and each read's own stars and CAWPILE.
- **New: CAWPILE card on Stats › Me** (#799), and **Arrange Stats** (#800): choose which Stats cards show and drag them into your own order.
- **Rate with CAWPILE everywhere a book is rated** (#802): a button under the stars opens the same CAWPILE editor as the book's page.
- **Turning the device keeps your page** (#809): going from two pages to one shows the later page, and turning back shows the pair that holds it. In comics, EPUB books and, on iPad, PDFs.
- **Fixes**: PDF page turns no longer stutter now and then (#739); a quarterly magazine's seasons aren't labelled "Double issue" (#794).

## 2.4.2 — 2026-12-16

- **New: magazines for BookOrbit 3.13.0** (#784): Library › View › Magazines lists a server's magazines, newest issue first. A magazine opens to a row per year and each issue is named by its date ("July–August 2024"). Finishing an issue offers the next one, and new issues of one magazine stack together on Home. Reading status and stars for an issue stay on its own server (#792).
- **New: CAWPILE ratings for BookOrbit** (#783): turn on Rate with CAWPILE in a BookOrbit server's Edit screen to score a book on seven parts that set its stars.
- **PDF bookmarks sync with BookOrbit 3.13.0** (#785): they're shared both ways with BookOrbit's web reader as page bookmarks.
- **Stats, Me and Year in Review work on BookOrbit 3.13.0** (#782), which removed the statistics routes they used.
- **Read aloud explains Samsung's voices** (#773): Samsung keeps its speech engine for its own apps, so the voice list now says that read aloud uses Google's voices instead.
- **After a restore, Sign in goes away once a server is signed in** (#776), reported by RobinD42, and catalogs with no account aren't listed.

## 2.4.1 — 2026-12-16

- **New: bigger dictionaries** (#768), suggested by RobinD42: download reader.dict's full English dictionary, with about 1.5 million words, pronunciations and word histories, or keep Open English WordNet as the compact choice. A book in another language offers that language's own dictionary, and you can add StarDict dictionaries of your own. When two dictionaries have a word, a menu switches between them; Settings lists them by book language, in an order you choose.
- **Android: translation works again** (#774): in 2.4.0, translating crashed the app.
- **Comics use less memory** (#771): back to what they used before 2.4.0's picture settings.

## 2.4.0 — 2026-12-15

- **New: dictionary and translation** (#619): select a word or a passage in a book to look it up or translate it. English definitions work without a connection and other languages come from Wiktionary. Translation is by Google on Android and by Apple on iPhone (iOS 18 and later). Words you look up can be saved.
- **New: MOBI, AZW3 and FB2 books** (#620): the app turns them into EPUB on the device and opens them in the normal reader, with highlights, read aloud and the dictionary. When a book also has an EPUB, the EPUB opens. Copy-protected Kindle files can't be opened.
- **New: Google Drive, OneDrive and iCloud backups** (#756): back up to any of them as well as WebDAV. Changing where backups go makes a backup there at once, a sign-in that has run out is mentioned once when you open the app, and a full drive is named as full.
- **New: picture settings for comics** (#622): trim borders, restore faded pages, sharpen and reduce noise, for one comic, a series or all comics. Press and hold to compare with the original.
- **New: rename and delete collections** (#743) on BookOrbit, Grimmory, Kavita, Komga, Audiobookshelf and Storyteller. Sharing and copying a collection are in its ⋮ menu.
- **Read aloud** (#757, #758, #764): one menu for language and country, such as "English (United States)", with the best voice chosen by default. The app uses your phone's own speech engine (Samsung's or Google's) and lists its voices, and reads in the language you picked rather than the book's.
- **BookOrbit: books merged with their audiobook** (#755), reported by RobinD42: both are listed, with Read and Listen.
- **Android: smaller download on GitHub** (#619): the APK there is now for 64-bit ARM phones only, which keeps it at about 39 MB with translation added. Google Play still installs on every phone it did.

## 2.3.0 — 2026-12-13

- **New: guided view for comics** (#621, #747): each page shows whole first, then one panel at a time in reading order with the rest dimmed. Tap the sides or swipe to step. It replaces Smart zoom, and is in the reading settings, off by default.
- **New: add books to collections** (#732, #731): put a book in a collection on your server, take it out, or create a new collection, from the book's page or by pressing and holding its cover. For BookOrbit, Grimmory, Kavita, Komga, Audiobookshelf and Storyteller.
- **New: brightness by dragging** (#702), by RobinD42: drag two fingers up or down on the left side of the page while reading. The old brightness comes back when you close the book, and a switch turns it off.
- **New: keep the screen on while reading** (#700), by RobinD42: in books, PDFs and comics, until 10 minutes pass without a touch. Off by default.
- **New: four reader themes** (#704), by RobinD42: Fern, Arctic, Amber Night and Dark Moss.
- **Faster** (#707, #709, #723, #738): downloaded books and audiobooks open without waiting for the server, comics load the page you're on first, and on iPhone a comic on the server opens page by page instead of downloading whole. The app is also smaller and starts faster on Android.
- **iPhone: downloads** (#719, #742): a download cut off by closing the app starts again when you open it, and downloaded MP3 audiobooks play.
- **Read aloud** (#715, #730): the small player no longer covers the last line, and "Read from here" moves the voice to the paragraph you chose.
- **Android: text selection** (#726): the handles sit at the words you selected.
- **Other fixes**: on tablets and small phones, the buttons on a book's page no longer squeeze their words (#751); saving a copy doesn't double the file extension (#684); removing a Kavita server also removes its readers' names (#721).

## 2.2.1 — 2026-12-12

- **Reader: a middle tap keeps your place** (#699): showing or hiding the controls no longer moves the text. With the controls hidden, the same text is drawn larger; with them shown, it is drawn smaller and nothing covers it.
- **Reader: tap areas** (#699): the left and right quarters of the screen turn the page and the middle half shows or hides the controls, in books, PDFs and comics. On iPhone and iPad, "Tap edges to turn pages" now also applies to taps on the text.
- **Reader: Auto page layout** (#706, #693, #624): one page when the screen is upright, two when a large screen is sideways, for books and comics. Showing or hiding the toolbar no longer changes it.
- **iPhone and iPad: less empty space above the text** (#699), so more of the book fits on each page.
- **Reader footer** (#695): a long chapter title no longer runs into the page number.
- **Audiobook player** (#698): the cover is sized so every control shows without scrolling.

## 2.2.0 — 2026-12-10

- **New: Read aloud** (#611): the EPUB reader reads any book with the device's own voice, highlighting each sentence.
- **New: WebDAV folders** (#616, #642): read books and play audiobooks from Nextcloud, ownCloud, a NAS or any WebDAV server, browsed by folder. Reading and listening places are kept in a small file beside each book.
- **New: backups** (#628, #660): back up the app's settings, servers (without passwords) and reading places to a WebDAV server, by hand or daily on Wi-Fi, and restore them on a new device. Google Drive, OneDrive and iCloud are listed but not set up yet.
- **New: comics across a series** (#612, #635, #636): past the last page of an issue, a short page marks it read and goes on to the next issue, or continue directly; a review page at the end of the run.
- **New: E-ink** (#613): an E-ink reader theme, an app-wide E-ink look, Instant page turns and Screen refresh.
- **New: pair books with their audiobooks** (#617): on one server or two, with Listen and a chapter hand-off both ways.
- **New: header and footer bars in the reader** (#607, #625, #626, #687, #688), by RobinD42: choose what shows at the top and bottom, such as chapter, page, progress and time. By default the footer shows the chapter number, the chapter title, and the page and progress; the page number above the slider is gone, and the EPUB slider shows the chapter name while you drag it (#692).
- **Changed: fullscreen** (#686): there's no fullscreen button. A tap in the middle of the page hides the controls, the status bar and the bars together; "Always show header/footer" keeps the bars.
- **Audiobooks made of several files** (#614, #640, #674): cast them, play every file from BookOrbit, and download them from WebDAV and Audiobookshelf for offline listening.
- **Fixes**: comics count pages the same on iPhone and Android and finish on the last page (#656, #657, #643–#646); messages show above the mini player (#641); a missing cached cover no longer marks a server offline (#659); iPhone picks up another device's newer listening place on every server (#680); downloads of books inside WebDAV folders (#679); cast skips 5 s / 15 s (#637, #658); and smaller fixes (#638, #639, #668–#670).

## 2.1.1 — 2026-12-08

- **New: a scrub bar in the EPUB reader** (#615), as in the PDF and comic readers: "Page 157 of 313 · Chapter 12" over a slider, with a mark where each chapter starts. Drag and let go to jump; the label shows the page and chapter you'll land on.

## 2.1.0 — 2026-12-08

- **New: the end of a book** (#583): after the last page or the end of an audiobook, a review
  page marks the book Read (with Undo) and takes stars and a review. What's next follows: next
  in the series, books like it, more in its genre and more by the author, arranged in
  Settings › Books and Audiobooks.
- **New: MyAnimeList for manga** (#585): sign in, and status, volumes, chapters and score stay in
  step per series. A series panel on book details, the status lists in Collections, and Update
  MyAnimeList at the end of a volume (#589).
- **New: Comic Vine and Metron for comics** (#586, #587): an issue panel (arc, creators,
  characters), story arcs, pull and wish lists and reading lists in Collections, and New this week
  on Home. Metron gets read issues and ratings.
- **New: AniList** (#603): sign in, and manga status, chapters, volumes and scores sync. AniList
  lists in Collections, Copy to AniList, and the people you follow in Social. Manga reviews on
  book details now come from AniList (#602).
- **New: Trending by service** (#595, #596): Social › Trending picks Hardcover or MyAnimeList. A
  manga you don't have opens its own page with your servers searched, Plan to read and reviews.
- **New: What's next for manga and comics** (#608): manga suggestions from MyAnimeList and
  AniList, comics from Hardcover, More by the artist, and Same kind only.
- **New: Hardcover lists** (#573): your lists show in Library › Collections, and a collection or
  smart shelf can be copied to Hardcover as a list, kept in step on Sync now. Sign-ins from 2.0.0
  are asked once to allow lists.
- **Fixed:** Sync now names a server that couldn't be read instead of blaming the site (#600).
  Metron no longer creates empty pull or wish lists (#593, #594).

## 2.0.0 — 2026-12-06

- **New: Social** (#569), a fifth tab between Library and Stats: one feed of what the people you
  follow reviewed, finished and are reading, from Hardcover and Kavita, with a source dropdown.
  Friends lists your Hardcover follows and the Kavita readers you follow. Book details and
  Kavita series show which friends have the book.
- **New: Trending on Hardcover** (#576), next to My feed in Social: the books Hardcover readers
  added most this week, month, three months, year or all time. Each book says if it's in your
  library. Books you don't have open their own page with Want to read and Open on Hardcover.
- **New: Hardcover** (#568): sign in, and your servers' reading status, progress, ratings and
  reviews sync to it. Its most liked reviews show on book details, and your reading goals on
  Stats › Me.
- **New: share** a book, series, collection or a month's stats (#567) as a picture with post text,
  to X, Bluesky, Facebook, Instagram or the share sheet. Hashtags are set in Settings › Sharing.
- **New: your own reviews** on BookOrbit books (#551) and Kavita series (#553): write, read, edit
  and delete them from book details or the series screen.
- **New: a welcome and a tour** (#557): a new install opens on a short welcome with a first
  server, and an optional tour of Home, Library and Stats. Settings › Help shows them again.
- **Fixed:** two servers on one host under different paths (e.g. /kavita and /komga behind a
  proxy) shared one sign-in, and Add server now refuses a second entry at the same address (#578).

## 1.8.0 — 2026-12-05

- **New: Storyteller** (#354), through its own API: sign-in, the library, series and
  collections, downloads, statuses, and position sync both ways.
- **New: Storyteller read-along and audiobooks** (#529): a read-along book plays the narration
  it carries, with each sentence highlighted, on the same player as BookOrbit's read-along.
  Books that are only an audiobook play in the audiobook player, with their place kept in step
  with Storyteller's own apps.
- **New: reading sessions** (#534): time spent reading and listening is reported to BookOrbit
  and Grimmory, so their reading-time stats and Year in Review include Dexxicon. It can be
  turned off in Settings › Reading Sync.
- **New: more Stats › Me** (#535): how books get finished, time to finish, your reading goal,
  ratings and page-turners, recent sessions, and a book's own sessions from its details.
- **New: KOReader sync servers in their own list** (#542), reported by RobinD42: add them under
  Settings › Servers › Sync servers and pick one on each library's Edit screen. Accounts set up
  on catalogs before move over by themselves.
- **New: browse an OPDS catalog by its folders** (#543), reported by RobinD42, with the folder
  button beside grid/list.
- **New: a server can be saved switched off** (#544), reported by RobinD42, with an Enabled
  switch on its form; Turn on tests it first.
- **New: keep OPDS catalog books offline** (#545), reported by RobinD42: download and Make
  available offline for catalog books with a file.
- **Improved: adding an OPDS catalog** finds it when only the site is typed, e.g. at
  /api/opds/ (#548).
- **Fixed:** OPDS catalogs that redirect (unglue.it) signed in with an error (#541), and Edit was
  missing from an OPDS catalog's and Komga's menu (#540), both reported by RobinD42.
- **Fixed:** Project Gutenberg search, after Gutenberg removed its search description (#558).
- **Fixed:** a plain-HTTP server typed without http:// couldn't be added since 1.7.0 (#563).
- **Updated:** Kotlin 2.5, Android Gradle Plugin 9.5, Compose Multiplatform 1.13, Gradle 9.9.3,
  Google Cast SDK 23 (#503, #504, #532).

## 1.7.0 — 2026-12-04

- **New: Codex** (#511), through its own API: libraries, publishers and series, comics and PDFs,
  page sync both ways, and the last page marks a book finished.
- **New: BookOrbit read-along** (#495): EPUBs with narration play it with each sentence
  highlighted as it's read. Start from the book screen or from "Read from here" on a selection,
  with speed, sleep timer and highlight style in the options. Narration streams from BookOrbit,
  so it needs a connection.
- **New: Year in Review** (#506): from 20 December to 20 January, Stats › Me opens a story of your
  reading year (books finished, hours, top authors and genres, a highlight), with each card
  shareable as a picture. BookOrbit and Grimmory.
- **Improved: servers that don't answer** (#507), reported by RobinD42: a server that's down no
  longer holds up Home and the Library (each gets 15 seconds, then is skipped for a while), and
  a server can be turned off from its menu in Settings › Servers without removing it.
- **Improved:** RAR5 comics (CBR) open on Android (#501).
- **Fixed:** Android PDFs showed and saved the page number one ahead (#502, #522). Positions and
  bookmarks saved by 1.6.0 and earlier are corrected on this device when a PDF opens.
- **Fixed:** comics and PDFs opened at the old page after Mark as unread (#521).
- **Fixed:** a series or publisher card holding one book said "1 books" (#525).
- **Updated:** Readium Kotlin 3.4.0 and Swift 3.11.1, Media3 1.11.1, OkHttp 5.5.1, Coil 3.6.3,
  junrar 8.1.2 (#500, #501, #502).

## 1.6.0 — 2026-12-04

- **New: Stump** (#353), through its own API: libraries and series, Keep reading and On Deck,
  EPUB, PDF and comics, position sync both ways, and read, unread and did not finish.
- **New: Stats** (#455): a menu item with your own reading and your server's library, for
  BookOrbit and Grimmory.
- **New: downloaded books while offline** (#448): when no server can be reached, the Library
  lists the books you've downloaded, so you can still open them.
- **New: EPUB page margins** (#363, #364), by RobinD42: Default, Width, Height, Fit or Custom
  margins, in place of the old Page Fit setting.
- **New: BookOrbit font families** (#373, #374), by RobinD42: download BookOrbit's fonts and read
  EPUBs in them, with a Fonts screen to manage them.
- **Improved: BookOrbit position sync** (#462, #463), by RobinD42: EPUB positions land more
  precisely, and a note tells you when a book jumps to a newer position from another device.
- **New: comic reader smart zoom** (#464, #465): a two-page spread is one zoomable surface, and
  double-tapping a panel zooms to it.
- **Changed: EPUB two-page mode** shows the cover on its own (#467).
- **Changed: design polish** (#470–#477, #481, #485, #486, #488, #496):
  - graphite greys in place of the violet tint;
  - Settings and the mini player match the rest of the app, and the mini player takes the playing
    book's colours;
  - the reader's tools sit in one pill beside a thinner Back pill, closer under the status bar,
    and the reader settings use the new option bars;
  - Home shows "See all (N)" and hides Continue reading when its only book is already in the
    highlight.
- **Fixed:** Android fixed-layout EPUB pages are no longer zoomed to width and cut off (#479).
- **Fixed (iOS):** the reader toolbars follow the app theme (#460), the AirPlay picker is back in
  the iPad audiobook player (#469), and a "PDF" that's really a ZIP no longer crashes the app
  (#499).
- **Fixed:** the Undo note after Remove from Continue goes away on its own (#508), and the book
  menu says Reading status in both places (#509), both reported by RobinD42.

## 1.5.0 — 2026-12-01

- **New: Audiobookshelf** (#352), through its own API, with single sign-on and audiobooks made of
  several files.
- **New: Calibre content server** (#329), through its own API, with position sync.
- **New design** (#395): book covers colour their screens, the menu is a floating pill, the type
  is Figtree, the Library puts search on top with one row of menus (#405), and Home opens on a
  card for the book you are reading (#421).
- **New: BookOrbit highlight sync** (#383, #385, #438), by RobinD42: EPUB highlights and notes
  sync both ways in all of BookOrbit's colours and styles, and land on the exact words. This also
  fixes pulling highlights from BookOrbit 3.11.
- **New:** a full-screen cover viewer with pinch-zoom (#382), a fullscreen button in the
  readers (#362), and see-all links on Home's shelves (#378), all by RobinD42.
- **Changed:** Home, Library and Settings no longer repeat the screen's name above it, since the
  menu pill shows it, and the Library's All libraries menu comes before the grid/list button
  (#450, #451).
- **New:** the app asks before Back closes it on Android (#409), and now and then asks for a store
  rating (#408).
- **Fixed:** audiobook positions are saved on pause, rewind and stop, opening a book no longer
  overwrites newer progress on the server, and syncing can no longer lose it (#392, #398, #404,
  #411, #414, #415).
- **Fixed:** a finished audiobook closes the player, and playing it again starts from the
  beginning (#394, #397).
- **Fixed:** Android 17 couldn't reach servers on a local network; the app now asks for the
  permission (#430).
- **Fixed:** the audiobook settings now work on iOS (#425).
- **Fixed:** the Cast button and audio output picker are back in the Android player (#423).
- **Changed:** while casting, your phone passes the book to the Cast device, so BookOrbit and
  downloaded books can be cast. Keep the phone on the same network (#432, #434).
- **Fixed:** opening the app no longer switches audio to a Bluetooth device by itself, the audio
  output list marks LE Audio earbuds and hearing aids correctly and hides while casting, and
  switching Cast devices closes the player on the old one (#443, #444, #445, #446).
- **Fixed:** when a server can't be reached, the Library says which one and offers Try again,
  instead of showing the system's network error (#341).
- **Fixed:** highlights deleted on a Grimmory server now leave the app too (#453).

## 1.4.3 — 2026-11-29

- **Fixed: iOS downloaded books open** (#357).
- **Fixed: staying signed in after a restart** (#358).
- By RobinD42: cover shapes follow your library (#376), a centre tap hides the PDF controls
  (#368), the table of contents marks the current chapter (#366), and Home's Downloaded shelf
  scrolls sideways (#377).

## 1.4.2 — 2026-11-23

- **New: reader text and colour settings** (#261), by RobinD42: font, size, spacing, indent,
  justification and hyphenation, more page themes and two custom ones.
- Includes 1.4.1 (iOS only): an upright iPhone Duo puts navigation and reader controls in the
  status band (#355).

## 1.4.0 — 2026-11-21

- **New: Kavita** (#328) and **Komga** (#327), through their own APIs.
- **New: iPhone Duo layout** (#343): navigation and controls in the side column.
- **Fixed:** marking a book unread no longer puts the old page back on the server.

## 1.3.4 — 2026-11-15

- **Grimmory moved to its supported web API** (#335), for Grimmory 3.5.0 and later.
- **Fixed:** Grimmory single sign-on sessions expiring after a few minutes (#334).
- **Fixed:** iOS downloaded audiobooks after an app update and offline (#337), and empty space
  above screen titles (#336).

## 1.3.3 — 2026-10-04

- **Fixed:** the navigation pill sat too low on real phones (#322).

## 1.3.2 — 2026-10-04

- KOReader sync is offered again for custom OPDS catalogs (#318).
- The navigation pill sits lower (#320).

## 1.3.1 — 2026-09-29

- **Fixed:** the reader no longer crashes on a dark-mode or font-size change (#307).
- **Fixed:** Android 15 edge-to-edge layout (#306), and readers follow the app's theme (#308).

## 1.3.0 — 2026-09-24

- **New: OPDS catalogs** (#291), including Project Gutenberg and Open Library, with the catalog's
  own sort and filters (#293).

## 1.2.2 — 2026-09-24

- **Fixed:** Settings layout (#285), comics under "All libraries" (#287) and series numbers on
  Home (#282).

## 1.2.1 — 2026-09-24

- **Fixed:** works with BookOrbit 3.0 (#283).

## 1.2.0 — 2026-09-23

- **New:** a Highlights screen (#266), Save a copy on Android (#259), browsing by library, series
  and collections (#253, #254, #256), Arrange Home (#255), series numbers and a format badge
  setting (#257, #252), "View on server" (#260) and "Remove from Continue" (#251).
- **Fixed:** addresses typed without a scheme (#267), newer progress being overwritten (#275) and
  highlights in the reader (#274, #278, #279).

## 1.1.3 — 2026-09-20

- **New:** your 1 to 5 star rating on book details (#264).

## 1.1.2 — 2026-09-19

- **Fixed:** "Report a problem" did nothing (#262).

## 1.1.1 — 2026-09-18

- **Fixed:** opening downloaded books offline (#248, #250).

## 1.1.0 — 2026-09-18

- **Fixed: downloaded audiobooks wouldn't play with no signal or in airplane mode.** The
  player always tried to stream from the server first, even for a book already sitting on
  the device — offline, that failed outright instead of falling back to the local copy.
  It now checks for a downloaded file before ever touching the network, matching how the
  EPUB/PDF/comic readers and Android Auto already behaved. A downloaded book also now
  always plays from disk, even when you do have a connection, instead of needlessly
  re-streaming it.

## 1.0.0 — 2026-09-16

**First stable release — and the first with Android and iOS truly at parity.** CarPlay
joins Android Auto, the floating nav bar gets a real backdrop blur, and iOS catches up on
downloads, comics, and covers.

- **New: Apple CarPlay support**, matching Android Auto — a full browsable library
  (Continue listening, Downloaded, All audiobooks) and a real Now Playing screen with
  cover art, chapter, a scrubber, and a playback-speed button in place of a sleep timer.
- **New: real backdrop blur on the floating pill nav bar** — a live frosted-glass effect
  instead of a flat translucent overlay, with an intensity setting in Appearance.
- **New: real download support on iOS**, replacing the earlier stub.
- **New: two-page spread for comics on iOS**, matching Android.
- **Fixed: iOS book covers, a missing app icon, and a stale display name/version.**
- **Fixed: the audiobook player's cover art overlapping the controls** on iPad in
  landscape.
- Default sort order setting for Library and server browsing.
- Continue-reading rows now seed from Grimmory's real timestamps instead of the time you
  first opened the app.
- Retired the old Codemagic CI now that a dedicated Mac build host exists.

## 0.14.1 — 2026-09-15

- **Fixed: removing a server left behind its books, reading progress, and downloads.**
  Removing a server now cascades — a startup sweep also cleans up anything orphaned by an
  earlier removal, before this fix landed.
- **Fixed: audiobook "mark as unread" could target the wrong asset** when a book existed
  on more than one server.
- **More reliable progress sync** — replaced a percent-comparison reconciliation (which
  could miss real changes or overwrite a newer position) with proper dirty-flag tracking.
- **New: a resume-conflict prompt for audiobooks** — if your phone and the server disagree
  on where you left off, you're asked which position to keep instead of one silently
  winning.
- Comic reader: the "Two-page" layout option is greyed out below 720dp, where it wouldn't
  fit.
- The audiobook player's progress bar now starts at 0 instead of a stale value while
  duration is still loading.

## 0.14.0 — 2026-09-14

**iOS reaches full reader parity with Android.** The EPUB, PDF, comic, and audiobook
player screens on iOS now share the exact same Compose UI, settings sheets, and sync
behavior as Android, instead of being separate native screens — every reader fix from here
on lands on both platforms at once.

- **New: two-page spread for comics** (Android) on tablets and unfolded foldables.
- **New: auto two-column EPUB layout** at wide widths, with a redesigned pill-style
  settings sheet.
- **Audiobook player and Home/Library redesigned** with the pill design language — edge-
  fade shelf masks, a two-pane Library + Detail layout on tablets/foldables.
- **Fixed: BookOrbit audiobooks broken by a server 2.10.0 API migration** — books opened
  but never actually started playing, with no error shown; playback errors now surface
  instead of failing silently.
- **Fixed: Library's infinite scroll could stop forever** when a format filter (e.g.
  "Audiobooks" only) had no matches on the very first page.
- **Fixed: Library cover art** could get stuck mid-load, show a permanent error state, or
  keep showing a stale image after the server's copy changed.
- Add/Edit Server: the password field now has a show/hide toggle.
- Android Auto: browse-grid audiobook items show a progress subtitle.
- Fixed several iOS launch/open crashes (EPUB and CBZ opening, native sign-in, full-screen
  presentation).

## 0.13.3 — 2026-09-13

- **Fixed: SSO sessions sometimes requiring you to sign in again after the app sat
  minimized for a while**, and Grimmory servers in particular occasionally losing their
  SSO login altogether. Both traced back to the app keeping two separate copies of your
  session in memory that could disagree with each other — now there's only one.
- Fixed a related issue where a BookOrbit session's refresh cookie could be silently
  dropped, which could also lead to an unexpected sign-out.

## 0.13.2 — 2026-09-13

- **Fixed: the download progress indicator got stuck on "Queued"** the whole time a download
  ran, even though the download itself completed fine — it only showed as downloaded after
  leaving the page and coming back. It now updates live.
- **The back arrow inside the audiobook player and the EPUB/PDF/comic readers** now matches
  the pill-shaped back button used everywhere else in the app.
- Home now syncs your reading progress across books faster, especially with a large library —
  it used to check one book at a time.

## 0.13.1 — 2026-09-13

- **Fixed: the back arrow inside the audiobook player and the EPUB/PDF/comic readers did
  nothing.** It now correctly closes the reader/player and returns you to where you were.

## 0.13.0 — 2026-09-13

Settings, Servers, and the per-server catalog move onto the same shared code the iOS build
uses — Android's screens and behavior stay the same, but every fix here now lands on both
platforms at once instead of twice.

- **Fixed: downloads got stuck at "queued" forever** and never actually started, on any
  download begun after a fresh install or update.
- **Fixed: extra empty space above the Home and Library titles**, left over from the status
  bar height being counted twice.
- **The bottom navigation now floats over your books** instead of sitting in its own
  reserved strip — scroll a shelf to the bottom and content runs right up under the
  translucent pill instead of stopping short of it.
- **Book Detail polish**: the cover now has a subtle border, download buttons are pill-shaped
  and a consistent width, and detail labels (format, series, publisher…) are uppercase for
  easier scanning.
- **Add/Edit Server**: Display Name now comes before Server URL, and "Sign in with SSO" moved
  below Test Connection, matching Save's width.
- Also in this range: the iOS build gained real EPUB, PDF, and comic readers plus an
  audiobook player (resume sync, sleep timer, AirPlay), and now has the same Settings/
  Servers/Catalog feature set as Android. Not yet released as its own version — this is
  groundwork toward a first real iOS release.

## 0.12.5 — 2026-09-11

- **Comics: right-to-left reading direction is now detected automatically** from a book's
  "manga" genre tag, instead of needing to be set by hand.
- **Fixed: a rapid swipe in the reader sometimes didn't turn the page.**
- **Comics and PDF: a soft rubber-band pull at the first and last page** when you swipe past
  the end, instead of the page just stopping dead.
- Groundwork for an iOS build: the sign-in, server, and catalog data layer moved to Kotlin
  Multiplatform. No change to the Android app.

## 0.12.0 — 2026-09-10

- **Android Auto now shows the current chapter** — number and title, when the server
  provides one — and carries it through correctly from the moment playback starts.
- **Comics: smoother zoomed panel navigation.** Smart zoom's panel detection no longer misses
  real pages, page-turn readahead is more generous, fling momentum feels more natural, and
  tap-to-turn is disabled while Smart zoom is active so it no longer fights the gesture.
- **PDF: pinch-to-zoom can now pan all the way to the page edges.**

## 0.11.9 — 2026-09-10

- **New: Smart zoom for comics.** An optional "guided view" that auto-zooms into each panel
  in reading order, then steps to the next on a tap or swipe, before turning the page —
  falls back to the plain full page whenever a page's panels can't be confidently detected.
  Paired with a "Right-to-left (manga)" setting for panel order and page-turn direction.
  Both live in **Settings → Book Defaults → Books → Comics**.
- **New: Book Defaults settings.** A dedicated Settings section for the app-wide defaults
  every book opens with — default audiobook speed and skip-silence under **Audiobooks**;
  background, page fit, reading mode, page-turn swipe sensitivity and tap-to-turn under
  **Books**, split further into EPUB/Comics/PDF specifics.
- **Fixed: audiobook skip-silence and speed didn't reflect what was actually applied.**
  Opening a new audiobook silently reset the displayed speed and skip-silence state to
  defaults even though the real, saved preference was still in effect underneath — the UI
  and the audio just disagreed. Playback speed also no longer leaks from one audiobook into
  the next; changing it now sets the app-wide default, same as skip-silence already did.

## 0.11.8 — 2026-09-10

- **Fixed: "Sort by series" broke the Library on BookOrbit.** Choosing the *series* sort
  made every browse fail with an HTTP 400 until you switched it back — the app was asking
  the server to sort by a field name it doesn't accept. It now sorts by series, then by the
  book's number within the series.

## 0.11.7 — 2026-09-10

A better page turn in the PDF and comic readers.

- **The turn looks like a page turn.** The drag lifts the current page away — with a soft
  shadow down its edge — instead of sliding the whole reader sideways and baring blank
  space.
- **The peek is the real next page.** From the moment you start dragging, the page revealed
  underneath is the actual next page, not a copy of the one you're on. Release past the
  threshold and the turn stands; a shorter drag springs the page back and quietly undoes
  the move — no stranded half-scrolled page.
- The embedded PDF and comic views no longer fight the gesture, and pinch‑zoom and vertical
  scrolling still pass through. (EPUB already turned pages this way through its own reader.)

## 0.11.6 — 2026-09-10

Page turns you can feel.

- **Drag to turn the page.** In the PDF and comic readers the page now follows your finger
  — release past a threshold and it turns, with the next page sliding the rest of the way
  in; a shorter drag springs back and stays put. Replaces the old quick-flick, which was
  easy to miss or trigger by accident. EPUB already worked this way.
- **Page-turn swipe sensitivity.** A new Low / Medium / High setting for how far you have to
  drag before the page turns — in each reader's settings and in a new **Reading** section on
  the Settings screen.
- Groundwork for an iOS build: the shared model layer moved to Kotlin Multiplatform and a
  Compose Multiplatform module was added. No change to the Android app.

## 0.11.5 — 2026-09-09

A reworked home screen and a sync status you can see.

- **The bottom tabs are now Home and Library.** The old "Library" tab (Continue reading /
  listening, Downloaded) is **Home**; the old "Browse" tab (the merged catalogue across all
  servers) is **Library**.
- **On Deck shelf on Home.** Books you've marked *Want to read* on a server show up in a new
  shelf, so your reading queue is one tap away. BookOrbit and Grimmory both feed it; a book
  you've since started drops off.
- **Home tells you when it last synced.** A slim line at the bottom of Home shows "Updated
  just now", or a red bar naming the server(s) that didn't update with a Retry — no more
  guessing whether a pull-to-refresh actually did anything. A transient outage keeps the
  last good On Deck list instead of blanking the shelf.
- Under the hood: the project now has CI (Codemagic) running the build and tests on every
  push and pull request.

## 0.11.4 — 2026-09-09

PDF reader settings and a fuller diagnostics report.

- **PDF display settings and bookmarks.** The PDF reader gained a settings sheet
  (background colour for the margins, page fit — fit vs. width, and paged vs. continuous
  scroll) and page bookmarks — a top-bar toggle plus a list, synced with the server like
  EPUB bookmarks. A Contents sheet shows when the PDF has an embedded outline. (Text search
  and highlights need a different PDF engine and aren't included.)
- **Report a problem now attaches a log zip.** Both the crash prompt and Settings › Report
  a problem bundle the app's logcat, any saved crash reports, and a device summary into a
  zip attached to the email. Nothing is collected or sent until you send it.

## 0.11.3 — 2026-09-09

Settings that survive updates, a tidier server form, and clearer book details.

- **Your settings now survive an app update or a restore.** Backup rules were added so the
  library database and every preference round-trips through a reinstall or a move to a new
  phone (the encrypted credential store stays on-device — you re-enter server passwords).
  A release build can no longer be published with the wrong signing key, which was the
  other way an update could force an uninstall.
- **Reworked Add/Edit server screen.** Server name is the first field; Save stays enabled
  while editing so you can change any detail without re-running Test connection;
  "Sign in with SSO" sits just above Save; and KOReader sync moved into its own
  "KOReader (optional)" sheet instead of three inline fields.
- **Book details show where the book lives.** Under the format and reading-status chips,
  small chips name the server(s) the book is on, by their display name.

## 0.11.2 — 2026-09-09

Casting, clearer reader tools, and new page layouts.

- **Google Cast for audiobooks.** A Cast button on the now-playing screen opens the system
  device picker; picking a Chromecast hands playback to it at the current position and the
  controller dialog (volume, stop casting) works. Stopping brings playback back to the phone
  where it left off. Streams that need a login are cast with a scoped token; local-only
  downloads can't be cast.
- **Three separate audio buttons on the player.** Cast, audio output, and audio options are
  now distinct — audio options no longer carries the output list. Tapping a device in the
  output sheet switches immediately, with no Done button or extra sliders. Bluetooth media
  now routes to the A2DP device (not the call-audio path that dropped it to mono), and the
  player follows the newest Bluetooth or Android Auto connection automatically.
- **Reader tools that don't look alike.** Highlights now use a marker/underline icon instead
  of one nearly identical to bookmarks, and bookmarks have their own dedicated list button in
  the top bar. Bookmarks are gone from the Contents sheet (the list button replaces them).
  Each bookmark row shows how far through the chapter you were, plus the page number when the
  book has one — e.g. "43% – Page 87".
- **EPUB page layout options.** New in the display-settings sheet: reading background
  (System / White / Sepia / Grey / Black), page fit (Fit / Width / Height / Actual size),
  page layout (Auto / Single / Two-page — two columns on tablets and unfolded foldables), and
  Paged / Scroll as a proper setting. EPUB only for now.

## 0.11.0 — 2026-09-08

Bookmarks, a faster start, and crash reports you control.

- **EPUB bookmarks.** A bookmark toggle in the reader's top bar (filled when you're on a
  bookmarked spot) and a Bookmarks section at the top of the Contents sheet — tap to jump,
  X to delete. Bookmarks sync both ways with the server (BookOrbit and Grimmory both have
  full bookmark APIs); one you made in a server's web reader shows up here and jumps to its
  chapter. EPUB only — comics, audiobooks and PDFs are unaffected.
- **Performance pass.** A baseline profile ships with release builds (cold start measured
  ~583 ms → ~538 ms on an emulator, worst-case frame 1185 ms → 747 ms), the image cache is
  sized explicitly (25% RAM / 256 MB disk), verbose network logging is gone from release,
  auth back-off only trips on a real 401 (not a flaky network), and WorkManager scheduling
  is off the startup thread. Full method and numbers in [docs/dev/performance.md](docs/dev/performance.md).
- **Opt-in crash reporter.** If the app crashes, the next launch offers to show you the
  full report; you can copy it or send it by email. Nothing leaves the device unless you
  choose to send it, and you see the exact contents first.
- **Android Auto now-playing artwork.** The cover art is embedded as bytes in the media
  session, so it shows on the car's now-playing screen (and the mini-view) even though the
  app can't hand the car your login.
- Settings chip rows (theme, book layout, storage limit) wrap to the next line instead of
  running off the edge on narrower phones.

## 0.10.1 — 2026-09-08

Settings you asked for, and a stop button that stops.

- **The mini-player "X" now stops the audiobook.** It used to just detach the controls
  while the service kept playing in the background; now it ends playback and clears the
  media notification.
- **Audio output on the player.** The now-playing screen shows where sound is going —
  phone speaker, a Bluetooth device, or headphones — with a one-tap icon (and a row in
  Audio options) that opens the system output switcher. Android has no supported way to
  pin a default output from an app, so switching is handed to the OS chooser.
- **Storage limit for downloads (Settings › Downloads).** A cap on total downloaded-media
  size, default 10 GB, with a "X used of Y" readout. A download that would push you over
  the limit is skipped with a message rather than filling the disk.
- **Server display priority (Settings › Servers).** Press and hold the handle to drag
  servers into the order you want. That order is used everywhere — the server list, the
  reading-sync list, and which library's books come first when browsing.
- **Default book layout (Settings › Appearance).** Choose whether Browse and a server's
  catalogue start as a grid or a list. Each screen still has its own toggle; changing the
  default here snaps them all back to it.
- Release builds now embed native debug symbol tables so crash traces from the bundled
  PDF/graphics libraries are readable in Play Console.

## 0.10.0 — 2026-09-08

Android Auto, and sign‑ins that stay signed in.

- **Android Auto.** Audiobooks are now browsable and playable from the car — Continue
  listening, Downloaded, and All audiobooks (split per server when you have more than one),
  plus search. The now‑playing screen shows cover art, chapter, a scrubber, and
  rewind‑15 / play / forward‑30. Playback resumes where you left off, position syncs back
  to the server, and downloaded books play with no signal. Cover art loads in the car even
  though it can't send your login.
- **SSO sessions survive being left alone.** OIDC/SSO logins are refreshed in the
  background (and just before a sync) so an idle phone still has a live session, and the
  refresh token is rotated safely. If a session genuinely can't be recovered, a banner and
  a notification take you straight back into sign‑in for that server instead of a dead end.
  The app now always requests the `offline_access` scope — see the README for the
  identity‑provider setup.
- **Audiobook player fixed on foldables.** On an unfolded foldable (or a phone in
  landscape) the player kept the stacked layout instead of squashing the controls into a
  strip next to a full‑height cover; the "Sleep timer" label no longer wraps one letter
  per line.

## 0.9.1 — 2026-09-07

- **Downloads no longer jump around.** The Library "Downloaded" shelf and the progress
  notification keep a fixed order (the order you queued them) instead of reshuffling on
  every progress tick.
- **One download notification for everything.** Concurrent downloads show as a single
  "Downloading N books" notification that lists up to five at once with their individual
  progress, rather than flickering between titles.
- **Browse recovers after adding a server.** It now refreshes itself when you add or remove
  a server, and pull-to-refresh works even when the list is empty.
- Removed the grid/list toggle from Library (it stays on Browse and the per-server catalog).

## 0.9.0 — 2026-09-07

Reading status, better Browse controls, and the Library fills itself in.

- **Reading status** — every book's status (Unread, Want to read, Reading, On hold,
  Rereading, Read, Did not finish) shows on its detail screen and can be set there or from
  the long-press menu's new **Reading options**. "Mark as read" / "Mark as unread" set the
  status too, so the position and the status never disagree. On a book that lives on more
  than one server, the change applies to **every** copy.
- **Browse** gets format filter chips (All / Books / Comics / Audiobooks / PDFs / Other)
  and a grid ⇆ list toggle; Library gets the same view toggle.
- **Long-press any book** — in Browse, Library, or a single server's catalog — for mark
  read/unread, reading options, book details, and download/remove.
- **The Library fills in on its own** — adding a server (and every sync afterwards) pulls
  that server's own "continue reading" / "continue listening" lists, so books you have in
  progress on the website show up without opening them here first.
- **Settings shows which account** each server is signed in as.

## 0.8.0 — 2026-09-07

Browse is now one library, and reading position round-trips fully with Grimmory.

- **Browse** is a single, de-duplicated list of books merged across every server. A book
  on more than one server appears once, tagged "On N libraries".
- **Server setup moved to Settings** — add / edit / remove servers there; tap one to
  browse just that library.
- Opening a book that lives on more than one server asks **which server** to open it from
  (a bottom sheet, matching the rest of the app's modals).
- **Format badges**: every cover shows a colour-coded tag (EPUB, PDF, COMIC, AUDIO, …) in
  its bottom-right corner; the legend is in Settings.
- **Grimmory two-way sync now carries the exact page**, not just a percentage — read a
  comic or PDF in the app and the website resumes on the right page, and vice-versa. Also
  fixes silent progress-push failures and adds page sync for BookOrbit.

## 0.7.4 — 2026-09-06

Adaptive layouts, landscape, and foldable support.

- Navigation rail replaces the bottom bar at ≥600 dp wide — phones in landscape, unfolded
  foldables, and tablets.
- Audiobook player has a dedicated landscape layout (cover left, controls right).
- Book detail is a two-pane layout on tablets/foldables (cover + actions beside the
  description) instead of stretching edge to edge; Settings and detail text stay width-capped.
- The app no longer recreates itself when a foldable is opened or closed (or on rotation),
  so the reader/player keep their state across a fold.
- Reader fixes: single-step swipe-to-turn in the EPUB, comic, and PDF readers; removed the
  extra headroom above every screen's top bar.
- Library/catalog covers show a reading-progress bar and a "downloaded" badge.
- Predictive-back slide transitions between screens.
- Accessibility: grid cards and reader sliders announce their state to TalkBack.
- Fixed a two-way sync bug where a first read of a book with no server-side progress could
  fail to parse an empty response.

## 0.7.3 — 2026-09-06

- Comic archives: load CBR (RAR) comics from a server, not just local files, and cache the
  unpacked copy so a re-open costs no download.
- Book detail shows the actual file extension (epub, cbz, m4b…) as the format.

## 0.7.2 — 2026-09-06

- Reading-progress sync now uses each server's own library API for BookOrbit and Grimmory
  (the same channel as their web readers); KOReader `kosync` is reserved for generic OPDS
  servers. Fixes cases where a position set on the website didn't reach the app or vice versa.
- Grimmory `bookFileId` is cached to avoid a lookup on every progress push.
- Added a privacy policy (`PRIVACY.md`).

## 0.7.1 — 2026-09-06

- Native two-way reading/listening progress sync against the BookOrbit and Grimmory
  web-reader APIs (ebook, PDF, comic, audiobook).
- Play Store package identity (`com.dexxfm.dexxicon_reader`).

## 0.7.0 — 2026-09-06

- Pull-to-refresh on Library and Settings; pull affordance on Browse.
- Swipe left/right to turn pages in the readers.
- Audiobook player audio options: skip silence, adjustable skip intervals, rewind-on-resume,
  end-of-chapter sleep timer.
- Settings shows "Last synced" for every configured KOReader sync account.

## 0.6.0 — 2026-09-06

- Two-way KOReader (`kosync`) progress sync wired into all readers and the player.
- Library gains "Continue reading" and "Continue listening" shelves.
- CBR comic support (local files).

## 0.5.0 — 2026-09-06

First tagged build. Project scaffold only — feature screens are placeholders.

- Multi-module Android project (22 modules) on AGP 9.4 / Kotlin 2.4 / Gradle 9.6 / KSP2.
- Jetpack Compose + Material 3, dark-blue/grey brand theme, fox adaptive launcher icon.
- App shell: Hilt Application + WorkManager, edge-to-edge activity, bottom-nav NavHost
  (Library / Browse / Settings) with placeholder content.
- Core domain models for servers/auth, OPDS catalog feeds + OPDS-PSE, content-format
  media-type mapping, library items / downloads / reading positions / annotations.
- Signed release APK build wired up (`assembleRelease`).

Not yet implemented: server management, OPDS browsing, downloads, any reader, sync.
