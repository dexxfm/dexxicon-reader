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

- EPUB, PDF, CBZ and CBR files. Other files are left out.
- **All books** lists every book in your libraries; **Folders** steps through them folder by
  folder, as on an OPDS catalog. Search finds books by title, author or file name.
- Title, author, series and cover are read from inside EPUB and CBZ files. This is done on Wi-Fi
  only, a few small reads per book, and kept on your device so each book is read once. On mobile
  data, books show their file names until you're back on Wi-Fi. To read them on mobile data too,
  turn on **Settings › Downloads › Read book details on mobile data**.
- Books open from the whole file and can be kept offline.
- Ratings and reviews go to the reading sites you've connected (Hardcover and others), as for
  any other book.

## Reading progress

Choose one in **Reading progress**:

- **On the WebDAV server** (the default): your place, Read or Unread, and (if ticked) your
  highlights and bookmarks are saved in a small file next to each book, named like
  `.Book title.epub.dexxicon.json`. The name starts with a dot, so most file managers hide it.
  Any other device with this app and the same folder picks up where you left off. When two
  devices change the same book, the newer change wins, and highlights from both are kept.
- **On this device only**: nothing is written to the server.
- **KOReader sync**: your place is kept in step with KOReader through a sync server.

## Limits

- PDF and CBR files have no details read from inside them: they show their file names.
- Audiobooks aren't listed.
- Series, collections and "Continue" shelves from the server aren't available: a file server
  doesn't have them.
- Listing a very large library the first time can take a while, a folder at a time; it's then
  kept for a few minutes.

## Problems

- **"The server didn't accept that username and password."** Check them by signing in to the
  file server's web page. With two-step verification on, make an app password there.
- **"That address isn't a WebDAV folder."** The address is a web page, not the WebDAV address.
  In Nextcloud and ownCloud it's under **Files › Settings › WebDAV**.
