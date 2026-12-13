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

Downloaded audiobooks play with no connection, and start without waiting for the server; see
[Sync and offline](sync-and-offline.md). If the server then says you were somewhere else on another
device, Android asks which place to use, and iPhone moves ahead when the other place is further on.
Which servers have audiobooks is listed under
[what each one supports](../connecting/README.md#what-each-one-supports).

## Casting (Android)

Tap **Cast** and pick a device. On Android 17 and later, the first tap asks to find **nearby
devices**; without it no device appears.

Your phone passes the book to the Cast device: it fetches it from your server, or reads the
downloaded copy, and serves it over your Wi-Fi. So casting works with any server the phone can
reach, and a downloaded book can be cast with the server offline.

- Keep the phone **on and on the same network** as the Cast device. Playback stops if it leaves.
- Casting uses more battery than listening elsewhere, because the phone stays awake.
- The book travels over your network unencrypted, at a random address that works only while
  you're casting. Your sign-in stays on the phone.
- A network that keeps its devices apart, such as many guest networks, can't be used.

Books made of several files can't be cast yet, and keep playing on the phone.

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
