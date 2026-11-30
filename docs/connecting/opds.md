# OPDS catalogs

OPDS is a standard way to publish a book catalog. The app reads OPDS 2.0, and 1.2 where that's all
a catalog offers.

## Free books, no account

Choose **Project Gutenberg** or **Open Library** as the server type and save. There's nothing to
type.

## Any other catalog

Choose **OPDS catalog**, enter the catalog's own feed address (for Calibre-Web, usually
`<your server>/opds`), and a username and password if it asks for them.

## What works

- Browsing the catalog's sections, with covers and search.
- The catalog's own sort orders and filters, where it offers them.
- Reading books the catalog gives away. EPUB is tested; PDF and comics are offered but haven't
  been.

## Sync with KOReader

A custom catalog can share your place with the KOReader app. When adding or editing it, open the
KOReader option and enter your sync account. The app suggests `/api/koreader` on the catalog's
host, which you can change. You can also set it up under **Settings › Reading sync**.

Only how far through the book you are is shared. Project Gutenberg and Open Library have no
KOReader sync.

## Limits

- Borrowing books, such as Open Library loans, isn't supported.
- Audiobooks aren't played.
- Books can't be downloaded for offline reading.
- There are no reading statuses, ratings, series or collections.
- Bookmarks and highlights stay on your device.
