# Calibre content server

*New in 1.5.0.*

This is the server built into the Calibre desktop app. For **Calibre-Web**, add it as an
[OPDS catalog](opds.md) instead.

## Start the server

1. In Calibre, open **Preferences › Sharing over the net**.
2. Start the server. It uses port 8080 unless you change it.
3. To sync your place, require a username and password and add an account.

If you run Calibre in a container, the web page that shows Calibre's desktop is not the content
server. Point the app at the content server's own port.

## Add it in the app

Choose **Calibre content server** as the server type and enter the address, such as
`http://192.168.1.5:8080`. Leave the username and password empty if the server doesn't ask for
them.

## What works

- Every library, in one list or one at a time, with search, sort and series.
- EPUB (and KEPUB), PDF and comics (CBZ and CBR), streamed or downloaded. A book with several of
  these opens the best one.
- Position sync with Calibre's web reader, when you're signed in. A comic or PDF opens there at
  the same page, and an EPUB at the start of the same chapter.

## Limits

- Audiobooks aren't played.
- Books that only come as AZW3, MOBI or FB2 open as an EPUB the app makes from them, with the
  web reader's position synced at the start of a chapter, as for an EPUB. A book's own EPUB comes
  first.
- Calibre keeps no reading status or ratings for each user, and no list of books in progress, so
  Home shows the books you've read on this device.
- A read-only account can't save your position.
- A PDF position saved part-way down a page in the web reader moves the percentage in the app, not
  the page.
- Bookmarks and highlights stay on your device.
