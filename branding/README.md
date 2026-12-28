# Branding

The logo, and listing assets for the app stores (Amazon Appstore, Google Play, App Store). Regenerate
whenever the icon or the UI changes materially. Moved here from `store/branding/` to match other
projects (issue #326).

## The logo (issue #927)

A fox's head with an open book and a bookmark, in use since December 2026. `logo.svg` is the original
artwork ("Scout-Reader") with a see-through background, and `logo-1024x1024.png` is the same picture as
an image. Everything else is made from `logo.svg`.

| Part | Colour |
|---|---|
| Background | `#152238` |
| Head outline and pages | `#C7CED9` |
| Eyes and nose | `#9AA4B4` |
| Cheeks, bookmark and book cover | `#60B8FF` |

**Layout:** on the square icons (`icon.svg`, the store icons, the promo image and the iOS app icon)
the logo is 78% of the tile's width, centred, which keeps the ears clear of rounded corners. The
Android launcher icon is smaller: Android crops it to a circle or another shape, so the ears and the
book stay inside the 66dp circle that every shape shows. Themed icons use one colour, with the blue
parts half see-through.

**Copies of the artwork:** `icon.svg`, `icon.html` and `app-store-header.html` hold it unchanged. The
Android ones, `app/src/main/res/drawable/ic_launcher_foreground.xml` and `ic_launcher_monochrome.xml`,
have the head cut where `logo.svg`'s mask leaves a gap round the book, because Android's vector format
has no masks. The iOS app icon is
`iosApp/Dexxicon/Assets.xcassets/AppIcon.appiconset/icon-1024.png`.

## Archive

`archive/2026-12-bookmark-fox/` holds the logo used before (the fox with a bookmark tail): its store
images, sources and early concepts, the Android launcher files and the iOS app icon. Don't use them
for anything new.

## Files

| File | Size | Used for |
|---|---|---|
| `logo.svg` | vector | The original logo artwork, see-through background. |
| `logo-1024x1024.png` | 1024×1024 | The same picture as an image. |
| `icon.svg` | vector | The logo on the navy tile: source for the store icons and the iOS app icon. |
| `icon-512x512.png` | 512×512 | Store icon (Amazon "512 x 512px", Play "hi-res icon"). PNG-32. |
| `icon-114x114.png` | 114×114 | Amazon small icon. |
| `promotional-1024x500.png` | 1024×500 | Amazon promotional image / Play feature graphic (landscape). |
| `app-store-header-5244x2950.png` | 5244×2950 | App Store header, rendered from `app-store-header.html`. |
| `screenshots/play-phone/` | 1280×2560 | Google Play phone screenshots (Play allows at most 2:1). |
| `screenshots/play-tablet/` | 2560×1600 | Google Play tablet screenshots, landscape; also Amazon's largest accepted size. |
| `screenshots/appstore-iphone-6.3/` | 1206×2622 | App Store 6.3" iPhone (iPhone 18 Pro simulator). |
| `screenshots/appstore-ipad-13/` | 2064×2752 | App Store 13" iPad (iPad Pro 13-inch (M5) simulator), portrait. |
| `screenshots/appstore-iphone-duo-cover/` | 1398×2034 | App Store iPhone Duo, cover screen. |
| `screenshots/appstore-iphone-duo-inner/` | 2853×2007 | App Store iPhone Duo, inner screen, landscape. |

## Store screenshots (issues #459, #581)

Plain screenshots of the dark theme, numbered in listing order: Home, Library, book details,
reader, player, Settings, Social. Retaken with 2.0.0 (#581) against made-up content: a
`calibre-server` library of invented books (each with its own blurb) called "Home library", a
stand-in Audiobookshelf server with two audiobooks part-listened, and a stand-in Kavita server
("Book club") whose invented readers (Priya, Tomas, Juno) share reviews of the same books for the
Social feed. Status bars use demo mode (9:41, full battery and signal, no notifications).

- **Android:** `adb reverse tcp:8085 tcp:8085` (and 8086) so the app reaches the servers at
  `127.0.0.1`; `adb shell settings put global sysui_demo_allowed 1` plus the `com.android.systemui.demo`
  broadcasts for the status bar; `adb shell cmd uimode night yes`. The phone set comes from the
  test phone AVD with `wm size 1280x2560`; the tablet set from a 2560×1600 tablet AVD.
- **iOS:** the same replies replayed by a small server on the Mac (no calibre there), the app
  built for the simulator, `xcrun simctl status_bar … override --time 9:41`, `simctl ui … appearance
  dark`, the app's theme set to Dark, and `simctl io … screenshot`. On the iPad simulator, set
  Settings › Multitasking & Gestures to Full Screen Apps first, or the app runs as a window with
  its name in the status bar.
- **iPhone Duo:** the simulator starts with the app on its cover screen, and simctl can't fold it
  (`screenConfig … power` only blanks a screen). Unfold it by hand in the Simulator app, relaunch
  the app (`simctl launch`) so it opens on the inner screen, and capture with
  `--display=primary-1`. idb's taps still go to the cover screen, so someone has to open the inner
  screen's views by hand. The inner set came from a loop that saved the inner screen every two
  seconds whenever it changed, while the views were opened by hand.

## Regenerating

Icons/promo — render `icon.svg` at 1024², then downscale:

```bash
chrome --headless --disable-gpu --force-device-scale-factor=1 \
  --default-background-color=00000000 --window-size=1024,1024 \
  --screenshot=icon_render.png icon.html    # icon.html wraps icon.svg with margin:0
```

then resize with Pillow to 512 / 114, and composite the 1024×500 promo (icon left, title +
tagline right, `#152238` background).

The 1024 render, without transparency, is also the iOS app icon. When only the icon changes, keep the
promo's text: resize the render to 300×300 and paste it over the icon tile at (64, 100). The command
for the App Store header is at the top of `app-store-header.html`.

Screenshots — see "Store screenshots" above. On Android, `adb exec-out screencap -p > x.png`
per screen, and `adb shell wm size reset` afterwards if the size was forced.
