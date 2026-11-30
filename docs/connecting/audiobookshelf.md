# Audiobookshelf

*New in 1.5.0, which isn't released yet.*

Choose **Audiobookshelf** as the server type.

## Sign in with a password

Enter your server's address and your account, then tap **Test connection**.

## Sign in with single sign-on

1. The server's administrator adds this address to **Allowed Mobile Redirect URIs**, under
   **Settings › Authentication › OpenID Connect**:

   ```
   dexxicon://oauth
   ```

2. In the app, enter the server's address and tap **Sign in with SSO**.

If the address hasn't been added, the app says so.

## What works

- Book libraries, search, series and collections.
- Audiobooks, including those made of several files, which play as one book.
- Ebooks, for items that have an ebook and no audio.
- Listening and reading position, both ways, and Continue shelves.
- Mark as read and unread.

## Limits

- Audiobooks made of several files can't be downloaded yet, or cast.
- Podcast libraries aren't shown.
- An ebook attached to an audiobook isn't offered.
- Bookmarks and highlights stay on your device.
