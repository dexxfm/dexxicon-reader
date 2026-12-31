# Documentation

## Using the app

| Guide | What's in it |
|---|---|
| [Connecting a server](connecting/README.md) | Adding a server, single sign-on, and what each kind supports |
| [Home and Library](guide/library.md) | Shelves, search, series, collections and book details |
| [Reading](guide/reading.md) | EPUB, PDF and comic readers |
| [Audiobooks and the car](guide/audiobooks.md) | The player, Android Auto and CarPlay |
| [Sync and offline](guide/sync-and-offline.md) | What syncs where, downloads and KOReader |
| [Profiles](guide/profiles.md) | Sharing a device, switching and PINs |

## Servers

- [BookOrbit and Grimmory / BookLore](connecting/bookorbit-grimmory.md)
- [Kavita](connecting/kavita.md)
- [Komga](connecting/komga.md)
- [Audiobookshelf](connecting/audiobookshelf.md)
- [Calibre content server](connecting/calibre.md)
- [OPDS catalogs](connecting/opds.md)

## Working on the app

| Document | What's in it |
|---|---|
| [Building from source](dev/building.md) | Requirements, build and test commands, project layout |
| [Design](dev/design.md) | Colours, shapes, type and navigation |
| [Android Auto](dev/android-auto.md) | What the app declares, and how to test and submit it |
| [Performance](dev/performance.md) | The baseline profile and what has been measured |
| [Branding](../branding/README.md) | The logo and store listing images |

## Where things go

- The [README](../README.md) says what the app is and where to get it. Keep it short.
- How to use a feature goes in `docs/guide/`; anything specific to one server goes in that
  server's page in `docs/connecting/`.
- Notes for people changing the code go in `docs/dev/`.
- A change that alters what a user sees updates its page in the same pull request.
- The privacy policy is published on
  [dexxfm.app](https://www.dexxfm.app/dexxicon-reader-privacy-policy/). Change it there;
  [PRIVACY.md](../PRIVACY.md) only points to it.
- Releases are recorded in the [changelog](../CHANGELOG.md).
