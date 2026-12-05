# Storyteller

*New in 1.8.0.*

[Storyteller](https://gitlab.com/storyteller-platform/storyteller) turns an ebook and its
audiobook into a read-along book. Choose **Storyteller** as the server type, enter the address you
open Storyteller's web app at, and sign in with your Storyteller username (or email) and password.

## What works

- All your books, with search and sort. Collections and series are groups, and a series reads in
  its own order.
- Continue reading: the books you're reading, most recently read first.
- Books open from the ebook. A book that only has its read-along version opens that, as text.
- Books stream as you read, or can be kept offline.
- Your place syncs both ways, to the exact spot: Storyteller keeps the same kind of position the
  app's reader does. A book opens where Storyteller's own apps left it.
- To read, Reading and Read. Storyteller moves a book to Reading when you start it and to Read
  near the end, as its own apps do.

## Limits

- **Read-along narration doesn't play yet.** A read-along book opens as plain text.
- Books with only an audiobook aren't listed.
- Marking a book unread sets it to To read. Storyteller keeps the old position, but the app opens
  the book at its start.
- There are no ratings or other statuses.
- Bookmarks and highlights stay on your device.

## Problems

- **"Storyteller didn't accept that username and password."** Check them in Storyteller's web app.
- **"That URL responded, but not like…"** The app recognises Storyteller from its OPDS sign-in
  page, `/opds/auth/auth.json`. Use the address of the web app itself, without a path such as
  `/opds`.
