# Connecting a server

1. Open **Settings › Manage servers › Add server**.
2. Choose the **Server type**.
3. Enter the server's address, then your username and password.
4. Tap **Test connection**, then save.

You can add as many servers as you like, and drag them into the order you want. That order is
used in the server list, and decides whose books come first.

A server you can't reach for a while can be turned off instead of removed: in **Manage servers**,
open its **⋮** menu and choose **Turn off**. It keeps its sign-in, but the app stops browsing and
syncing it until you choose **Turn on**.

## The address

Enter it as you would in a browser, with the port if there is one, such as
`books.example.com` or `http://192.168.1.5:6060`. If you leave out `http://` or `https://`, the
app tries HTTPS first, then HTTP. Plain HTTP is allowed, and the app tells you when a connection
isn't encrypted.

On **Android 17** and later, a server on your local network also needs the **Nearby devices**
permission. The app asks when you test such a server, or at launch for one you already have.
If you said no, allow it in the phone's settings for Dexxicon Reader.

If the address turns out to belong to a different kind of server from the one you picked, the app
switches the server type to match.

## Pick your server

| Server type | Sign-in | Guide |
|---|---|---|
| BookOrbit or Grimmory | Password or single sign-on | [Guide](bookorbit-grimmory.md) |
| Kavita | Password | [Guide](kavita.md) |
| Komga | Password | [Guide](komga.md) |
| Audiobookshelf ¹ | Password or single sign-on | [Guide](audiobookshelf.md) |
| Calibre content server ¹ | Password, or none | [Guide](calibre.md) |
| Stump ² | Password | [Guide](stump.md) |
| Codex ³ | Password | [Guide](codex.md) |
| Storyteller ⁴ | Password | [Guide](storyteller.md) |
| WebDAV folder ⁵ | Password | [Guide](webdav.md) |
| OPDS catalog | Password, or none | [Guide](opds.md) |
| Project Gutenberg, Open Library | None | [Guide](opds.md) |

¹ New in 1.5.0. ² New in 1.6.0. ³ New in 1.7.0. ⁴ New in 1.8.0. ⁵ New in 2.2.0.

## What each one supports

| | BookOrbit | Grimmory | Kavita | Komga | Audiobookshelf | Calibre | Stump | Codex | Storyteller | OPDS | WebDAV |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Ebooks and comics | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Comics and PDFs | Ebooks | Yes | Yes |
| Audiobooks | Yes | Yes | No | No | Yes | No | No | No | No | No | No |
| Series | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | No | No |
| Collections or shelves | Yes | Yes | Yes | Yes | Yes | No | No | No | Yes | No | Folders |
| Position sync | Yes | Yes | Yes | Yes | Yes | Signed in | Yes | Yes | Yes | KOReader | Progress file |
| Continue shelves from the server | Yes | Yes | Yes | Yes | Yes | No | Yes | Yes | Yes | No | No |
| On Deck | Yes | Yes | Yes | Yes | No | No | Yes | No | No | No | No |
| Read and unread | Yes | Yes | Yes | Yes | Yes | No | Yes | Yes | Yes | No | Yes |
| Other statuses and ratings | Yes | Yes | No | No | No | No | Did not finish | No | Reading | No | No |
| Bookmarks sync | Yes | Yes | No | No | No | No | No | No | No | No | Progress file |
| Highlights sync | Both ways | Both ways | No | No | No | No | No | No | No | No | Progress file |
| Offline downloads | Yes | Yes | Most books | Yes | Not multi-file audiobooks | Yes | With the Download files permission | Not CB7 or CBT | Yes | No | Yes |

Where bookmarks and highlights don't sync, they are kept on your device.

## Problems

- **It asks you to sign in again.** The saved session has expired and couldn't be renewed. Sign
  in once more; for single sign-on, check the `offline_access` note in your server's guide.
- **"Couldn't reach" on Home.** The app shows which server didn't answer. Your downloaded books
  still open.
- **A server is down.** The app gives up on it after 15 seconds and shows the other servers'
  books, then stops asking it for a while. Pull down to try it again, or turn it off.
- **Anything else:** [open an issue](https://github.com/dexxfm/dexxicon-reader/issues), saying
  which server and version you use. On Android, iPhone and iPad, **Settings › Feedback › Report a problem**
  prepares an email with your device's details and the app's logs. Nothing is sent until you send it.
