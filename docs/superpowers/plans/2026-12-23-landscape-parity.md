# Landscape staged player — parity with ReChord

Design doc, 23 December 2026. Approved by the operator: "hasil akhirnya samain isinya,
ukuran, posisinya". Everything below is measured or read from ReChord's own source, never guessed.

## 1. Evidence

Operator screenshots, both 2340 x 1080 px, same device, same navigation mode:

- `D:\Downloads\Screenshot_20261223-164547_Nocturne.png` (ours, layout POSTER, landscape)
- `D:\Downloads\Screenshot_20261223-164802_ReChord.png` (reference, layout POSTER, landscape)

Derived density: ~2.7 px per dp (capsule height 107 px = 38.84 dp; glyph 71 px = 26 dp; title ink
51 px at 24 sp). Screen is therefore ~867 x 400 dp, so `narrow` (w < 680) is false and `short`
(h < 420) is true on this device.

Measured ink bands, in px, right column only:

| Element | Nocturne | ReChord |
|---|---|---|
| title | y 140..190, x 1196 (h 51) | y 151..199, x 1251 (h 49) |
| artist | y 225..254 (h 30) | y 229..263 (h 35, has descender) |
| third line | y 282..314, "Up All Night" | y 279..306, "Playing from Mix lagu" |
| lyric block | absent | y 374..449 and y 469..513 |
| pill capsules | centre y 394, first capsule x 1307 | centre y 638, first capsule x 1323 |
| stream line | y 695..726, "Opus · 141 kbps" | y 717..744, "Opus · 48.0 kHz · Stereo" |
| volume row | y 502..561 | y 745..809 |
| dock glyphs | y 868..928, span x 1269..2201 | y 925..983, span x 1390..2147 |
| dock caption | y 975..1000, "Ponsel ini" | none |
| rim top label | "3:49" (total) | "-1:44" (remaining) |

## 2. Target spec — every value and where it comes from

Column geometry (`AlternateNowPlaying.kt`, landscape branch):

- left pane: `stageWidth * (narrow ? 0.45 : 0.50)` — AN:785
- right column padding: `start = narrow ? 8.dp : 14.dp`, `end = narrow ? 10.dp : 18.dp` — AN:938-939
- top padding: `if (vinyl) 44.dp else 24.dp` — AN:944
- block spacing: `controlsSpacing = if (shortLandscape) 2.dp else 4.dp` — AN:784
- content sits below the status bar: the whole player is inside
  `windowInsetsPadding(WindowInsets.safeDrawing.union(stableStatusBarInsets()))` — AN:933-936

Credits (`PlayerLayoutCredits`, AN:1607-1631):

- title: `headlineSmall` (24 sp) copied with `FontWeight.Bold`, colour `LocalPlayerAccent`
- artist: `bodyMedium` (14 sp), colour accent at alpha 0.74
- origin: `PlaybackOriginCaption` — `labelSmall` (11 sp), accent, shadow `black 0.55 / y+1 / blur 4`,
  text from `playbackOriginText()`: "Playing from %s" where `%s` = playback source, else album, else "queue"
  (PC:164-206)

Lyric slab — `PosterLyricsSlot` → `PosterPlainLyricsPreview` (PL:651-757), landscape, height-bounded:

- line style: `titleLarge` (20 sp), weight Bold for the current line, SemiBold for the rest
- current line: alpha 0.96, `maxLines = 2`; next: 0.56, 0.40, 0.28; previous lines: 0.34
- spacing 10 dp; vertical padding 2 dp; line count from height: <92 dp → 2, <148 → 3, <210 → 4, else 5,
  with one previous line kept when 3 or more fit
- unsynced source: first 5 lines, first at 0.90 Bold, then 0.58 - 0.08·i (min 0.28)
- no lines at all → `CurrentLyricStrip`; nothing found → the unavailable/loading message
- the slab takes `weight(1f)` and `clipToBounds`

Pill row (`AdaptivePlaybackPillRow`, AN:1636-1738 in the skin):

- count 6 when a rotate control exists, else 5; order previous, play, next, favourite, menu, rotate
- gap 2 dp under 290 dp else 4 dp; pill width `((w - gap*(n-1))/n).coerceIn(36, 52)` dp
- height `(pillW * 0.92).coerceIn(38, 48)` dp; capsule `(pillW-6, pillH-9)` in a circle, accent 13 %
- glyph 23 dp (vector) / 22 dp (drawable), 20/19 dp when the pill is under 44 dp; alpha 0.32 when disabled
- press scale 0.84

Stream line (`SleeveNerdStats` → `NerdAndAutomixStats`, PC:413-490):

- text: `codecLabel(mimeType)` · bit depth · sample rate · bitrate · channels, joined with " · "
  (PC:2223-2239), so "Opus · 48.0 kHz · Stereo" when bitrate and depth are not measured
- style `labelSmall` (11 sp) with shadow, colour white/accent at 0.65, centred, one line
- our data: `NowQuality` already carries `codec`, `bitrate`, `sampleRate`, `bitDepth`, `channels`
  (`QualityLabel.kt:225-246`), so no new plumbing is needed

Volume row (`VolumeRow`, PC:696-733):

- `VolumeDown` 20 dp, 10 dp gap, `ThinSlider` (idle 6 dp, active 10 dp), 10 dp gap, `VolumeUp` 20 dp
- no mute button, no output button; the output lives in the dock

Quality badge under it (`PlaybackQualityLabel`, PC:351-406): lossless / Hi-Res / High Quality, reserved
height. We have no lossless path, so the slot stays empty and keeps its height.

Dock (`PlayerActionRow`, PC:743-846) — rendered by the skin at the foot of its column, not by the window:

- `edgeInset = ((w - 44*2 - pillWidth(3)) / 4).coerceAtLeast(0)`, `compactInset` for two segments
- three 44 dp targets: lyrics (start), output (centre), queue (end); 26 dp glyph; lit tile 35 dp,
  7 dp corner, 62 % ink
- the centre glyph swaps to the shuffle/repeat/autoplay capsule when the queue is open
- no output caption in landscape (`NSC:2547`), so no "Ponsel ini" line
- bottom padding: `landscapeFooterBottomPadding(safeHeight)` (LP:108)

Rim (`PosterArtworkSideways` / `posterTimeLabelPosition`, AN:2072-2130, 2301):

- elapsed at the bottom end, remaining at the top end with a leading "-" ("-1:44")
- label style 10 sp sideways, accent at 0.72, 2 dp off the rim
- track alpha 0.59; played stroke `4.2 + 2.8·expand` dp

## 3. Deltas in our tree, with the line that owns each

| # | Ours | Target | File |
|---|---|---|---|
| 1 | lyric slab is a 34 sp / 41 sp ExtraBold one-liner that returns early | 20 sp titleLarge stack, 5 alphas, current maxLines 2, fallback strip | `staged/StagedLandscapeColumn.kt:177-236` |
| 2 | order pills → volume → stream line | pills → stream line → volume → (badge) | `staged/StagedLandscapeColumn.kt:139-161` |
| 3 | stream line = codec · bitrate, `Au.type.caption` 12 sp | codec · depth · rate · bitrate · channels, 11 sp, 0.65 | `staged/StagedLandscapeColumn.kt:154-161`, new helper |
| 4 | volume row has mute + Bluetooth, 24 dp glyphs | VolumeDown/slider/VolumeUp, 20 dp glyphs, 10 dp gaps | `VolumeRow.kt:84-208` (shared: Default keeps its own) |
| 5 | origin = raw album title, `Au.type.caption` 12 sp | "Playing from %s", 11 sp + shadow | `staged/StagedLandscapeColumn.kt:93-133` |
| 6 | padding keys on `short` (height) | keys on `narrow` (width) | `poster/PosterSkinLandscape.kt:140`, `vinyl/VinylLandscape.kt:137-141` |
| 7 | top padding 44 dp for every skin | 44 dp vinyl, 24 dp poster | same two files |
| 8 | status bar hidden in landscape | shown, content starts below it | `AppRoot` landscape gate, `FullPlayer.kt:307-317` |
| 9 | dock drawn by `FullPlayer` with `startInset` = pane width, glyphs 435 px apart | drawn by the skin at the column's foot, `edgeInset` math, 348 px apart | `FullPlayer.kt:351-375`, `StagedDock.kt` |
| 10 | "Ponsel ini" caption under the dock in landscape | none in landscape | `FullPlayer.kt:357`, `StagedDock.kt:87-94` |
| 11 | rim top label = total | remaining with "-" | `poster/PosterCard.kt:176-184` |
| 12 | dock band reserved as `STAGED_DOCK_HEIGHT + nav + 8` | `landscapeFooterBottomPadding(safeHeight)` + nav | `staged/StagedLandscapeColumn.kt:166` |

## 4. Decisions taken (operator approved)

- **Status bar stays visible in landscape** (matches the reference; every block moves down by the inset).
- **The stream line is a data-driven description**, not `QualityLabel`'s codec+bitrate.

## 5. Calls I made, so they can be checked

- **Font stays ours.** The reference draws SF Pro Display; ours is Plus Jakarta Sans (or the operator's
  chosen family). Sizes, weights and positions are matched; glyph widths will therefore differ by a few
  px. Switching the player to the app's Inter option would close most of that gap but changes the app's
  look everywhere the player uses `Au.type`; not doing it unless asked.
- **No lossless badge.** `PlaybackQualityLabel` reserves a line for a badge we cannot produce; the slot
  keeps its height and draws nothing.
- **`NerdStats` is not ported.** Only the description string builder is mirrored over `NowQuality`.
- **The dock keeps three targets** (lyrics, output, queue). The queue-open mode capsule (shuffle,
  repeat, autoplay) is a separate change: it needs a pane model we do not have yet.

## 6. Verification, before any build is called done

1. `tools/landscape_preview.py` (PIL) draws the right column at 867 x 400 dp scaled to 2340 x 1080,
   using the same dp constants as the Kotlin. It prints the band of every element.
2. The printed bands must land within 2 dp of the reference bands in §1: title 151, artist 229,
   origin 279, lyric rows 374/469, pills 585, stream line 717, volume 745, dock 925.
3. `tools/preflight.ps1` clean, one CI build, then the operator's screenshot is measured with the same
   script (`measure2.py`, kept in the temp workspace) and diffed against §1 before the build is called
   finished.
4. Anything that still differs is listed with its px delta, not described as "close enough".

## 7. Out of scope

Dock mode capsule (shuffle/repeat/autoplay), pane model (`Main`/`Lyrics`/`Queue`), swipe between songs,
rim visualizer, canvas/video in the card, per-word lyric emphasis, portrait layout, the Default layout.
