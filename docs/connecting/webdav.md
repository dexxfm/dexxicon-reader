# WebDAV folders

*New in 2.2.0.*

A WebDAV folder is a folder of book files on a file server that speaks WebDAV: Nextcloud,
ownCloud, a NAS (Synology, QNAP, TrueNAS), Apache or nginx with WebDAV turned on, and many
others. The app reads the books straight from the files. Nothing on the server is changed except
a small progress file beside each book you read (see below).

## Adding one

1. Choose **WebDAV folder** as the server type.
2. Enter the **WebDAV address** shown in your file server's settings, then your username and
   password. For Nextcloud it looks like `cloud.example.org/remote.php/dav/files/yourname`.
   If two-step verification is turned on for the account, use an app password.
3. Tap **Test connection**.
4. Tap **Libraries** and tick the folders that hold your books. Each ticked folder becomes a
   library, and the folders inside it are included. Tap **Done**.
5. Choose where **Reading progress** is kept (see below), then save.

## What works

- EPUB, PDF, CBZ and CBR files, MOBI, AZW3 and FB2 books (opened as an EPUB the app makes from
  them; a zipped `.fb2.zip` too), and audiobooks in MP3, M4B, M4A and FLAC files (and on Android,
  OGG and Opus files too). Other files are left out. A MOBI, AZW3 or FB2 shows its file name as its
  title.
- **All books** lists every book in your libraries; **Folders** steps through them folder by
  folder, as on an OPDS catalog. Search finds books by title, author or file name.
- Title, author, series and cover are read from inside EPUB and CBZ files. This is done on Wi-Fi
  only, a few small reads per book, and kept on your device so each book is read once. On mobile
  data, books show their file names until you're back on Wi-Fi. To read them on mobile data too,
  turn on **Settings › Downloads › Read book details on mobile data**.
- Books open from the whole file and can be kept offline.
- Ratings and reviews go to the reading sites you've connected (Hardcover and others), as for
  any other book.

## Audiobooks

- An M4B file is always one audiobook. So is any other audio file on its own.
- A folder that holds two or more audio files (other than M4B) is one audiobook, its files played
  one after another in name order (`2` before `10`), or by track number when every file has its
  own. M4B files beside them stay books of their own.
- Disc and part folders inside it are joined into that one book, in number order. The book is
  the folder that holds them. They're named `CD`, `Disc`, `Disk`, `Part` or `Pt` and a
  number, in digits or in words up to twenty: `CD1`, `CD 2`, `Disc Three`, `Disk 04`,
  `Part One`, `Pt. 2`, `Part 3 of 4`, `Part Second`. A title may follow after a mark:
  `Part 01 - The Return`, `CD 9 (Bonus)`. A word straight after the number makes it something
  else (`Disc One Extras` isn't joined), as do names like `Discography`, `CDs`, `Parts` and
  `Part Time`.
- Once the files' tags are read, files whose album names differ are books of their own instead.
  A disc number at the end of an album name is left out ("Title (Disc 2)" is "Title"), but a
  part number isn't: part folders each tagged with their own album, like "Saga (Part 1)" and
  "Saga (Part 2)", are separate books, one per part folder. Until then, the folder is one book. Opening
  it reads the tags first, so it never plays as one book when the albums differ: it says the files
  are separate books and lists them one by one from then on.
- Loose audio files directly in a library's own folder (the one you ticked) are each a book of
  their own, so a folder of single-file audiobooks lists them all.
- Title, author, narrator, chapters and cover come from the files' tags, on Wi-Fi only (or on
  mobile data with **Read book details on mobile data**). A book made of several files is named
  by its album tag, else by its folder; a `cover.jpg` or `folder.jpg` beside the files is its
  cover when they have none. Each file is one chapter, unless it has chapters of its own.
- Opening an audiobook reads each file's length (a few kilobytes a file) even on mobile data: the
  player needs it, and you're about to stream the book anyway.
- An audiobook in one file can be kept offline. One made of several files plays from the server
  (keeping those offline is planned).

## Reading progress

Choose one in **Reading progress**:

- **On the WebDAV server** (the default): your place, Read or Unread, and (if ticked) your
  highlights and bookmarks are saved in a small file next to each book, named like
  `.Book title.epub.dexxicon.json` (an audiobook's listening place goes there too; a folder
  audiobook's file sits beside its folder, the one that holds any disc folders). The name starts with a dot, so most file managers hide it.
  Any other device with this app and the same folder picks up where you left off. When two
  devices change the same book, the newer change wins, and highlights from both are kept.
- **On this device only**: nothing is written to the server.
- **KOReader sync**: your place is kept in step with KOReader through a sync server.

## Limits

- PDF and CBR files have no details read from inside them: they show their file names.
- OGG and Opus audio files aren't listed on iPhones and iPads: they can't play them.
- Series, collections and "Continue" shelves from the server aren't available: a file server
  doesn't have them.
- Listing a very large library the first time can take a while, a folder at a time; it's then
  kept for a few minutes.

## Problems

- **"The server didn't accept that username and password."** Check them by signing in to the
  file server's web page. With two-step verification on, make an app password there.
- **"That address isn't a WebDAV folder."** The address is a web page, not the WebDAV address.
  In Nextcloud and ownCloud it's under **Files › Settings › WebDAV**.
