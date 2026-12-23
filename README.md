# Dexxicon Reader

A reader for your self-hosted ebooks, comics and audiobooks, on Android and iOS. It connects to
your own server, keeps your place in step with it, and plays audiobooks in the car through
Android Auto and Apple CarPlay.

<p>
  <a href="https://github.com/dexxfm/dexxicon-reader/releases"><img alt="latest release" src="https://img.shields.io/github/v/release/dexxfm/dexxicon-reader?sort=semver"></a>
  <img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white">
  <img alt="iOS 16+" src="https://img.shields.io/badge/iOS-16%2B-000000?logo=apple&logoColor=white">
  <a href="LICENSE"><img alt="MIT" src="https://img.shields.io/badge/licence-MIT-green"></a>
  <a href="https://discord.gg/TWKjnNwd2"><img alt="Join us on Discord" src="https://img.shields.io/badge/Discord-Join%20us-5865F2?logo=discord&logoColor=white"></a>
</p>

<p>
  <a href="https://apps.apple.com/app/dexxicon-reader/id6811600657"><img alt="Get it on the App Store" src="https://img.shields.io/badge/iOS-Get%20it%20on%20the%20App%20Store-0D96F6?logo=apple&logoColor=white&style=for-the-badge"></a>
  <a href="https://play.google.com/store/apps/details?id=com.dexxfm.dexxicon_reader"><img alt="Get it on Google Play" src="https://img.shields.io/badge/Android-Get%20it%20on%20Google%20Play-01875F?logo=googleplay&logoColor=white&style=for-the-badge"></a>
  <a href="https://github.com/dexxfm/dexxicon-reader/releases/latest"><img alt="Download the APK" src="https://img.shields.io/badge/Android-Download%20the%20APK-3DDC84?logo=android&logoColor=white&style=for-the-badge"></a>
</p>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/home.png" width="200" alt="Home screen"><br><sub>Home</sub></td>
    <td align="center"><img src="docs/screenshots/library.png" width="200" alt="Library screen"><br><sub>Library</sub></td>
    <td align="center"><img src="docs/screenshots/book-detail.png" width="200" alt="Book details screen"><br><sub>Book details</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/reader.png" width="200" alt="Ebook reader"><br><sub>Reader</sub></td>
    <td align="center"><img src="docs/screenshots/player.png" width="200" alt="Audiobook player"><br><sub>Audiobook player</sub></td>
    <td align="center"><img src="docs/screenshots/social.png" width="200" alt="Social feed"><br><sub>Social</sub></td>
  </tr>
</table>

## Supported servers

| Server | Connects through | Your place syncs |
|---|---|---|
| [BookOrbit](docs/connecting/bookorbit-grimmory.md) | its own API | Yes, with ratings, statuses, bookmarks and highlights |
| [Grimmory / BookLore](docs/connecting/bookorbit-grimmory.md) | its own API | Yes, with ratings, statuses, bookmarks and highlights |
| [Kavita](docs/connecting/kavita.md) | its own API | Yes |
| [Komga](docs/connecting/komga.md) | its own API | Yes |
| [Audiobookshelf](docs/connecting/audiobookshelf.md) ¹ | its own API | Yes |
| [Calibre content server](docs/connecting/calibre.md) ¹ | its own API | Yes, when signed in |
| [Stump](docs/connecting/stump.md) ² | its own API | Yes, with read, unread and did not finish |
| [Codex](docs/connecting/codex.md) ³ | its own API | Yes, with read and unread |
| [Storyteller](docs/connecting/storyteller.md) ⁴ | its own API | Yes, with To read, Reading and Read |
| [WebDAV folders](docs/connecting/webdav.md) ⁵ (Nextcloud, ownCloud, a NAS) | WebDAV | Yes, in a small file beside each book, with read, unread, bookmarks and highlights |
| [OPDS catalogs](docs/connecting/opds.md), including Project Gutenberg and Open Library | OPDS 2.0 / 1.2 | With a KOReader sync account |

¹ New in 1.5.0. ² New in 1.6.0. ³ New in 1.7.0. ⁴ New in 1.8.0. ⁵ New in 2.2.0.

You can add several servers at once. Their books appear together in one library.

### Single sign-on (SSO): what to add to your identity provider

To sign in to your server through an identity provider such as Authentik or Keycloak, the
provider has to allow the address the app returns to after you sign in. Copy the addresses for
your server exactly as shown below, replacing `<your server>` with the address you type into the
app (for example `https://books.example.com`).

In **Authentik**: Applications › Providers › your server's provider › Edit › **Redirect
URIs/Origins**. Add each address as its own line, matching mode **Strict**, and save.
In **Keycloak**: Clients › your server's client › **Valid redirect URIs**.

#### Grimmory / BookLore

Add both of these in the identity provider:

```
https://<your server>/oauth2-callback
grimmory://oauth2-callback
```

- The first is the server's own web sign-in address. If signing in on the website already works,
  it's already there.
- The second starts with `grimmory://`, not `dexxicon://`, on purpose: it's the return address
  Grimmory itself accepts from apps, so the server needs no change. The iPhone and iPad app use it
  from 2.6.3 onwards so that passkeys and Safari's saved sign-ins work. Without it, the app falls
  back to the first address and says so.
- In Grimmory, nothing to change, unless an admin has filled in its list of mobile redirect URIs;
  then add `grimmory://oauth2-callback` to that list too.

#### BookOrbit

Add both of these in the identity provider:

```
https://<your server>/oauth2-callback
bookorbit://oauth2-callback
```

- Same as Grimmory: the first is the server's web sign-in address, and the second, starting with
  `bookorbit://`, is the return address BookOrbit itself accepts from apps (used from 2.6.3 on
  iPhone and iPad).
- In BookOrbit, nothing to change, unless the server sets its own `NATIVE_REDIRECT_URI`. The app
  always returns to `bookorbit://oauth2-callback`, so with a different value there it signs in
  inside the app with the first address instead, and says so.

#### Audiobookshelf

Nothing extra in the identity provider beyond what Audiobookshelf's own SSO setup asks for. In
Audiobookshelf, add this under **Settings › Authentication › OpenID Connect › Allowed Mobile
Redirect URIs**:

```
dexxicon://oauth
```

The app also asks for the `offline_access` scope so that it stays signed in; see your server's
guide under [Connecting a server](docs/connecting/README.md).

## Install

- **iPhone and iPad** (iOS 16 or later): get it on the
  [App Store](https://apps.apple.com/app/dexxicon-reader/id6811600657). To try new versions
  before they reach the store, join the beta through
  [TestFlight](https://testflight.apple.com/join/JGZW1hqK).
- **Android** (10 or later): get it on
  [Google Play](https://play.google.com/store/apps/details?id=com.dexxfm.dexxicon_reader).
  To install it without the store, download the APK from the
  [latest release](https://github.com/dexxfm/dexxicon-reader/releases/latest) and open it.
  Android asks you to allow installs from your browser or file manager the first time.

Then open **Settings › Manage servers**, add your server's address and account, and test the
connection. [Connecting a server](docs/connecting/README.md) covers each kind, including single
sign-on.

## What it does

- **Reads** EPUB, PDF and comics (CBZ and CBR), streamed from your server or kept offline.
  EPUB margins come in presets or your own values for each side; Auto layout uses two pages
  in landscape.
  [Reading](docs/guide/reading.md)
- **Plays** audiobooks in the background, with chapters, speed and a sleep timer, in the car,
  and on a Cast device.
  [Audiobooks and the car](docs/guide/audiobooks.md)
- **Organises** every server's books into one searchable library, with series, collections and a
  Home screen you can arrange. [Home and Library](docs/guide/library.md)
- **Keeps your place** in step with your server, so you can carry on in its web reader or on
  another device. [Sync and offline](docs/guide/sync-and-offline.md)

No ads, analytics or tracking. The app talks to the servers you add, and your passwords are
encrypted on your device. See the [privacy policy](https://www.dexxfm.app/dexxicon-reader-privacy-policy/).

## Documentation

All guides are listed in [docs/](docs/README.md). Releases and their changes are in the
[changelog](CHANGELOG.md).

Building or changing the app? Start with [Building from source](docs/dev/building.md).

## Support

Found a bug or want a feature? [Open an issue](https://github.com/dexxfm/dexxicon-reader/issues).
If Dexxicon Reader is useful to you, consider buying me a coffee:
[ko-fi.com/dexxfm](https://ko-fi.com/dexxfm)

[<img alt="Support me on Ko-fi" src="https://storage.ko-fi.com/cdn/kofi3.png?v=3" height="36">](https://ko-fi.com/dexxfm)

## Licence

[MIT](LICENSE): free to use, modify and fork. Keep the copyright notice and licence text, and
credit the original project (`github.com/dexxfm/dexxicon-reader`).

Bundled third-party components keep their own licences, among them the Readium toolkit
(BSD-3-Clause), Media3 and AndroidX (Apache-2.0), the
[Figtree](docs/licenses/FIGTREE_OFL.txt) and [Manrope](docs/licenses/MANROPE_OFL.txt) typefaces (OFL), junrar (UnRar licence, free for
reading archives) and, in the MOBI, AZW3 and FB2 converter, logic ported from
[foliate-js](docs/licenses/FOLIATE_JS_MIT.txt) (MIT). The English dictionary the reader can
download is the [Open English WordNet](docs/licenses/OPEN_ENGLISH_WORDNET.md) (CC BY 4.0).
