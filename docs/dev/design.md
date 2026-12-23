# Design

The cover-led design ([#395](https://github.com/dexxfm/dexxicon-reader/issues/395)) lives in
`core/designsystem`, one multiplatform module used by Android and iOS. This page describes what
the code does; the code is the authority.

## Direction

Near-black or near-white grounds let book covers carry the colour. The app's own controls use one
teal family, the floating menu above all, with neutral chips. A book's own screens take their
colours from its cover. Controls are rounded: pills for buttons, chips and the menu, soft corners
for covers and cards.

## Colour

`theme/Color.kt` defines the values and `theme/Theme.kt` maps them to Material 3 roles.

| Role | Dark | Light |
|---|---|---|
| Background and surface | `#0C0C10` | `#FAF8FB` |
| Text | `#F5F4F7` | `#17161C` |
| Muted text | `#B9B6C1` | `#55525D` |
| Highest surface (chips, tracks) | `#26252D` | `#DEDAE3` |
| Primary | `#B9E4D6` | `#006B5C` |
| Primary container (the menu) | `#16453B` | `#B9E4D6` |

Read the resolved theme from `LocalDarkTheme`, not `isSystemInDarkTheme()`: the in-app Light or
Dark setting can differ from the phone's.

### Cover colour

`theme/CoverColors.kt` finds a cover's most colourful hue, and `CoverTheme` re-colours everything
inside it, so ordinary `MaterialTheme` colours work unchanged. Lightness is chosen per role and
never taken from the cover, which keeps text readable. `CoverTint.field` is the dark field a
cover's artwork stands on, with white text over it. Book details and the player use it.

Format badges (`component/FormatBadge.kt`) keep fixed colours of their own: they are a legend.

## Shape

| Token | Value | Used for |
|---|---|---|
| `Pill` | 50% | Buttons, chips, search fields, the menu, the mini player |
| `CoverShapeSmall` | 10dp | Covers in grids and lists |
| `CoverShapeMedium` | 16dp | Larger covers |
| `DexxiconShapes` | 10, 14, 16, 20, 28dp | Material's card, dialog and sheet slots |

Use `Pill` directly for anything that must stay fully rounded at any height.

## Type

Figtree (`theme/Type.kt`) in static weights from Regular to ExtraBold, bundled as Compose
resources so both platforms load the same files. Every Material type slot uses it. Large headlines
and `titleLarge` are ExtraBold. Its Cyrillic, Greek and Vietnamese letters are Manrope's, put into the same files by `tools/fonts/build_app_font.py`. Licences: [Figtree OFL](../licenses/FIGTREE_OFL.txt), [Manrope OFL](../licenses/MANROPE_OFL.txt).

## Navigation

Home, Library and Settings, in `nav/PillNav.kt`:

- **Under 600dp wide:** `FloatingPillNavBar`, a pill floating over the content. The current
  destination widens to show its name. Screens leave `FloatingNavClearance` below their last item.
- **600dp and wider:** `PillNavigationRail`, the same pill upright at the side.
- **iPhone Duo:** the pill sits in the system's side column or status band, using SF Symbols.

The distance above the system navigation bar is platform-specific
(`PillExtraBottomMargin`) and was set on real devices. Check on a device before changing it.

## Larger screens

From 720dp, Library and book details sit side by side.

## Home's opening panel

`shared/.../home/HomeHero.kt`: a card in the cover's colour, with the whole cover beside the title
and the buttons. Where they don't fit beside it (narrow screens with large text) the buttons move
under the cover. From 600dp wide it is a taller panel with the cover on the right.

## Mini player

`shared/.../player/MiniPlayer.kt`: a floating pill with a thin progress line, at every width.
