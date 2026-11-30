# Audiobooks and the car

## The player

- Plays in the background, with controls on the lock screen, in the notification (Android) and in
  Control Center (iOS).
- Chapters, a scrubber, playback speed, and a sleep timer by time or **end of chapter**.
- A mini player stays above the menu while a book is loaded. Its **X** ends playback.
- On Android, the top of the player has **audio output** (this phone's speaker, headphones or
  Bluetooth) and a **Cast** button. On iOS, use AirPlay in
  Control Center.
- When a book finishes, the player closes on the book's details. Playing it again starts from the
  beginning.

| | Android | iOS |
|---|---|---|
| Default speed | You choose | You choose |
| Skip forward and back | You choose (30 and 15 seconds to start with) | You choose (30 and 15 seconds to start with) |
| Rewind on resume | You choose, or off (off to start with) | You choose, or off (5 seconds to start with) |
| Skip silence | Yes | No |
| If the server's position differs from the device's | Asks which to keep | |

The options are under **Settings › Book Defaults › Audiobooks**.

Downloaded audiobooks play with no connection; see [Sync and offline](sync-and-offline.md).
Which servers have audiobooks is listed under
[what each one supports](../connecting/README.md#what-each-one-supports).

## Casting (Android)

Tap **Cast** and pick a device. On Android 17 and later, the first tap asks to find **nearby
devices**; without it no device appears. The device fetches the book from your server itself, so it must be
able to reach it. Some books can't be cast, and keep playing on the phone:

- **BookOrbit** books: the server doesn't accept a sign-in a Cast device can send.
- Books made of several files.

A downloaded book is cast from the server. Casting has been checked with Grimmory.

## In the car

Android Auto and Apple CarPlay show your audiobooks as **Continue listening**, **Downloaded** and
**All audiobooks**, with a now-playing screen showing the cover, chapter and progress.

- **Android Auto** adds search, and has rewind and fast-forward buttons.
- **CarPlay** has a playback speed button.

Playback starts where you left off, and your position goes back to the server when it can be
reached.

### If Dexxicon Reader doesn't appear in Android Auto

Android Auto hides apps installed from an APK. In Android Auto's settings, tap the version number
until developer mode turns on, then open **Developer settings** and enable **Unknown sources**.
