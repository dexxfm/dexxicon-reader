# BookOrbit and Grimmory / BookLore

Choose **BookOrbit or Grimmory** as the server type. The app works out which one it is.

- **BookOrbit:** including 3.0.
- **Grimmory:** 3.5.0 or later.

## Sign in with a password

Enter your server's address and your normal account, then tap **Test connection**.

## Sign in with single sign-on

If your server signs you in through an identity provider (Authentik, Keycloak and the like),
enter the address and tap **Sign in with SSO**.

In the identity provider, the server's administrator adds both of these redirect URIs (use the
one for your server):

```
https://<your server>/oauth2-callback
grimmory://oauth2-callback
```

```
https://<your server>/oauth2-callback
bookorbit://oauth2-callback
```

- The first is the server's own web sign-in address. If signing in on the website already works,
  it's already there.
- The second is the return address the server itself accepts from apps. On iPhone and iPad (from
  2.6.3), the app signs in through Apple's sign-in sheet with it, so passkeys and Safari's saved
  sign-ins work. In Grimmory, add `grimmory://oauth2-callback` to its mobile redirect URIs too, but
  only if an admin has filled in that list. In BookOrbit, leave `NATIVE_REDIRECT_URI` unset (or
  set to `bookorbit://oauth2-callback`), as any other value makes the app sign in inside the app.
- Without the second address, the iPhone and iPad app signs in inside the app with the first
  address, and says which address to add for passkeys. Android always signs in inside the app with
  the first address.

### Staying signed in

The app asks your provider for the `offline_access` scope, which is what lets it renew your
session. The provider has to allow it:

- In **Authentik**, add the *offline_access* scope mapping to the OAuth2 provider.
- In the server's OIDC settings, leave "scopes" blank or include `offline_access`, so it isn't
  removed.

Without it you'll be asked to sign in again each time the short session runs out.

## What works

- Every library, in one list or one at a time.
- Series, collections, BookOrbit smart scopes and Grimmory shelves. A collection can be pinned to
  Home.
- Continue reading and listening, and On Deck (your *Want to read* books).
- Reading status and your 1 to 5 star rating.
- Position sync for ebooks, PDFs, comics and audiobooks, matching the web reader.
  BookOrbit EPUB positions use a spot in the original book's text when it can be found there,
  and the percentage otherwise. A page can still land slightly off when the app shows the text
  differently from the original book.
- Bookmarks, both ways.
- Highlights and notes sync both ways with **Grimmory** and **BookOrbit**. The EPUB highlight
  editor includes BookOrbit's colors and styles. BookOrbit uploads require a verified EPUB
  position and source file; otherwise the highlight remains on the device. Existing local-only
  highlights are not automatically retried with a newly inferred position.
- A **Highlights** list for each EPUB, and **View on server** on a book's details.

## Limits

- MOBI, AZW3 and FB2 books open as an EPUB the app makes from them; a book that has an EPUB too
  opens the EPUB. Their reading place syncs as a percentage, and highlights in them stay on the
  device on BookOrbit. Copy-protected (DRM) books can't be opened.
- CB7 comics can't be opened.
