# Codex

*New in 1.7.0.*

[Codex](https://github.com/ajslater/codex) is a comic server. Choose **Codex** as the server type,
enter the address you open Codex's web app at (including any path, such as `/codex`), and sign in
with your Codex username and password. Codex 2.0 or later is needed.

## What works

- Publishers are the libraries, and series are the series. A publisher lists its series, and a
  series lists its issues, the way Codex's web app steps down. Search and sort work throughout.
- Continue reading: your comics part-way through, most recently read first.
- CBZ, CBR and PDF open from the whole file, and can be kept offline.
- CB7 and CBT are read page by page from the server, as Codex's own reader does.
- Your page syncs both ways. A comic opens where Codex's own reader left it.
- Read and unread. Marking a comic unread also takes it back to its first page, as it does in
  Codex.

## Limits

- **Browsing in the app changes the web app's last list.** Codex remembers the search, sort and
  filters of the last list you opened, for the web app and the app alike. After browsing in the
  app, the web app may open with the app's sort.
- A page read here reaches Codex a few seconds later: Codex saves positions in the background.
- Codex sends a whole comic before it opens; it can't be streamed part by part.
- Folders, story arcs and reading lists aren't shown.
- There are no ratings or other statuses.
- Bookmarks and highlights stay on your device.

## Problems

- **"Codex didn't accept that username and password."** Check them in Codex's web app.
- **Marking read or saving your page fails behind a reverse proxy.** Codex checks that changes
  come from its own address. Use the address you open the web app at. If the web app works there
  but the app doesn't, set `server.csrf_trusted_origins` in Codex's config to that address.
