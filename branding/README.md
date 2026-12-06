# Branding

The logo, and listing assets for the app stores (Amazon Appstore, Google Play, App Store). Regenerate
whenever the icon or the UI changes materially. `concepts/` holds the original logo concepts
(B became the logo). Moved here from `store/branding/` to match other projects (issue #326).

## Logo colours (issue #324)

| Part | Colour |
|---|---|
| Background | `#152238` |
| Head outline (4.6-unit stroke on the 108-unit canvas) | `#C7CED9` |
| Eyes and nose | `#9AA4B4` |
| Muzzle | `#57C9B4` (Aqua) |
| Bookmark | `#8A94A6` |

The muzzle is drawn under the outline. The same artwork is in
`app/src/main/res/drawable/ic_launcher_foreground.xml` (the source of truth) and the iOS app
icon, `iosApp/Dexxicon/Assets.xcassets/AppIcon.appiconset/icon-1024.png`.

**Layout (issue #333):** `icon.svg` centres the fox vertically and scales it 1.25× about the
tile centre, so it fills about 80% of the tile's height. The store icons, the promo image's
icon tile, the iOS app icon (rendered straight from `icon.html` at 1024) and the app store
header (`app-store-header.html`) all use this layout. The Android launcher foreground keeps
the original, unscaled layout, because Android crops launcher icons to a circle or squircle
and a 1.25× fox would push the ears out of the adaptive-icon safe zone.

## Files

| File | Size | Used for |
|---|---|---|
| `icon.svg` | vector | Source for the launcher/store icon — the `ic_launcher` adaptive icon flattened (background `#152238` + `ic_launcher_foreground` paths). |
| `icon-512x512.png` | 512×512 | Store icon (Amazon "512 x 512px", Play "hi-res icon"). PNG-32. |
| `icon-114x114.png` | 114×114 | Amazon small icon. |
| `promotional-1024x500.png` | 1024×500 | Amazon promotional image / Play feature graphic (landscape). |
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

When only the icon changes, keep the promo's text: resize the render to 300×300 and paste it
over the icon tile at (64, 100) (issue #312 did this for the Aqua muzzle). Keep `icon.svg` in
step with `app/src/main/res/drawable/ic_launcher_foreground.xml`, which is the source of truth
for the artwork. One intended difference (issue #314): the store icon shifts the mark up 9.25
units so it is vertically centred on the square, while the launcher keeps its original layout
for Android's icon masks.

Screenshots — see "Store screenshots" above. On Android, `adb exec-out screencap -p > x.png`
per screen, and `adb shell wm size reset` afterwards if the size was forced.
