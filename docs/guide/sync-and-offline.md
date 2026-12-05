# Sync and offline

## Position sync

Your place in a book is kept in step with your server, so you can carry on in its web reader or on
another device. It's saved as you read or listen, and brought up to date when the app syncs.
Opening a book without moving doesn't overwrite a newer position on the server.

An ebook checks its server as it opens. If you read further somewhere else, it opens there and
says so for a moment, for example "Jumping from 12.3% to 45.6% due to position sync." If this
device has reading that hasn't reached the server yet, you're offered the server's place instead
("Continue from 45% (synced)"). A server that doesn't answer within a few seconds doesn't hold
the book up: it opens where you left it here.

| Server | How |
|---|---|
| BookOrbit, Grimmory, Kavita, Komga, Audiobookshelf, Stump, Codex, Storyteller | The server's own progress API |
| Calibre content server | Calibre's last-read position, for a signed-in account |
| Custom OPDS catalog | A KOReader sync account, if you add one |
| Project Gutenberg, Open Library | Kept on this device |

Each server keeps position its own way, so a page can differ slightly between the app and a web
reader. Statuses, ratings, bookmarks and highlights depend on the server; see
[what each one supports](../connecting/README.md#what-each-one-supports).

**Settings › Reading sync** shows each server and when it last synced.

## Offline

- Open a book's details and choose **Make available offline**. It then opens and plays with no
  connection.
- Downloaded books are on Home's **Downloaded** shelf.
- When none of your servers can be reached, the Library's **Books** view lists your downloaded
  books instead, with a note saying which server couldn't be reached. Search, type and sort still
  work on them. Tap **Try again** to ask the servers again.
- Some books can't be downloaded: those in OPDS catalogs, Kavita chapters made of several files,
  Audiobookshelf audiobooks made of several files, Stump books when your account lacks the
  **Download files** permission, and Codex comics in CB7 or CBT.
- **Save a copy** (Android) puts the book file in Downloads or a folder you choose. It's for using
  the file elsewhere, and isn't available for audiobooks.

Under **Settings › Downloads** you can limit downloading to Wi-Fi and set a storage limit
(10 GB to start with). A download that would go over it is skipped.

## KOReader

For a custom OPDS catalog, enter a KOReader sync account when adding the catalog, or under
**Settings › Reading sync**. Only how far through the book you are is shared with KOReader.
