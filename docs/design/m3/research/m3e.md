# Material 3 Expressive: reference for designers and Android developers

Checked on 2026-12-22. Claims link to their source in brackets; one link at the end of a bullet, table caption or heading covers everything before it. `[src]` means it was read in the Compose material3 **1.5.0** source code, where the shipped token values live. **Unverified** marks anything not confirmed. "Inference" marks my own conclusion.

**Short version**

- Target `material3` **1.5.0** (stable since 18 Nov 2026 [rel]) through BOM **2026.12.00** [bom]. It forces AGP 9.1 or newer and `compileSdk` 37 [aar].
- Nearly all Expressive components are now stable. Still experimental: `LoadingIndicator`, `MaterialShapes`, app bar with search, carousel parallax, standalone bottom sheet [rel].
- Material's guidance puts main navigation in a **navigation bar with labels**, not in a floating toolbar [toolbar]. The screenshots do the opposite. That is a design decision to take knowingly.

---

## 1. What M3 Expressive is

1. An evolution of Material 3, not a new version: "this isn't M4", and M3 is not deprecated [build].
2. The aim is interfaces that create an emotional connection as well as working well [build].
3. Google's most researched update: 46 studies, more than 18,000 participants [build].
4. Participants spotted key elements up to four times faster on expressive screens [build].
5. People of all ages preferred the expressive designs [build].
6. It adds new components (button groups, FAB menu, loading indicator, scroll fields, split buttons, toolbars) and updates many others [build].
7. It adds four style systems: spring motion, emphasized type, 35 shapes with morphing, and wider use of colour [build].
8. The tactics: mix shapes, use rich colour, guide with type, contain content, add motion, let components adapt, create hero moments [build].
9. Hero moments are rare: one or two per product, not one per screen [build].
10. Usability still comes first: use different colour roles for actions and data, and uniform shapes where people compare numbers [usability].

---

## 2. Components

**How to read this section.** All measurements are dp from the 1.5.0 tokens [src] unless another source is given. "Stable" means no opt-in is needed in 1.5.0. "New" means it was missing or experimental in 1.4.0. Both were checked by scanning the source of the two versions [src] [src14].

### 2.1 Overview

| Component | Compose API | Status in 1.5.0 | Use it for |
|---|---|---|---|
| Floating toolbar | `HorizontalFloatingToolbar`, `VerticalFloatingToolbar` | Stable, new | Actions for the current page [toolbar] |
| Docked toolbar | `FlexibleBottomAppBar` | Stable, new | Replaces the bottom app bar [toolbar] |
| Short navigation bar | `ShortNavigationBar`, `ShortNavigationBarItem` | Stable since 1.4.0 | 3–5 main destinations [navbar] |
| Navigation rail | `WideNavigationRail`, `ModalWideNavigationRail` | Stable since 1.4.0 | Wider windows; the expanded form replaces the drawer [rail] |
| Button group, standard | `ButtonGroup` | Stable, new | Related actions; neighbours react when one is pressed [groups] |
| Button group, connected | `Row` of `ToggleButton` with `ButtonGroupDefaults.connected…ButtonShapes()` | Stable, new | Single or multiple choice; replaces segmented buttons [groups] |
| Split button | `SplitButtonLayout` with `SplitButtonDefaults.LeadingButton` / `TrailingButton` | Stable, new | One action plus a menu of variants [split] |
| FAB menu | `FloatingActionButtonMenu`, `FloatingActionButtonMenuItem`, `ToggleFloatingActionButton` | Stable, new | 2–6 related actions from a FAB [fabmenu] |
| Extended FAB | `Small…`, `Medium…`, `LargeExtendedFloatingActionButton` | Stable, new | Main action that needs a label [efab] |
| FAB | `FloatingActionButton`, `MediumFloatingActionButton`, `LargeFloatingActionButton` | Stable (medium is new) | The most important action on a screen [fab] |
| Loading indicator | `LoadingIndicator`, `ContainedLoadingIndicator` | **Experimental** | Waits under 5 s; pull to refresh [loading] |
| Wavy progress | `LinearWavyProgressIndicator`, `CircularWavyProgressIndicator` | Stable, new | Longer or measurable progress [progress] |
| Buttons, 5 sizes and press morph | `Button(shapes = …)` and the other styles | Stable | All buttons [buttons] |
| Toggle button | `ToggleButton`, `FilledTonal…`, `Elevated…`, `OutlinedToggleButton` | Stable, new | On/off choice shown as a button [buttons] |
| Icon buttons, sizes and widths | `IconButton`, `FilledTonalIconButton`… with `IconButtonDefaults.shapes()` | Stable | Compact actions [iconbtn] |
| Segmented list | `SegmentedListItem` | Stable, new | Grouped rows, settings [lists] |
| Carousel | `HorizontalMultiBrowseCarousel`, `HorizontalUncontainedCarousel`, `HorizontalCenteredHeroCarousel` | Stable, new (parallax is experimental) | Visual items [carousel] |
| Search | `SearchBar`, `ExpandedFullScreenContainedSearchBar` | Stable; app bar with search is experimental | Finding content [search] |
| Bottom sheet | `ModalBottomSheet` | **Still `@ExperimentalMaterial3Api`** | Extra content or actions [sheet] |
| Slider | `Slider`, `RangeSlider`, `VerticalSlider` | Stable, vertical is new | Picking a value [slider] |
| Switch with icon | `Switch(thumbContent = …)` | Stable | On/off settings [switch] |
| Chips | `FilterChip`, `InputChip` (with `ChipShapes`) | Stable, morph is new | Filters and entered values [chips] |
| App bars with subtitle | `MediumFlexibleTopAppBar`, `LargeFlexibleTopAppBar` | Stable, new | Page title [appbar] |
| Menus | `DropdownMenuPopup`, `DropdownMenuGroup`, selectable and checkable items | Stable, new (two item overloads are experimental) | Lists of choices [menus] |
| Scroll field | `ScrollField` | Stable, new | Picking numbers by scrolling [scrollfield] |
| Time picker | `TimePickerDialog`, `VibrantTimePickerDialog` | Stable, vibrant is new | Picking a time [timepicker] |

Two naming traps:

- The release notes say `SplitButton` replaces `SplitButtonLayout` [rel], but the 1.5.0 source contains only `SplitButtonLayout` [src]. Use that.
- The release notes write `WavyLinear…`. The real name is `LinearWavyProgressIndicator` [src].

**No longer recommended:** segmented buttons [segmented], bottom app bar [toolbar], tall baseline navigation bar [navbar], navigation drawer [drawer], small FAB and surface-coloured FAB [fab]. Instead of assist and suggestion chips, use extra small buttons [chips].

### 2.2 Navigation and toolbars

**Navigation bar** [navbar]
- 3–5 destinations of equal importance. Always show labels.
- Height 64 (the old bar is 80). Icon 24. Label style Label Medium [src].
- Active pill 56 × 32 with the label under it, or 40 high with 16 side padding when icon and label sit side by side. The active label uses `secondary` [src].

**Floating toolbar** [toolbar]
- Height 64, fully round, 8 padding at each end, 4 between items, 16 from the screen edge [src].
- Two colour styles. Standard: `surfaceContainer`. Vibrant: `primaryContainer`, with the selected button in `surfaceContainer` [src].
- It can sit next to a FAB, and can hide on scroll through `scrollBehavior` [src].
- Do not show it together with a navigation bar. Material's split: navigation bar on primary pages, toolbar on the pages below them.
- It may hold local navigation within one page.

**Docked toolbar:** height 64, full width, square corners, `surfaceContainer`, 16 side padding [src].

**Navigation rail:** 3–7 destinations, for medium and wider windows [rail]. Collapsed 96 wide (narrow 80), expanded 220–360 [src].

### 2.3 Buttons

Five sizes, two shapes (round, square), five styles (filled, tonal, outlined, elevated, text). Ideally one filled button per page [buttons].

| | XS | S (default) | M | L | XL |
|---|---|---|---|---|---|
| Height | 32 | 40 | 56 | 96 | 136 |
| Side padding | 16 | 16 | 24 | 48 | 64 |
| Icon | 20 | 20 | 24 | 32 | 40 |
| Icon to label gap | 8 | 8 | 8 | 12 | 16 |
| Square corner | 12 | 12 | 16 | 28 | 28 |
| Corner while pressed | 8 | 8 | 12 | 16 | 16 |
| Outline | 1 | 1 | 1 | 2 | 3 |
| Standard group gap | 18 | 12 | 8 | 8 | 8 |
| Connected group inner corner | 4 | 8 | 8 | 16 | 20 |
| Split button inner corner | 4 | 4 | 4 | 8 | 12 |

Source for the table: [src]

- **Press morph** happens only in the overload that takes `shapes = ButtonDefaults.shapes()` or `shapesFor(height)`. The plain `shape =` overload does not morph [src].
- **Size helpers:** `ButtonDefaults.contentPaddingFor(h)`, `iconSizeFor(h)`, `textStyleFor(h)`. Toggle buttons take `ToggleButtonSize.ExtraSmall … ExtraLarge` [src].
- **Toggle buttons** change from round to square when selected. Filled style: unselected `surfaceContainer` / `onSurfaceVariant`, selected `primary` / `onPrimary` [buttons].
- **Connected group:** 2 between buttons, minimum button width 48, selected button fully round [src]. Keep it on one line; it spans the available width [groups].
- **Split button:** 2 between the halves [src]; the menu opens 4 away [split].
- XS and S are smaller than 48, so they need a 48 touch target around them [targets].

**Icon buttons** have the same heights and corners. Widths, icon plus padding [src]:

| | XS | S | M | L | XL |
|---|---|---|---|---|---|
| Narrow | 28 | 32 | 48 | 64 | 104 |
| Uniform (default) | 32 | 40 | 56 | 96 | 136 |
| Wide | 40 | 52 | 72 | 128 | 184 |

### 2.4 FABs

| | FAB | Medium | Large |
|---|---|---|---|
| Size | 56 | 80 | 96 |
| Corner | 16 | 20 | 28 |
| Icon | 24 | 28 | 32 |
| Extended: side padding | 16 | 26 | 28 |
| Extended: icon to label gap | 8 | 16 | 20 |

Source for the table: [src]

- One FAB per screen [fab].
- FAB menu: round close button 56, items 56 high, 4 apart [src]. 2–6 items. Do not combine it with an extended FAB, toolbar or rail [fabmenu].

### 2.5 Progress and loading

- **Loading indicator:** shape 38 in a 48 container [src]; scalable 24–240. For waits of about 200 ms to 5 s. It replaces most indeterminate circular spinners. Never use it for a process that later shows a percentage [loading].
- **Pull to refresh** uses the contained version. Also offer a way to refresh without the gesture [loading].
- **Linear progress:** track 4, gap 4, end dot 4. Wave: amplitude 3, wavelength 40 (20 when indeterminate), total height 10 [src].
- **Circular:** 40 (48 with wave), amplitude 1.6, wavelength 15 [src].
- Colours: `primary` on `secondaryContainer` [src]. The end dot is needed when the track has less than 3:1 contrast [progress].
- Thicker tracks: pass a wider `stroke` and `trackStroke` [src].

### 2.6 Lists and cards

**Segmented list**
- Gap 2. Outer corners 16, inner corners 4, all corners 16 when pressed or selected [src].
- Rows are `surface`, so the page behind needs a container tone for the gaps to show (inference). Selected rows are `secondaryContainer` [src].
- Heights 56 / 72 / 88 for one, two or three lines. Side padding 16, 12 between parts, icons 20 [src].
- Label Body Large, supporting text Body Medium, overline Label Small [src].
- API: `SegmentedListItem(shapes = ListItemDefaults.segmentedShapes(index, count), …)` in a column spaced by `ListItemDefaults.SegmentedGap` [src].
- Do not show a state by colour alone, and do not mix selection controls in one list [lists].

**Cards**
- Corner 12 [src], padding 16, at most 8 between cards [cards].
- Filled `surfaceContainerHighest`; elevated `surfaceContainerLow` at level 1; outlined `surface` with `outlineVariant` [src].
- Avoid large corners on cards full of information, because the corners cut into the content [corner].

**Carousel:** corner 28, gap 8, sides 16, small items 40–56 wide. Offer "Show all". With reduced motion, items stay one size and parallax is off [carousel].

### 2.7 Inputs, sheets, app bars

- **Slider:** track 16 / 24 / 40 / 56 / 96; handle 4 wide and 44 / 44 / 52 / 68 / 108 high. Centered and range versions exist, and an icon inside the track is possible from M up [slider].
- **Switch:** track 52 × 32. Handle 16 off, 24 when on or with an icon, 28 pressed. Icon 16 [src]. Use only a check and an X as icons [switch].
- **Chips:** height 32, corner 12, fully round when selected [src]; gap 8 [chips]. The older `FilterChip` overload keeps a corner of 8 [src].
- **Search bar:** height 56, fully round, `surfaceContainerHigh` [src]. The contained style is recommended; its margins shrink from 24 to 12 when focused [search].
- **Bottom sheet:** top corners 28, `surfaceContainerLow`, drag handle 32 × 4 [src]. Maximum width 640. Open at no more than half the screen height [sheet].
- **Menus:** groups separated by gaps of 2; standard and vibrant (tertiary) colours [menus].
- **Elevation levels:** 0, 1, 3, 6, 8, 12. Use few of them [elevation].
- **App bars:** keep one or two actions. On scroll the bar becomes `surfaceContainer`, or stays transparent with filled icon buttons [appbar]. Sizes [src]:

| | Expanded height | Height with subtitle | Title | Subtitle |
|---|---|---|---|---|
| Small | 64 | 64 | Title Large | Label Medium |
| Medium flexible | 112 | 136 | Headline Medium | Label Large |
| Large flexible | 120 | 152 | Display Small | Title Medium |

---

## 3. Shape

### Corner scale [corner]

| Token | None | XS | S | M | L | L+ | XL | XL+ | XXL | Full |
|---|---|---|---|---|---|---|---|---|---|---|
| dp | 0 | 4 | 8 | 12 | 16 | 20 | 28 | 32 | 48 | pill |

- In Compose: `MaterialTheme.shapes.extraSmall … extraLarge`, plus `largeIncreased`, `extraLargeIncreased`, `extraExtraLarge`. None and Full are `RectangleShape` and `CircleShape` [src].
- **Nested corners:** inner radius = outer radius − padding [corner]. Example: a card with corner 28 and padding 12 holds an inner box with corner 16.

### Shape library: 35 shapes [src]

`Circle`, `Square`, `Slanted`, `Arch`, `Fan`, `Arrow`, `SemiCircle`, `Oval`, `Pill`, `Triangle`, `Diamond`, `ClamShell`, `Pentagon`, `Gem`, `Sunny`, `VerySunny`, `Cookie4Sided`, `Cookie6Sided`, `Cookie7Sided`, `Cookie9Sided`, `Cookie12Sided`, `Ghostish`, `Clover4Leaf`, `Clover8Leaf`, `Burst`, `SoftBurst`, `Boom`, `SoftBoom`, `Flower`, `Puffy`, `PuffyDiamond`, `PixelCircle`, `PixelTriangle`, `Bun`, `Heart`

### Where they belong

- **Yes:** image crops, avatars, decoration, hero moments, and feedback through morphing [shape].
- **No:** around long text or dense content [shape].
- Shapes carry no fixed meaning [shape]. So `Heart` does not say "heart rate" by itself; keep a label (inference).
- For numbers people compare, use one shape and one size [usability].

### In Compose

```kotlin
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
Box(Modifier.size(48.dp).clip(MaterialShapes.Cookie9Sided.toShape()))
```

- `MaterialShapes`, `toShape()` and `toPath()` still need the opt-in [src].
- **Morphing:** `Morph(a, b)` from `androidx.graphics:graphics-shapes`, then `morph.toPath(progress)`. Animate `progress` with a spring and wrap the path in a `Shape`. Google's page has a complete `MorphPolygonShape` class [shapes-c].
- `Morph` works between rounded polygons, not between arbitrary icons [shapes-c].
- Buttons, toggle buttons, chips and list items morph their own corners when given `shapes` [src].

---

## 4. Motion

### Springs [motion], values confirmed in [src]

Two families. **Spatial** springs move, resize and reshape things, and may overshoot. **Effects** springs change colour and opacity, and never overshoot.

| | Expressive: damping / stiffness | Standard: damping / stiffness |
|---|---|---|
| Fast spatial | 0.6 / 800 | 0.9 / 1400 |
| Default spatial | 0.8 / 380 | 0.9 / 700 |
| Slow spatial | 0.8 / 200 | 0.9 / 300 |
| Fast effects | 1.0 / 3800 | 1.0 / 3800 |
| Default effects | 1.0 / 1600 | 1.0 / 1600 |
| Slow effects | 1.0 / 800 | 1.0 / 800 |

**For HTML mockups**, the CSS equivalents of the expressive scheme [motion]:

| | `cubic-bezier` | Duration |
|---|---|---|
| Fast spatial | 0.42, 1.67, 0.21, 0.90 | 350 ms |
| Default spatial | 0.38, 1.21, 0.22, 1.00 | 500 ms |
| Slow spatial | 0.39, 1.29, 0.35, 0.98 | 650 ms |
| Fast effects | 0.31, 0.94, 0.34, 1.00 | 150 ms |
| Default effects | 0.34, 0.80, 0.34, 1.00 | 200 ms |
| Slow effects | 0.34, 0.88, 0.34, 1.00 | 300 ms |

### What to use where [motion-how]

- Fast: small things such as switches and buttons. Default: sheets and rails. Slow: full screen.
- Expressive is the recommended scheme. Standard suits utilitarian products.

```kotlin
val x by animateDpAsState(target, MaterialTheme.motionScheme.defaultSpatialSpec())
val c by animateColorAsState(color, MaterialTheme.motionScheme.defaultEffectsSpec())
```

- `MaterialExpressiveTheme` defaults to `MotionScheme.expressive()`; `MaterialTheme` defaults to `standard()` [src].
- `LocalMotionScheme` was removed; read `MaterialTheme.motionScheme` [rel].
- Material's page transition patterns still use the older easing and duration system [transitions].

### Predictive back

- On by default for apps that target API 36 and run on Android 16 or newer. `onBackPressed` is then no longer called [a16b].
- On Android 15 the system animations already work for apps that use the supported back APIs [pback].
- `ModalBottomSheet` and `SearchBar` animate with the gesture by themselves, and Navigation Compose 2.8.0+ cross-fades [pback].
- Intercepting back in the root activity turns off the back-to-home animation [pback].

### Reduced motion

- Material: replace slides and scales with subtle fades, and drop parallax and shape morphing [transitions].
- Compose multiplies animation time by `MotionDurationScale`; at 0 an animation ends on the next frame [mds]. That this always follows the system "Remove animations" setting is **unverified** (no official page found, and one developer reported otherwise), so test it on the phone.
- Read the setting with `ValueAnimator.areAnimatorsEnabled()` [vanim], and stop endless loops yourself (inference).

---

## 5. Typography

### Scale [type]; weights and emphasized weights from [src]

| Style | Size / line height (sp) | Weight | Emphasized weight | Tracking |
|---|---|---|---|---|
| Display Large | 57 / 64 | 400 | 500 | −0.25 |
| Display Medium | 45 / 52 | 400 | 500 | 0 |
| Display Small | 36 / 44 | 400 | 500 | 0 |
| Headline Large | 32 / 40 | 400 | 500 | 0 |
| Headline Medium | 28 / 36 | 400 | 500 | 0 |
| Headline Small | 24 / 32 | 400 | 500 | 0 |
| Title Large | 22 / 28 | 400 | 500 | 0 |
| Title Medium | 16 / 24 | 500 | 700 | 0.15 |
| Title Small | 14 / 20 | 500 | 700 | 0.1 |
| Body Large | 16 / 24 | 400 | 500 | 0.5 |
| Body Medium | 14 / 20 | 400 | 500 | 0.25 |
| Body Small | 12 / 16 | 400 | 500 | 0.4 |
| Label Large | 14 / 20 | 500 | 700 | 0.1 |
| Label Medium | 12 / 16 | 500 | 700 | 0.5 |
| Label Small | 11 / 16 | 500 | 700 | 0.5 |

- Emphasized styles keep the baseline size and add weight [src]. Use them for headlines, important actions, key information and unread items [build].
- In Compose: `typography.displayLargeEmphasized` and so on [src].
- **Trap in 1.5.0:** a `Typography(...)` that sets only baseline styles copies them into the emphasized slots, so "emphasized" text looks the same. Pass the emphasized styles explicitly. This changes in 1.6.0-alpha03 [rel].

### Fonts

| | Google Sans Flex | Roboto Flex |
|---|---|---|
| Licence | SIL OFL 1.1 [gsf-ofl] | SIL OFL 1.1 [rf-ofl] |
| Main axes | Weight 1–1000, width 25–151, optical size 1–144, slant −10–0, roundness (`ROND`) 0–100 [gsf-meta] | Weight, width, grade, optical size, slant and more [type-fonts] |
| Scripts | Latin and Latin Extended listed, **no Cyrillic subset** [gsf-meta] | Latin, Greek, Cyrillic [type-fonts] |

- **Bundling:** the OFL allows shipping the font inside an app, free or paid. The font may not be sold on its own, and its copyright and licence text must be included [ofl].
- Google's design article describes six axes, including grade [gsf-design], but the Google Fonts metadata lists five, without grade [gsf-meta]. Check the downloaded file before relying on `GRAD`.
- Material components still default to Roboto. Roboto Flex is not yet part of the M3 type scale [type-fonts].

### In Compose

```kotlin
@OptIn(ExperimentalTextApi::class)
fun gsf(w: Int, rond: Float = 0f) = Font(
    R.font.google_sans_flex, weight = FontWeight(w),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(w), FontVariation.Setting("ROND", rond)))

val AppFont = FontFamily(gsf(400), gsf(500), gsf(700))
val AppType = Typography(fontFamily = AppFont)   // constructor present in 1.5.0
```

- Variable fonts work from Android 8 [fonts-c]. `Typography(fontFamily = …)` is in the 1.5.0 source [src]. The snippet was not compiled: **unverified**.
- Numbers that change or line up need tabular figures [type-apply]: `TextStyle(fontFeatureSettings = "tnum")`. Whether Google Sans Flex has `tnum` is **unverified**.
- In dark theme, a slightly lower grade keeps light text from looking too bold [type-apply].

---

## 6. Colour

### Roles and tones

A tone is lightness from 0 (black) to 100 (white). Tones come from [src], meanings from [roles].

| Role | Light | Dark | Use |
|---|---|---|---|
| `primary` / `onPrimary` | 40 / 100 | 80 / 20 | Main action, active state |
| `primaryContainer` / `onPrimaryContainer` | 90 / 30 (see note) | 30 / 90 | Prominent fills |
| `secondary…` | same as primary | same as primary | Quieter accents |
| `tertiary…` | same as primary | same as primary | Contrasting accent |
| `error…` | same as primary | same as primary | Errors; not taken from the wallpaper |
| `surface`, `background` | 98 | 6 | Page |
| `onSurface` | 10 | 90 | Main text |
| `surfaceVariant` / `onSurfaceVariant` | 90 / 30 | 30 / 80 | Secondary text and icons use the second one |
| `surfaceDim` / `surfaceBright` | 87 / 98 | 6 / 24 | Dimmest and brightest surface in either theme |
| `surfaceContainerLowest` | 100 | 4 | Containers, from least… |
| `surfaceContainerLow` | 96 | 10 | |
| `surfaceContainer` | 94 | 12 | Default container, navigation areas |
| `surfaceContainerHigh` | 92 | 17 | |
| `surfaceContainerHighest` | 90 | 22 | …to most emphasis |
| `outline` | 50 | 60 | Borders that must be seen |
| `outlineVariant` | 80 | 30 | Dividers, card borders |
| `inverseSurface` / `inverseOnSurface` / `inversePrimary` | 20 / 95 / 80 | 90 / 20 / 40 | Snackbars |
| `scrim` | 0 | 0 | Behind modals |
| `…Fixed` / `…FixedDim` | 90 / 80 | 90 / 80 | Same colour in both themes |
| `on…Fixed` / `on…FixedVariant` | 10 / 30 | 10 / 30 | Text on fixed colours |

- **Note:** the static `lightColorScheme()` in 1.5.0 still uses tone **10** for `on…Container`. `expressiveLightColorScheme()` uses **30** [src].
- Only use matching pairs (`X` with `onX`). Fixed roles can cause contrast problems [roles].
- Use roles, never raw tones, or light/dark and contrast settings stop working [color-adv].

### How dynamic colour is built

1. Android takes one source colour from the wallpaper, then derives five key colours and their tonal palettes [dyn]. Roles pick tones from those palettes [color-sys].
2. The user's chosen **style** decides how colourful the result is. The default is `TONAL_SPOT`. Others: `VIBRANT`, `EXPRESSIVE`, `SPRITZ` (low colour), `RAINBOW`, `FRUIT_SALAD` [aosp-dyn].
3. Android 16's code maps each style to a `Scheme…` class and passes in a contrast value [aosp-cs].
4. Fidelity and Content are two more variants in Google's colour library [mcu]. In my test both kept the seed itself as `primaryContainer`. Android's code also has a `CONTENT` style [aosp-cs].

The app cannot choose the wallpaper style; it receives the result (inference from the API).

**In the app:** `dynamicLightColorScheme(context)` and `dynamicDarkColorScheme(context)` [cm3].

- **Android 14 and newer:** Compose reads the system's finished role colours, so it follows the user's style [src]. The system computes those colours with the user's contrast setting [aosp-toc], so contrast should follow too. This combines two sources and was not tested on a phone.
- **Android 12–13:** Compose rebuilds the roles from the tonal palettes, without contrast support [src].

**Contrast levels:** standard, medium (at least 3:1) and high (7:1 for key content) [color-sys]. Read the user's choice with `UiModeManager.getContrast()` and listen with `addContrastChangeListener` [uimode].

### Colours with a fixed meaning (red heart rate, sleep stages)

Material's rules [color-adv]:
- Do not replace a colour that carries meaning with one from dynamic colour.
- Define it as a **static colour**: one seed gives four roles (`color`, `onColor`, `colorContainer`, `onColorContainer`), built like the accent roles.
- Harmonising is optional. It shifts the hue slightly toward `primary`. Skip it for colours that must stay the same everywhere.

**Tested warning:** harmonising red `#D32F2F` with a green primary `#3F6836` gave `#C64400`, an orange-red. Google's page says the shift is limited so a red will not look orange [color-adv]; this result comes close. My recommendation: do **not** harmonise heart rate, sleep stages or alerts. Give each its own fixed palette, with tones 40 and 80 for the colour and 90 and 30 for the container (light and dark).

**Android API**
- `material3` has no public harmonise function [src]. The Views library has `MaterialColors.harmonizeWithPrimary(context, color)` and `MaterialColors.getColorRoles(color, isLightTheme)` [mdc]. This project already includes that library (1.12.0).
- Hold the results next to the theme:

```kotlin
@Immutable data class Meaning(val color: Color, val on: Color, val container: Color, val onContainer: Color)
val LocalHeart = staticCompositionLocalOf<Meaning> { error("no theme") }

fun meaning(seed: Int, light: Boolean) = MaterialColors.getColorRoles(seed, light).run {
    Meaning(Color(accent), Color(onAccent), Color(accentContainer), Color(onAccentContainer))
}
```

Not compiled: **unverified**. It does not react to the contrast setting.

### Exact scheme values for HTML mockups

Package `@material/material-color-utilities` 0.4.0, Apache-2.0 [mcu-npm]. **Tested** with this code:

```js
// scheme.mjs
import { Hct, DynamicScheme, Variant, MaterialDynamicColors, argbFromHex, hexFromArgb }
  from '@material/material-color-utilities';

const mdc = new MaterialDynamicColors();
export const roles = (seed, { dark = false, contrast = 0, variant = Variant.TONAL_SPOT, spec = '2021' } = {}) => {
  const s = new DynamicScheme({
    sourceColorHct: Hct.fromInt(argbFromHex(seed)),
    variant, contrastLevel: contrast, isDark: dark, specVersion: spec });
  return Object.fromEntries(mdc.allColors.map(c => [c.name, hexFromArgb(c.getArgb(s))]));
};
```

- **Plain `node scheme.mjs` fails** with `ERR_MODULE_NOT_FOUND`, because some internal imports lack file extensions. Bundle first; this worked: `npx esbuild scheme.mjs --bundle --platform=node --format=esm --outfile=out.mjs`
- Names come out as `primary_container`. Contrast runs from −1 to 1; 0 is standard and 1 is the maximum [mcu-npm]. Using 0.5 for "medium" is my reading.
- The README's `themeFromSourceColor()` is an older route. Whether it returns the surface container roles is **unverified**, so use the code above.
- Fixed meaning colours: `TonalPalette.fromInt(argbFromHex('#D32F2F')).tone(40)`.

Check values for seed `#6750A4`, tonal spot, spec 2021 (my test output):

| Role | Light | Dark |
|---|---|---|
| primary / on_primary | `#65558f` / `#ffffff` | `#cfbdfe` / `#36275d` |
| primary_container / on | `#e9ddff` / `#4d3d75` | `#4d3d75` / `#e9ddff` |
| secondary_container / on | `#e8def8` / `#4a4458` | `#4a4458` / `#e8def8` |
| tertiary_container / on | `#ffd9e3` / `#633b48` | `#633b48` / `#ffd9e3` |
| surface / on_surface | `#fdf7ff` / `#1d1b20` | `#141218` / `#e6e0e9` |
| surface_container | `#f2ecf4` | `#211f24` |
| surface_container_high | `#ece6ee` | `#2b292f` |
| on_surface_variant | `#49454e` | `#cac4cf` |
| outline / outline_variant | `#7a757f` / `#cac4cf` | `#948f99` / `#49454e` |

**Which spec?** The npm library has a 2021 and a 2025 spec and defaults to 2021 [mcu-npm]. The 2025 one gives different values, for example a dark `surface` of `#0f0d12`. Android 16's code names no spec version [aosp-cs], so which one a given phone uses is **unverified**. Use 2021 for mockups and compare with the real phone.

---

## 7. Android platform pieces

- **Edge to edge:** enforced when targeting API 35 [e2e]; targeting 36 removes the opt-out [a16b]. The gesture bar is transparent; the three-button bar gets a translucent layer unless `isNavigationBarContrastEnforced = false`. Protect the status bar with a gradient over scrolling content [e2e].
- **App icon:** add a `<monochrome>` layer. Layers 108 × 108, logo between 48 and 66. From Android 16 QPR2 the system themes icons that lack one [icon], so supply your own to control the result. QPR2 also lets users pick the icon shape [qpr2].
- **Splash:** shown by the system since Android 12. Icon 240 with a background (inside a circle of 160), or 288 without (circle of 192). Animation up to 1,000 ms. One opaque background colour. Library: `androidx.core:core-splashscreen` 1.2.0 [splash].
- **Haptics:** less is more. Prefer clear, short effects; no feedback beats a buzzy one [haptics]. Compose has `HapticFeedbackType.Confirm`, `Reject`, `ToggleOn`, `ToggleOff`, `SegmentTick` [haptic-c]. A sensible mapping (inference): switches use `ToggleOn/Off`, slider and chart scrubbing `SegmentTick`, saving `Confirm`.
- **Widgets (Glance):** wrap in `GlanceTheme { }` to get wallpaper colours. `androidx.glance:glance-material3` lets you pass your own scheme. Special shapes need a drawable [glance]. The stable version is 1.2.0 [glance-rel]. A widget with very little data may be one expressive shape; with more data, use shapes only as accents and keep the system corner radius [widget].
- **Quick Settings tile:** white 24 × 24 vector, label up to 18 characters, at most two tiles per app. For frequent actions, not for display-only information [qs].
- **Live Updates:** for something ongoing, started by the user and time-sensitive, such as a workout. Not for ambient information. Needs `POST_PROMOTED_NOTIFICATIONS`, an ongoing notification, a title, and no custom layout [live]. By those rules a background ring sync does not qualify (inference).
- **`Notification.ProgressStyle`** (Android 16) shows progress with segments and points [a16f].
- **Android 17** adds meaning colours for Live Updates: green safe, orange caution, red danger, blue information [a17f].

### Watch out when raising `targetSdk`

- **36:** predictive back by default, no edge-to-edge opt-out, and orientation locks ignored on screens at least 600 dp wide [a16b].
- **37:** talking to a server on the home network needs the new `ACCESS_LOCAL_NETWORK` runtime permission, and oversized widget images throw an exception [a17b]. This app uploads to a backend on the local network, so stay below 37 until that permission is handled (inference).
- `compileSdk` 37 does not force `targetSdk` 37. They are separate settings.

---

## 8. Upgrade path for this project

**Now:** AGP 8.13.2, Gradle 8.13, Kotlin 2.3.21, `compileSdk` 35, BOM 2024.12.01, Vico 2.0.0, Haze 1.1.1 (read from the project's build files).

### What each version needs

| BOM | material3 | Compose UI | `compileSdk` | AGP |
|---|---|---|---|---|
| 2026.06.01 | 1.4.0 | 1.11.4 | 35 | 8.6 |
| 2026.08.00, 2026.09.00 | 1.4.0 | 1.12.x | 37 | 9.1 |
| **2026.12.00** | **1.5.0** | 1.13.1 | **37** | **9.1** |

Versions were read from the BOM files, as in [bom]. Requirements were read from the metadata inside each published library, as in [aar].

One release note says the `compileSdk` 37 requirement was removed [rel]. The published 1.5.0 file still states `minCompileSdk=37` and `minAndroidGradlePluginVersion=9.1.0` [aar]. Trust the file.

### Option A, recommended: go to stable 1.5.0

1. **Gradle and AGP:** AGP 9.1.1 needs Gradle 9.3.1 and JDK 17 [agp91]. AGP 9.5 needs Gradle 9.6.0 [agp].
2. **Kotlin plugin:** remove `org.jetbrains.kotlin.android`; Kotlin support is built into AGP 9 [bik]. AGP then defaults to Kotlin 2.2.10, so pin 2.3.21 with `classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.21")` in the top-level build file [agp90]. Keep the Compose compiler plugin on the same Kotlin version.
3. Set `compileSdk = 37` and keep `targetSdk = 35`.
4. Use BOM 2026.12.00.
5. **Vico:** 3.2.3 fits best. It is built with Kotlin 2.3.21 and Compose 1.11 and needs `compileSdk` 36. Vico 3.4.0 is built with Kotlin 2.4.21 [vico-mvn]; using that from Kotlin 2.3.21 is **unverified**.
6. **Robolectric:** 4.17 and newer support SDK 37 [robo]. Whether 4.14.1 still works for tests pinned to SDK 35 is **unverified**.
7. **Haze:** 1.1.1 was built for Compose 1.7 [haze-mvn]; whether it runs on Compose 1.13 is **unverified**. Haze 2 has a new API [haze], and 2.3.0 needs `compileSdk` 37 [haze-mvn]. Expressive relies on solid surface tones, so dropping the blur is probably simplest (inference).

### Option B, stop-gap: keep AGP 8.13

BOM 2026.06.01 plus an explicit `material3:1.5.0-alpha18`, the last version that accepts `compileSdk` 35 and AGP 8.6 (read from the metadata of each alpha). It has the Expressive components, but it is an alpha: many need opt-ins, and some APIs changed before stable [rel]. Plain material3 1.4.0 is not enough, because it lacks most Expressive components [src14].

### What breaks in code

- `Slider` and `RangeSlider`: the stateless overloads are deprecated in favour of `SliderState`; `onValueChange` is now required and has moved [rel].
- `rememberModalBottomSheetState` becomes `rememberBottomSheetState` [rel].
- `ExposedDropdownMenu` needs a new import [rel].
- App bar scroll behaviours take a `ScrollableState` [rel].
- Checkbox sizes changed slightly [rel].
- `material-icons-extended` is frozen at 1.7.8 [bom] and no longer recommended; use Material Symbols vector files instead [icons].
- **Vico 2 to 3:** `core` is gone. Replace imports of `com.patrykandpatrick.vico.core` with `com.patrykandpatrick.vico.compose`, and Vico's own shapes with Compose shapes [vico3].

### Does Vico follow the theme?

Partly. `rememberM3VicoTheme()` reads `MaterialTheme.colorScheme`: series use primary, secondary and tertiary, lines use `outline`, text uses `onBackground` [vico-mvn]. Apply it with `ProvideVicoTheme(rememberM3VicoTheme()) { … }` [vico-theme]. It carries **colours only**: no fonts, shapes or motion. Set the text style on axes and markers yourself. For a quieter grid pass `lineColor = colorScheme.outlineVariant`.

### Theme entry point

`MaterialExpressiveTheme` is the right entry point and is stable. It changes less than its name suggests. It sets expressive motion, and falls back to the light expressive scheme if you pass no colours. **It does not switch to dark for you**, and it uses the normal `Shapes()` and `Typography()` [src].

```kotlin
@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    MaterialExpressiveTheme(
        colorScheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx),
        typography = AppType,          // pass emphasized styles too
        content = content,             // motion defaults to MotionScheme.expressive()
    )
}
```

Dynamic colour starts at Android 12 [cm3], so with `minSdk` 31 it is always available.

| Need | Call |
|---|---|
| Colour | `MaterialTheme.colorScheme.surfaceContainer` |
| Corner | `MaterialTheme.shapes.largeIncreased` |
| Decorative shape | `MaterialShapes.Cookie9Sided.toShape()` (opt-in) |
| Motion | `MaterialTheme.motionScheme.fastSpatialSpec()` |
| Type | `MaterialTheme.typography.displaySmallEmphasized` |

Nothing in this section was built. Do the AGP upgrade as its own step and test it before touching the UI.

---

## 9. Data-heavy and health screens

I found **no chart component and no current M3 chart specification** on m3.material.io. A 2022 post on accessible data visualisation exists [dv], but its text could not be read here: **unverified**. The advice below comes from general pages.

### Google's own health example: a breathing app [usability]

- Results sit in identical flower shapes, spaced apart, with large emphasized numbers.
- Main data uses `primary`; progress marks use `secondary`.
- The main action is an XL button; the results page uses a calmer medium button.
- The monthly statistics screen is deliberately quieter than the hero screen.
- Actions and data get different colour roles.

### Charts

- Graphics need at least 3:1 contrast against the background, small text 4.5:1, large text 3:1 [contrast].
- Do not rely on colour alone. The list guidance says so [lists]; for charts, add labels, line styles or position (inference).
- Alt text: "Summary of [data type] + [reason for showing the chart]", with the main takeaway and not every point [alt].
- Use wallpaper colours for neutral series and fixed meaning colours for heart rate and sleep stages (section 6; inference).
- Put wavy lines and expressive shapes on progress and highlights, never on measured data, where a wave looks like a signal (inference).

### Density

- Denser layouts suit screens where people scan and compare a lot, such as dashboards [density].
- Tighten the spacing between items, not the touch targets. Do not shrink targets below 48 by default [density].
- Spacing works on an 8 dp scale [spacing].

### Accessibility

- Touch targets at least 48 × 48, normally 8 apart [targets]. Material components do this themselves; for custom ones use `minimumInteractiveComponentSize()` [a11y].
- Text must work at 200%. Text and line height grow, padding stays [resize]. Android 14 and newer scales large text less than small text [a14].
- Fixed-height cards with a big number break first, so use minimum heights (inference).
- Never cut text without a way to read all of it [trunc].

---

## 10. What the four screenshots use

This section is my visual reading. Sizes are estimates, and the apps' code was not seen.

### Weather

| Seen | Material name |
|---|---|
| Location pill with two lines and an arrow | Custom tonal pill; closest is a medium `FilledTonalButton` |
| Round settings button | `FilledTonalIconButton` |
| Very large "7°" | Display Large or a bigger custom size: an editorial treatment [type-ed] |
| Moon in a scalloped shape | `Cookie7Sided` or `Cookie9Sided`, container role |
| "Feels 4°" pills | Tonal pills. Not chips, if they cannot be tapped |
| "Locally verified" badge | `primaryContainer` pill with a small cookie and a check |
| Row of metrics in different shapes | `Cookie6Sided`, `Cookie9Sided` or `Cookie12Sided`, `Clover4Leaf`, `Sunny`. Colours look fixed, not theme roles |
| Cards | `surfaceContainer` on `surface`, corner `extraLarge` (28) |
| Hourly strip | Custom chart with fully round bars |
| Floating pill at the bottom | `HorizontalFloatingToolbar`; the selected item is a `primary` pill with icon and label |

**Against the guidance:** the toolbar is used as main navigation [toolbar], and unselected items have no label [navbar]. Mixed shapes in the metric row work against comparing values [usability].

### Gestures and cards

| Seen | Material name |
|---|---|
| Rows as separate cards | `surface` or `surfaceBright` on a `surfaceContainer` page, corner about 20 (`largeIncreased`), gap about 12. Looser than the segmented list, which uses 2 |
| Top bar | Small `TopAppBar` with tonal icon buttons |
| Tip banner | Filled card in a container role with a close `IconButton` |
| Coloured icon boxes | Corner 16 (`large`), static custom colours, one per topic |
| Thin line before the switch | A row with two targets: tap opens details, the switch toggles |
| Switches with check and X | `Switch(thumbContent = …)` |
| Round button | FAB with full corners (the standard corner is 16) |
| Font | Looks like Google Sans or Google Sans Flex |

### Alerts

| Seen | Material name |
|---|---|
| Big title with a line below | `LargeFlexibleTopAppBar(title, subtitle)` |
| Coloured section headers | `titleSmall` or `labelLarge` in `primary` |
| Grouped rows | `SegmentedListItem`, gap 2, inner corner 4. The outer corner looks like 28 (default is 16), so probably custom |
| Icons in varied shapes | `MaterialShapes` (cookies, clover, sunny, flower) in one container colour |
| Trailing switches | `Switch` without icons |
| Bottom pill | `HorizontalFloatingToolbar` again, as navigation |

### Appearance

| Seen | Material name |
|---|---|
| System / Light / Dark | Connected button group of `ToggleButton`s; the selected one is a `primary` full pill |
| Settings blocks | Segmented list with controls inside the rows |
| OLED black switch | `Switch` with a check. Pure black is not the default: dark `surface` is tone 6 and `surfaceContainerLowest` tone 4 [src], so the scheme must be overridden |
| Theme previews | Horizontal scroll row; the selected one has a thick `primary` outline |
| Colour swatches in many shapes | `MaterialShapes` as decoration: a good use, since nothing is compared |

### What to take, and what to change

- **Take:** segmented lists, connected groups, large title with subtitle, shaped icon containers, one hero shape on the main screen.
- **Change:** use `ShortNavigationBar` for the main tabs. If the floating pill is wanted anyway, show a label on every item and never add a second bar.
- **Change:** use one shape for all metrics in a row that people compare.

---

## 11. What stayed unverified

1. None of the Kotlin was compiled, and the AGP 9 upgrade was not tried on this project.
2. Which colour spec (2021 or 2025) a given phone uses.
3. Haze 1.1.1 on Compose 1.13, Vico 3.4.0 with Kotlin 2.3.21, and Robolectric 4.14.1 after the upgrade.
4. That Compose always follows "Remove animations".
5. Dynamic colour following the contrast setting: supported by source code, not seen on a phone.
6. The 2022 data visualisation post, and `tnum` and the grade axis in Google Sans Flex.
7. Section 10, which is a visual reading.

---

## Sources

All opened on 2026-12-22.

- a11y: <https://developer.android.com/develop/ui/compose/accessibility/api-defaults>
- a14: <https://developer.android.com/about/versions/14/features>
- a16b: <https://developer.android.com/about/versions/16/behavior-changes-16>
- a16f: <https://developer.android.com/about/versions/16/features>
- a17b: <https://developer.android.com/about/versions/17/behavior-changes-17>
- a17f: <https://developer.android.com/about/versions/17/features>
- aar: <https://dl.google.com/android/maven2/androidx/compose/material3/material3-android/1.5.0/material3-android-1.5.0.aar>
- agp: <https://developer.android.com/build/releases/about-agp>
- agp90: <https://developer.android.com/build/releases/agp-9-0-0-release-notes>
- agp91: <https://developer.android.com/build/releases/agp-9-1-0-release-notes>
- alt: <https://m3.material.io/foundations/content-design/alt-text>
- aosp-cs: <https://android.googlesource.com/platform/frameworks/libs/systemui/+/refs/heads/android16-release/monet/src/com/android/systemui/monet/ColorScheme.java>
- aosp-dyn: <https://source.android.com/docs/core/display/dynamic-color>
- aosp-toc: <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/packages/SystemUI/src/com/android/systemui/theme/ThemeOverlayController.java>
- appbar: <https://m3.material.io/components/app-bars/guidelines>
- bik: <https://developer.android.com/build/migrate-to-built-in-kotlin>
- bom: <https://dl.google.com/android/maven2/androidx/compose/compose-bom/2026.12.00/compose-bom-2026.12.00.pom>
- build: <https://m3.material.io/building-with-m3-expressive>
- buttons: <https://m3.material.io/components/buttons/guidelines>
- cards: <https://m3.material.io/components/cards/guidelines>
- carousel: <https://m3.material.io/components/carousel/guidelines>
- chips: <https://m3.material.io/components/chips/guidelines>
- cm3: <https://developer.android.com/develop/ui/compose/designsystems/material3>
- color-adv: <https://m3.material.io/styles/color/advanced/define-new-colors>
- color-sys: <https://m3.material.io/styles/color/system/how-the-system-works>
- contrast: <https://m3.material.io/foundations/designing/color-contrast>
- corner: <https://m3.material.io/styles/shape/corner-radius-scale>
- density: <https://m3.material.io/foundations/layout/grids-spacing/density>
- drawer: <https://m3.material.io/components/navigation-drawer/overview>
- dv: <https://m3.material.io/blog/data-visualization-accessibility>
- dyn: <https://developer.android.com/develop/ui/views/theming/dynamic-colors>
- e2e: <https://developer.android.com/develop/ui/compose/system/system-bars>
- efab: <https://m3.material.io/components/extended-fab/guidelines>
- elevation: <https://m3.material.io/styles/elevation>
- fab: <https://m3.material.io/components/floating-action-button/guidelines>
- fabmenu: <https://m3.material.io/components/fab-menu/guidelines>
- fonts-c: <https://developer.android.com/develop/ui/compose/text/fonts>
- glance: <https://developer.android.com/develop/ui/compose/glance/theme>
- glance-rel: <https://developer.android.com/jetpack/androidx/releases/glance>
- groups: <https://m3.material.io/components/button-groups/guidelines>
- gsf-design: <https://design.google/library/google-sans-flex-font>
- gsf-meta: <https://github.com/google/fonts/blob/main/ofl/googlesansflex/METADATA.pb>
- gsf-ofl: <https://github.com/google/fonts/blob/main/ofl/googlesansflex/OFL.txt>
- haptic-c: <https://developer.android.com/reference/kotlin/androidx/compose/ui/hapticfeedback/HapticFeedbackType>
- haptics: <https://developer.android.com/develop/ui/views/haptics/haptics-principles>
- haze: <https://github.com/chrisbanes/haze>
- haze-mvn: <https://repo1.maven.org/maven2/dev/chrisbanes/haze/haze-android/>
- icon: <https://developer.android.com/develop/ui/compose/system/icon_design_adaptive>
- iconbtn: <https://m3.material.io/components/icon-buttons/guidelines>
- icons: <https://developer.android.com/develop/ui/compose/graphics/images/material>
- lists: <https://m3.material.io/components/lists/guidelines>
- live: <https://developer.android.com/develop/ui/views/notifications/live-update>
- loading: <https://m3.material.io/components/loading-indicator/guidelines>
- mcu: <https://github.com/material-foundation/material-color-utilities>
- mcu-npm: <https://cdn.jsdelivr.net/npm/@material/material-color-utilities@0.4.0/dynamiccolor/dynamic_scheme.d.ts>
- mdc: <https://github.com/material-components/material-components-android/blob/master/docs/theming/Color.md>
- mds: <https://developer.android.com/reference/kotlin/androidx/compose/ui/MotionDurationScale>
- menus: <https://m3.material.io/components/menus/guidelines>
- motion: <https://m3.material.io/styles/motion/overview/specs>
- motion-how: <https://m3.material.io/styles/motion/overview/how-it-works>
- navbar: <https://m3.material.io/components/navigation-bar/guidelines>
- ofl: <https://openfontlicense.org/ofl-faq/>
- pback: <https://developer.android.com/develop/ui/compose/system/predictive-back-setup>
- progress: <https://m3.material.io/components/progress-indicators/guidelines>
- qpr2: <https://developer.android.com/about/versions/16/qpr2/release-notes>
- qs: <https://developer.android.com/develop/ui/views/quicksettings-tiles>
- rail: <https://m3.material.io/components/navigation-rail/guidelines>
- rel: <https://developer.android.com/jetpack/androidx/releases/compose-material3>
- resize: <https://m3.material.io/foundations/writing/text-resizing>
- rf-ofl: <https://github.com/google/fonts/blob/main/ofl/robotoflex/OFL.txt>
- robo: <https://github.com/robolectric/robolectric/releases/tag/robolectric-4.17>
- roles: <https://m3.material.io/styles/color/roles>
- scrollfield: <https://m3.material.io/components/scroll-fields/guidelines>
- search: <https://m3.material.io/components/search/guidelines>
- segmented: <https://m3.material.io/components/segmented-buttons/guidelines>
- shape: <https://m3.material.io/styles/shape/overview-principles>
- shapes-c: <https://developer.android.com/develop/ui/compose/graphics/draw/shapes>
- sheet: <https://m3.material.io/components/bottom-sheets/guidelines>
- slider: <https://m3.material.io/components/sliders/guidelines>
- spacing: <https://m3.material.io/styles/spacing>
- splash: <https://developer.android.com/develop/ui/views/launch/splash-screen>
- split: <https://m3.material.io/components/split-button/guidelines>
- src: <https://dl.google.com/android/maven2/androidx/compose/material3/material3/1.5.0/material3-1.5.0-sources.jar>
- src14: <https://dl.google.com/android/maven2/androidx/compose/material3/material3/1.4.0/material3-1.4.0-sources.jar>
- switch: <https://m3.material.io/components/switch/guidelines>
- targets: <https://m3.material.io/foundations/designing/structure>
- timepicker: <https://m3.material.io/components/time-pickers/guidelines>
- toolbar: <https://m3.material.io/components/toolbars/guidelines>
- transitions: <https://m3.material.io/styles/motion/transitions/applying-transitions>
- trunc: <https://m3.material.io/foundations/writing/text-truncation>
- type: <https://m3.material.io/styles/typography/type-scale-tokens>
- type-apply: <https://m3.material.io/styles/typography/applying-type>
- type-ed: <https://m3.material.io/styles/typography/editorial-treatments>
- type-fonts: <https://m3.material.io/styles/typography/fonts>
- uimode: <https://developer.android.com/reference/android/app/UiModeManager>
- usability: <https://m3.material.io/foundations/usability>
- vanim: <https://developer.android.com/reference/android/animation/ValueAnimator>
- vico-mvn: <https://repo1.maven.org/maven2/com/patrykandpatrick/vico/compose-m3/>
- vico-theme: <https://guide.vico.patrykandpatrick.com/common/vicotheme.md>
- vico3: <https://github.com/patrykandpatrick/vico/releases/tag/v3.0.0>
- widget: <https://developer.android.com/design/ui/mobile/guides/widgets/style>

[a11y]: https://developer.android.com/develop/ui/compose/accessibility/api-defaults
[a14]: https://developer.android.com/about/versions/14/features
[a16b]: https://developer.android.com/about/versions/16/behavior-changes-16
[a16f]: https://developer.android.com/about/versions/16/features
[a17b]: https://developer.android.com/about/versions/17/behavior-changes-17
[a17f]: https://developer.android.com/about/versions/17/features
[aar]: https://dl.google.com/android/maven2/androidx/compose/material3/material3-android/1.5.0/material3-android-1.5.0.aar
[agp]: https://developer.android.com/build/releases/about-agp
[agp90]: https://developer.android.com/build/releases/agp-9-0-0-release-notes
[agp91]: https://developer.android.com/build/releases/agp-9-1-0-release-notes
[alt]: https://m3.material.io/foundations/content-design/alt-text
[aosp-cs]: https://android.googlesource.com/platform/frameworks/libs/systemui/+/refs/heads/android16-release/monet/src/com/android/systemui/monet/ColorScheme.java
[aosp-dyn]: https://source.android.com/docs/core/display/dynamic-color
[aosp-toc]: https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/packages/SystemUI/src/com/android/systemui/theme/ThemeOverlayController.java
[appbar]: https://m3.material.io/components/app-bars/guidelines
[bik]: https://developer.android.com/build/migrate-to-built-in-kotlin
[bom]: https://dl.google.com/android/maven2/androidx/compose/compose-bom/2026.12.00/compose-bom-2026.12.00.pom
[build]: https://m3.material.io/building-with-m3-expressive
[buttons]: https://m3.material.io/components/buttons/guidelines
[cards]: https://m3.material.io/components/cards/guidelines
[carousel]: https://m3.material.io/components/carousel/guidelines
[chips]: https://m3.material.io/components/chips/guidelines
[cm3]: https://developer.android.com/develop/ui/compose/designsystems/material3
[color-adv]: https://m3.material.io/styles/color/advanced/define-new-colors
[color-sys]: https://m3.material.io/styles/color/system/how-the-system-works
[contrast]: https://m3.material.io/foundations/designing/color-contrast
[corner]: https://m3.material.io/styles/shape/corner-radius-scale
[density]: https://m3.material.io/foundations/layout/grids-spacing/density
[drawer]: https://m3.material.io/components/navigation-drawer/overview
[dv]: https://m3.material.io/blog/data-visualization-accessibility
[dyn]: https://developer.android.com/develop/ui/views/theming/dynamic-colors
[e2e]: https://developer.android.com/develop/ui/compose/system/system-bars
[efab]: https://m3.material.io/components/extended-fab/guidelines
[elevation]: https://m3.material.io/styles/elevation
[fab]: https://m3.material.io/components/floating-action-button/guidelines
[fabmenu]: https://m3.material.io/components/fab-menu/guidelines
[fonts-c]: https://developer.android.com/develop/ui/compose/text/fonts
[glance]: https://developer.android.com/develop/ui/compose/glance/theme
[glance-rel]: https://developer.android.com/jetpack/androidx/releases/glance
[groups]: https://m3.material.io/components/button-groups/guidelines
[gsf-design]: https://design.google/library/google-sans-flex-font
[gsf-meta]: https://github.com/google/fonts/blob/main/ofl/googlesansflex/METADATA.pb
[gsf-ofl]: https://github.com/google/fonts/blob/main/ofl/googlesansflex/OFL.txt
[haptic-c]: https://developer.android.com/reference/kotlin/androidx/compose/ui/hapticfeedback/HapticFeedbackType
[haptics]: https://developer.android.com/develop/ui/views/haptics/haptics-principles
[haze]: https://github.com/chrisbanes/haze
[haze-mvn]: https://repo1.maven.org/maven2/dev/chrisbanes/haze/haze-android/
[icon]: https://developer.android.com/develop/ui/compose/system/icon_design_adaptive
[iconbtn]: https://m3.material.io/components/icon-buttons/guidelines
[icons]: https://developer.android.com/develop/ui/compose/graphics/images/material
[lists]: https://m3.material.io/components/lists/guidelines
[live]: https://developer.android.com/develop/ui/views/notifications/live-update
[loading]: https://m3.material.io/components/loading-indicator/guidelines
[mcu]: https://github.com/material-foundation/material-color-utilities
[mcu-npm]: https://cdn.jsdelivr.net/npm/@material/material-color-utilities@0.4.0/dynamiccolor/dynamic_scheme.d.ts
[mdc]: https://github.com/material-components/material-components-android/blob/master/docs/theming/Color.md
[mds]: https://developer.android.com/reference/kotlin/androidx/compose/ui/MotionDurationScale
[menus]: https://m3.material.io/components/menus/guidelines
[motion]: https://m3.material.io/styles/motion/overview/specs
[motion-how]: https://m3.material.io/styles/motion/overview/how-it-works
[navbar]: https://m3.material.io/components/navigation-bar/guidelines
[ofl]: https://openfontlicense.org/ofl-faq/
[pback]: https://developer.android.com/develop/ui/compose/system/predictive-back-setup
[progress]: https://m3.material.io/components/progress-indicators/guidelines
[qpr2]: https://developer.android.com/about/versions/16/qpr2/release-notes
[qs]: https://developer.android.com/develop/ui/views/quicksettings-tiles
[rail]: https://m3.material.io/components/navigation-rail/guidelines
[rel]: https://developer.android.com/jetpack/androidx/releases/compose-material3
[resize]: https://m3.material.io/foundations/writing/text-resizing
[rf-ofl]: https://github.com/google/fonts/blob/main/ofl/robotoflex/OFL.txt
[robo]: https://github.com/robolectric/robolectric/releases/tag/robolectric-4.17
[roles]: https://m3.material.io/styles/color/roles
[scrollfield]: https://m3.material.io/components/scroll-fields/guidelines
[search]: https://m3.material.io/components/search/guidelines
[segmented]: https://m3.material.io/components/segmented-buttons/guidelines
[shape]: https://m3.material.io/styles/shape/overview-principles
[shapes-c]: https://developer.android.com/develop/ui/compose/graphics/draw/shapes
[sheet]: https://m3.material.io/components/bottom-sheets/guidelines
[slider]: https://m3.material.io/components/sliders/guidelines
[spacing]: https://m3.material.io/styles/spacing
[splash]: https://developer.android.com/develop/ui/views/launch/splash-screen
[split]: https://m3.material.io/components/split-button/guidelines
[src]: https://dl.google.com/android/maven2/androidx/compose/material3/material3/1.5.0/material3-1.5.0-sources.jar
[src14]: https://dl.google.com/android/maven2/androidx/compose/material3/material3/1.4.0/material3-1.4.0-sources.jar
[switch]: https://m3.material.io/components/switch/guidelines
[targets]: https://m3.material.io/foundations/designing/structure
[timepicker]: https://m3.material.io/components/time-pickers/guidelines
[toolbar]: https://m3.material.io/components/toolbars/guidelines
[transitions]: https://m3.material.io/styles/motion/transitions/applying-transitions
[trunc]: https://m3.material.io/foundations/writing/text-truncation
[type]: https://m3.material.io/styles/typography/type-scale-tokens
[type-apply]: https://m3.material.io/styles/typography/applying-type
[type-ed]: https://m3.material.io/styles/typography/editorial-treatments
[type-fonts]: https://m3.material.io/styles/typography/fonts
[uimode]: https://developer.android.com/reference/android/app/UiModeManager
[usability]: https://m3.material.io/foundations/usability
[vanim]: https://developer.android.com/reference/android/animation/ValueAnimator
[vico-mvn]: https://repo1.maven.org/maven2/com/patrykandpatrick/vico/compose-m3/
[vico-theme]: https://guide.vico.patrykandpatrick.com/common/vicotheme.md
[vico3]: https://github.com/patrykandpatrick/vico/releases/tag/v3.0.0
[widget]: https://developer.android.com/design/ui/mobile/guides/widgets/style
