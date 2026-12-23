# Landscape staged player parity — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax.

**Goal:** Make the POSTER/VINYL landscape right column and rim match ReChord's content, sizes and positions as measured in the spec.

**Architecture:** Two new composables own the two blocks we lack (`StagedLyrics`, `StagedStreamLine`); `StagedLandscapeColumn` reorders its children around them; the two landscape skins pass the reference's padding rules; the dock and the rim are corrected in place. No state-model change, no pane model.

**Tech Stack:** Kotlin, Compose, Coil, existing `Pref`/`NowQuality`; no new dependency.

**Spec:** `docs/superpowers/plans/2026-12-23-landscape-parity.md` (design doc, operator-approved; every number below comes from it or from the ReChord source it cites).

## Global Constraints

- Never run Gradle locally. Compile proof is CI: `.github/workflows/android.yml` → `:app:assemblePreview`.
- `powershell -NoProfile -File tools/preflight.ps1` must print `preflight: clean` before every push.
- One CI build for the whole wave. Fix compile errors in follow-up commits, never one build per fix.
- The Default layout must not change. `VolumeRow` gains a parameter that defaults to today's behaviour; `AppRoot` change is gated on landscape only.
- All numbers come from the spec table or the ReChord line it cites. Invented values are a defect.
- Copy: use the existing `R.string.look_playing_from` (both locales already hold it). No new string unless a task says so.
- Density for all px↔dp work in the verification tool: 2.7 px/dp (2340×1080 screenshot at 867×400 dp).
- Version bump rule (AGENTS.md): this is a visual feature, so `nocturneVersionName` minor and `nocturneVersionCode` move in `app/build.gradle.kts`, and `nocturneBeta` in `gradle.properties`, in Task 9 only.

## Review Focus

1. **A song with no lyrics at all.** The band must not collapse to an invisible slot that hides the transport's position: it must show the unavailable/loading line, and the pills must not jump. (Task 2 test: `StagedLyrics` returns the message row, height from one line.)
2. **A lyric source without timings.** Five lines at the spec's alphas from the top, never a stack keyed off a null index. (Task 2 test: unsynced branch.)
3. **A very long title or artist.** Credits must not push the pills off the column; title is `maxLines 2`, artist `maxLines 1`, both ellipsis. (Task 5 test: 60-character title at 867 dp.)
4. **A song whose quality data is incomplete.** The stream line must drop missing parts and keep the separators tidy, never print "null" or a dangling " · ". (Task 3 test: `codec` only, `codec+rate`, all five.)
5. **A 3-button-navigation phone in landscape.** The dock's reserved band and the column's bottom padding must still clear the taller navigation bar. (Task 6 test: nav inset 48 dp.)

---

### Task 1: Off-device preview of the right column

**Files:**
- Create: `tools/landscape_preview.py`
- Create: `tools/landscape_preview.png` (output, not committed)

**Interfaces:**
- Produces: `column_layout(width_px, height_px, status_inset_px, nav_inset_px) -> list[(name, y0, y1, x0)]` — the band every element occupies, using the dp constants from the spec.

- [ ] **Step 1: Write the tool** with the spec's constants: left pane `0.45/0.50`, column padding `start 14 dp / end 18 dp / top 24 dp`, spacing 2 dp (short), title 24 sp Bold, artist 14 sp, origin 11 sp + shadow, lyrics 20 sp × up to 2 rows, pills 52/38.84 dp with 4 dp gaps, stream line 11 sp, volume row 32 dp, dock band `nav + 48 dp`, status inset at the top.
- [ ] **Step 2: Print the bands** and compare with the spec's measured reference: title 151, artist 229, origin 279, lyric rows 374/469, pills 585, stream 717, volume 745, dock 925 (px, 2340×1080, status inset 27 dp).
- [ ] **Step 3: Adjust the constants, not the tool's shape,** until every band is within 2 dp. Record the final table in the file's docstring.
- [ ] **Step 4: Write `tools/landscape_preview.png`** at 2340×1080 with each element as a grey box on the blurred reference backdrop, so the numbers can be seen, not only read.
- [ ] **Step 5: Commit** `tools/landscape_preview.py` with the measured table in the commit body.

---

### Task 2: The lyric stack

**Files:**
- Create: `app/src/main/kotlin/com/nocturne/music/ui/player/staged/StagedLyrics.kt`
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/staged/StagedLandscapeColumn.kt` (replace `StagedSungLine`)

**Interfaces:**
- Produces: `@Composable internal fun StagedLyrics(player: PlayerConnection, ink: Color, onOpenLyrics: () -> Unit, modifier: Modifier)`
- Consumes: `LyricsRepository.get(graph).state(item, lookUp = true)`, `rememberLyricsTicker(player, lyrics.offsetMs)`, `timeline.mainLines`, `timeline.latestStarted`, `timeline.filledChars`.

- [ ] **Step 1: Write the composable** with these exact values: container `Column(verticalArrangement = spacedBy(10.dp))` inside `Box(Modifier.fillMaxWidth().clickable(no indication){ onOpenLyrics() }.padding(vertical = 2.dp))`; current line `Au.type.title` (20 sp/26 Bold) `alpha 0.96`, `maxLines 2`; following lines `.copy(fontWeight = FontWeight.SemiBold)` at alpha 0.56, 0.40, 0.28; lines before the current one at 0.34, `maxLines 1`; line count by available height `< 92.dp -> 2`, `< 148.dp -> 3`, `< 210.dp -> 4`, else 5, and keep one previous line whenever the count is at least 3.
- [ ] **Step 2: Write the two fallbacks**: unsynced source → first 5 `mainLines`, first at alpha 0.90 Bold, then `0.58f - 0.08f * i` floored at 0.28; no lines at all → `Text(stringResource(R.string.lyrics_not_found), Au.type.caption, ink.copy(alpha = 0.45f))`, one line. `R.string.lyrics_not_found` already exists (both locales).
- [ ] **Step 3: Check Review Focus 1 and 2** by composing the fallbacks: a null `LyricsState.Ready` must still take one line of height, and the unsynced branch must never index a null.
- [ ] **Step 4: Wire it** in `StagedLandscapeColumn`: delete `StagedSungLine` and its call; the `Box(Modifier.fillMaxWidth().weight(1f))` now hosts `StagedLyrics`, `clipToBounds` kept. The column's children end up in this order, and this order is the reference's: credits (title, artist, origin), `StagedLyrics` with `weight(1f)`, the pill row, the stream line (Task 3), the volume row (Task 4).
- [ ] **Step 5: Compile-read** the file for unresolved imports (`LyricsRepository`, `LyricsState`, `rememberLyricsTicker`, `Au`, `stringResource`, `R`), then `preflight.ps1`.
- [ ] **Step 6: Commit** `Give the landscape column the reference's lyric stack`.

---

### Task 3: The stream line

**Files:**
- Create: `app/src/main/kotlin/com/nocturne/music/ui/player/staged/StagedStreamLine.kt`
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/staged/StagedLandscapeColumn.kt`

**Interfaces:**
- Produces: `internal fun streamDescription(q: NowQuality?, sep: Char = '.'): String?` (pure, testable) and `@Composable internal fun StagedStreamLine(player: PlayerConnection, ink: Color, modifier: Modifier = Modifier)`.
- Consumes: `player.nowQuality.collectAsState()`, `NowQuality.codec/bitDepth/sampleRate/bitrate/channels`, `QualityText.kbps`.

- [ ] **Step 1: Write `streamDescription`** as the reference's `describe()`: parts in order codec, `"$depth-bit"`, `"%.1f kHz"` of `sampleRate/1000f` (always one decimal, Locale.ROOT), `"${QualityText.kbps(bps)} kbps"`, then `Mono` (1) / `Stereo` (2) / `"$n ch"`; joined with `" · "`; null when empty. Drop any part whose value is null or not positive. (Review Focus 4.)
- [ ] **Step 2: Write the composable**: `Text(streamDescription(...) ?: return, style = Au.type.label, color = ink.copy(alpha = 0.65f), maxLines = 1, overflow = Ellipsis, textAlign = Center, modifier = modifier.fillMaxWidth())` plus a `Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1f), 4f)` on the style.
- [ ] **Step 3: Wire it** in `StagedLandscapeColumn`: after the pill row, `StagedStreamLine(player, ink.ink, Modifier.fillMaxWidth().padding(vertical = 4.dp))`; delete the `QualityLabel(...)` call and its `duration` variable use (keep `duration` if still used elsewhere — check).
- [ ] **Step 4: Keep the badge slot empty**: no `PlaybackQualityLabel` equivalent; nothing replaces it.
- [ ] **Step 5: Check the four data shapes** from Review Focus 4 by reading the built string for: codec only, codec+rate, all five, and a null `NowQuality` (returns null → line draws nothing but keeps no height).
- [ ] **Step 6: `preflight.ps1`, commit** `Describe the stream the way the reference does`.

---

### Task 4: The minimal volume row

**Files:**
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/VolumeRow.kt`
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/staged/StagedLandscapeColumn.kt`

**Interfaces:**
- Produces: `VolumeRow(player: PlayerConnection, ink: PlayerInk, modifier: Modifier = Modifier, ios: Boolean = false, minimal: Boolean = false)` — unchanged for every existing caller.

- [ ] **Step 1: Add `minimal`**: when true, draw `Icon(VolumeDown, 20.dp, alpha 0.72)` → `10.dp` spacer → slider (`idle 6.dp`, `active 10.dp`, same detents and percent bubble) → `10.dp` spacer → `Icon(VolumeUp, 20.dp, alpha 0.72)`. No mute button, no output button, no `48.dp` row height: height is the slider's own touch target.
- [ ] **Step 2: Leave the current branch untouched** for `minimal = false` (Default player, portrait skins).
- [ ] **Step 3: Wire** `StagedLandscapeColumn` to call `VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion, minimal = true)`.
- [ ] **Step 4: `preflight.ps1`, commit** `Give the landscape column the reference's volume row`.

---

### Task 5: Credits, spacing and the column's own padding

**Files:**
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/staged/StagedLandscapeColumn.kt`
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/poster/PosterSkinLandscape.kt` (padding `start`/`end`/`top`)
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/vinyl/VinylLandscape.kt` (same)

**Interfaces:**
- Consumes: `R.string.look_playing_from`.
- Produces: `StagedLandscapeColumn(... short: Boolean, narrow: Boolean, ...)` — the two new booleans replace the single `short` in the padding decision.

- [ ] **Step 1: Origin line**: replace the raw `origin` `Text` with `Text(stringResource(R.string.look_playing_from, origin), style = Au.type.label, color = ink.ink.copy(alpha = 0.72f), maxLines = 1, overflow = Ellipsis)` plus the same shadow as the stream line. `origin` stays `queueTitle ?: albumTitle`, and the line is skipped only when both are blank. Reference strings: radio/played-by variants are not in this app; the album/queue form is the one we have.
- [ ] **Step 2: Artist line**: `Au.type.small.copy(fontWeight = FontWeight.Normal)` at `ink.ink.copy(alpha = 0.74f)`.
- [ ] **Step 3: Title line**: keep `Au.type.playerHeadline` (24 sp Bold — equals the reference's `headlineSmall` 24 sp Bold), `maxLines 2` (Review Focus 3), ellipsis, colour `ink.ink`.
- [ ] **Step 4: Skin padding**: in both landscape skins compute `val narrow = maxWidth < 680.dp` and pass `narrow` to the column; the column no longer uses `short` for padding. `PosterSkinLandscape` then pads `start 14/8, end 18/10, top 24 dp`; `VinylLandscape` pads `top 44 dp`. Both keep `short` only for the 2/4 dp spacing.
- [ ] **Step 5: Spacing**: `Arrangement.spacedBy(if (short) 2.dp else 4.dp)` between credits, lyrics, pills, stream line and volume — the same value the reference uses for `controlsSpacing`.
- [ ] **Step 6: `preflight.ps1`, commit** `Key the landscape column's padding on width, and label the origin`.

---

### Task 6: The dock at the column's foot

**Files:**
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/StagedDock.kt`
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/FullPlayer.kt` (landscape call site only)
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/staged/StagedLandscapeColumn.kt` (reserved band)

**Interfaces:**
- Produces: `StagedDock(..., startInset: Dp = 0.dp, showCaption: Boolean = true)`; `internal val STAGED_DOCK_BAND = 48.dp` (glyph row only; the caption adds its own line when shown).
- Consumes: the reference's `edgeInset = ((w - 44.dp*2 - 194.dp) / 4).coerceAtLeast(0.dp)`.

- [ ] **Step 1: Rewrite the row's placement**: `BoxWithConstraints` measures the row's own width (which, in landscape, is the column's width because `startInset` is the pane width), then draws the three glyphs with `edgeInset` from that width — `Start`, `Center`, `End` inside `padding(horizontal = edgeInset)` — instead of the current full-width `CenterStart/Center/CenterEnd`.
- [ ] **Step 2: Add `showCaption`**: false in landscape, so "Ponsel ini" is not drawn; the band's height then excludes the caption line.
- [ ] **Step 3: Set the band**: `STAGED_DOCK_BAND = 48.dp` + `WindowInsets.navigationBars` bottom; the column reserves `bottomInset + STAGED_DOCK_BAND + ((safeHeight < 440.dp) ? 8.dp : 20.dp)` — the reference's `landscapeFooterBottomPadding`.
- [ ] **Step 4: Pass `startInset` from `maxWidth`**, not `config.screenWidthDp`: `with(density) { maxWidth * (if (maxWidth < 680.dp) 0.45f else 0.50f) }` computed inside the same `BoxWithConstraints` that lays the skins out, so it cannot drift.
- [ ] **Step 5: Check Review Focus 5**: with a 48 dp navigation inset the glyph row and the caption must not be clipped or pushed into the volume row.
- [ ] **Step 6: `preflight.ps1`, commit** `Sit the dock at the column's foot with the reference's edge inset`.

---

### Task 7: The rim's top label is what is left

**Files:**
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/poster/PosterCard.kt`

**Interfaces:**
- No signature change. `sideways = true` gains the remaining label.

- [ ] **Step 1: Replace the top label** in the `sideways` branch: `val left = (durationMs - (durationMs * progress).toLong()).coerceAtLeast(0L)` and draw `"-" + formatTime(left)` at the rim's far end, `2 dp` off it, same `timeStyle` and `timeColor`.
- [ ] **Step 2: Leave portrait untouched**: its top-right label stays the total (`endLabel`).
- [ ] **Step 3: `preflight.ps1`, commit** `Label the rim's far end with the time left, as the reference does`.

---

### Task 8: The status bar in landscape

**Files:**
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/AppRoot.kt` (`LandscapeStatusBar` call site)
- Modify: `app/src/main/kotlin/com/nocturne/music/ui/player/FullPlayer.kt` (`SheetEffects`, the landscape comment at :548)

**Interfaces:**
- Produces: the status bar stays visible in landscape; the player's content is padded by `WindowInsets.statusBars` where it already pads by `navigationBars`.

- [ ] **Step 1:** Remove the app-wide landscape hide (`AppRoot.kt:223`) and keep the effect available for the Default player's own "hide the status bar" setting; delete the stale comment at `FullPlayer.kt:548-550` that says landscape hides it.
- [ ] **Step 2:** In both landscape skins, pad the column's top by `statusBars` inset plus the reference's `24 dp` (poster) / `44 dp` (vinyl); the picture keeps running under the status bar.
- [ ] **Step 3:** Check that the Default landscape player still looks right with the bar visible; if it does not, keep `LandscapeStatusBar` but call it as `LandscapeStatusBar(activity, landscape && !fullPlayerOpen)` — the sheet's own `progress` is available in `AppRoot`.
- [ ] **Step 4: `preflight.ps1`, commit** `Show the status bar in landscape, as the reference player does`.

---

### Task 9: Verification and the build

**Files:**
- Modify: `app/build.gradle.kts` (`nocturneVersionName` minor, `nocturneVersionCode`)
- Modify: `gradle.properties` (`nocturneBeta`)
- Modify: `app/licenses/components.json` (no change expected — no new ported file; check that the two new files are covered by the existing `rechord-skins` component's `code` list and add them if the list is exhaustive)
- Append: `status.md`

- [ ] **Step 1:** Run `python tools/landscape_preview.py` and confirm every band is still within 2 dp of the spec table after the Kotlin changes (the tool is the mirror; if they disagree, one of them is wrong).
- [ ] **Step 2:** `powershell -NoProfile -File tools/preflight.ps1` → `preflight: clean`.
- [ ] **Step 3:** Bump versions per AGENTS.md.
- [ ] **Step 4:** One commit, one push to `main`, wait for CI with the background loop; fix compile errors in follow-up commits.
- [ ] **Step 5:** Download the artifact, report size, SHA-256 and the certificate fingerprint.
- [ ] **Step 6:** Ask the operator for one landscape screenshot of the POSTER layout; measure it with the same tool and report the remaining px deltas per element — not a verdict of "close".
