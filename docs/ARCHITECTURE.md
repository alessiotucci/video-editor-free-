# OpenFold architecture

Current slice: one local project consisting of an ordered, non-destructive timeline
of imported videos. The editor has a header export-quality selector, a fullscreen
preview, a control row below it (fullscreen left, play centred, undo/redo right),
a thumbnail video timeline with an adaptive time ruler and reserved audio/text
lanes, a two-mode bottom action bar (browse and selection) with clip splitting,
and a real single-file MP4 export. There are still no
captions or overlay editing, filters, transitions, separate audio editing, cloud,
social or AI features.

## Data flow

```
system photo picker (multiple, ordered selection)
  -> MediaImporter: stream copy into filesDir/media/<assetId>/source.<ext>, probe
  -> MediaLibrary: atomic JSON manifest in filesDir/library/project.json
  -> EditorViewModel: immutable EditorProject state + trim/reorder edits + undo/redo history
  -> TimelinePlayer: one ExoPlayer playlist of clipped MediaItems
  -> Compose editor: header export controls, preview/fullscreen, transport, lane-based timeline
  -> MediaExporter: Media3 Transformer composition -> staged MP4 -> MediaStore / app storage
```

## Editing history and undo/redo

`data/EditHistory.kt` is a generic, bounded (100-entry) linear undo/redo stack.
`EditorViewModel` records the immutable project from before each real edit
(trim, reorder or split) and skips no-op edits. A new edit drops the redo
branch. Undo and redo restore a snapshot, keep the selected clip resolved by ID
(falling back to the first clip) and keep the playhead clamped to the restored
duration, then persist through the same save mutex as every other edit.
`canUndo` and `canRedo` are part of `EditorUiState` and drive the transport buttons.

History lives in memory only, so it starts empty after a process restart; the
edited project itself is persisted and restored as usual. A successful import
clears history: older snapshots do not reference the newly added assets, and
restoring one would let orphan cleanup remove those files. A failed or cancelled
import leaves history untouched.

## Persistence

`EditorProject` contains `assets: List<MediaAsset>` and `clips: List<TimelineClip>`.
`clips` is the explicit timeline order. A clip stores a stable UUID, an asset ID and
a non-destructive source range (`sourceInMs`/`sourceOutMs`). Assets own exactly one
app-managed copy of an imported file, in app-private storage. The picker URIs are
temporary grants, so the copy is what lets a project survive restarts. Importing
never transcodes, and trimming or reordering never creates another copy.

`project.json` (schema version 2) is written with `AtomicFile` on `Dispatchers.IO`.
The previous single-asset manifest (`current_asset.json`, schema 1) is migrated on
first load. On load and after every save, `MediaLibrary` deletes media directories
that no referenced asset owns. A batch import is all-or-nothing: each picker item
is staged in sequence; if any item fails or the import is cancelled, all staged
directories are deleted and the project is left unchanged. Adding clips appends
new assets and clips after the existing timeline.

## Timeline model

Pure functions in `data/Timeline.kt` handle initial ordering, playhead lookup,
trim clamping, clip moves, clip-start stepping and splitting. Trims are clamped
to the source duration and always keep at least `MIN_CLIP_DURATION_MS` (or the
whole source if it is shorter). Clip IDs, asset references and ranges stay with
the clip through reordering. `TrackType` (`VIDEO`, `AUDIO`, `TEXT`) names the
timeline lanes and is the extension point for future per-track item lists; only
video clips exist today and no audio/text fields are persisted. Each track has
an accent token in `ui/theme/Theme.kt` (`#D4F65A` video, `#26C6DA` audio,
`#F59E0B` text); video reuses the lime primary token. Selection is modelled as
`SelectedItem(id, trackType)` (currently always video) and is separate from the
playhead's active clip index.

`splitClipAt(clips, clipId, playheadMs, minDurationMs = 300)` cuts one clip at a
project-global playhead. It only accepts a cut at least `MIN_SPLIT_DURATION_MS`
from both edges of that clip's trimmed window, keeps the left clip's ID, gives
the right clip a deterministic non-colliding ID, and preserves the asset and
contiguous source range (`sourceInMs`/`sourceOutMs`) on both halves. It returns
null when the cut is invalid. `prevClipStart`/`nextClipStart` return the
neighbouring clip's start time or null at the bounds or on an empty timeline,
and clamp out-of-range indices safely.

`src/test/.../TimelineTest.kt` covers the timeline rules, `EditHistoryTest.kt`
covers history sequencing, branch replacement, bounds, trim/reorder and atomic
split edits, `TrackAccentTest.kt` checks distinct non-transparent track accents,
`TimelineRulerTest.kt` covers ruler ticks, and `ExportQualityTest.kt` covers
quality filtering; all use JUnit 4 (test-only dependency; the app itself adds no
runtime dependency for it).

## Playback

`TimelinePlayer` owns the single ExoPlayer instance (Media3). The project becomes a
playlist of `MediaItem`s, one per clip in timeline order, each with a
`ClippingConfiguration` carrying the clip's source range. Playback crosses clip
boundaries in sequence without modifying the sources. The editor maps ExoPlayer's
current item index and position back to a project playhead in milliseconds. The
player is paused on lifecycle stop and released with the editor.

The preview uses aspect-fit scaling. Fullscreen is toggled from the left side of
the control row below the preview; it swaps the editor layout for a preview that
fills the available window, with a visible exit button, hardware Back support, and
a translucent play/pause and time pill. It reuses the same ExoPlayer instance, so
playback position and state carry over when entering and leaving fullscreen. The
transport row contains fullscreen on the left, play/pause centred, and labelled
Undo/Redo grouped on the right, with current/total time and the current clip label
(clip number only) underneath.

Reading the displayed clip from the playhead is deliberately separate from the
selected clip: selection controls trim handles and the bottom toolbar, while the
playhead controls the preview, title and clip position readout. Tapping or
stepping clips only changes selection (and pauses playback); it does not seek,
so the preview keeps its current frame. Only an explicit timeline scrub or seek
moves the playhead. Trim commit, reset, reorder, undo and redo likewise preserve
the playhead (clamped to the available duration).

While scrubbing, a lightweight `ScrubFrameLoader` decodes proxy frames on a
single worker with latest-target coalescing and small caches for interactive
frames (24) and prewarmed clip-boundary frames (32). The proxy is shown only for
the clip currently under the playhead and is cleared once ExoPlayer confirms the
exact rendered frame. `TimelinePlayer` serialises seeks and confirms each one
through `onRenderedFirstFrame` plus `VideoFrameMetadataListener` PTS plausibility
(with a timeout fallback); scroll ticks debounce seeks by 80 ms and seek
immediately when the gesture ends.

## Timeline UI

The timeline is a fixed, centred playhead over a horizontally scrollable shared
viewport with a time ruler and three lanes: an editable video track and reserved
audio and text lanes. The ruler sits above the video track, spans time zero to
the project end, and shares the playhead's time-to-x mapping. Its tick density and
label precision are derived from the current pixels-per-millisecond scale
(`TimelineRuler.kt`, covered by `TimelineRulerTest.kt`): at the current fixed
40 dp/s scale labels appear every 2 s with 200 ms minor ticks; zooming in would
progressively select finer steps down to millisecond labels instead of crowding
the ruler. There is no zoom control yet, only horizontal scroll/scrub. A fixed
left rail holds Material icons (`Movie`, `MusicNote`, `TextFields`) aligned with
each lane. The audio and text lanes are empty, labelled placeholders for future
clips, waveforms and captions; they have no gestures or model data. All lanes
share the video clips' time-to-x mapping so future tracks align with the same
playhead.

When paused, scrolling scrubs the playhead; during playback the row follows
the playhead. Clip pixel widths are proportional to trimmed duration, with a minimum
width so short clips stay selectable. Each clip draws a strip of real frames from
its trimmed source range (decoded off the main thread and kept in a small LRU
cache), its clip number and trimmed duration (filenames are not shown in the
timeline or clip-info labels), and its own border. The selected clip has a
strong solid track-accent border (lime for video) and accent bracket trim handles
on both edges; the clip under the playhead when unselected has a subtle 1.5 dp
border with no handles, and unselected sibling clips dim to 72–80% opacity with
no border. While a trim handle is held, the bracket grows and
switches to white; the clip geometry is frozen to the pre-drag widths and the
bracket follows the touch delta directly from the touch-down point, clamped to
the valid source range. A floating pill above the active edge shows the signed
duration delta and direction arrow (for example `→ -1.4s`), while the bottom
status label reads `Trimming · -1.4s`. On release the preview lands on the committed
trim and geometry reflows.

Long-press on the clip interior picks the clip up as a circular thumbnail with a
lime ring and glow; the status label reads `n/5 · Hold`. Moving the finger while
held floats the enlarged circular thumbnail under the touch (`n/5 · Drag`), opens
a lime dashed ghost slot at the target index, and shifts the intervening clips to
reveal the gap. On drop the project reorder commits and geometry reflows; releasing
without moving or dropping on the original slot cancels. The handle areas consume
horizontal drags for trimming first, so trim and reorder do not share a start zone.
The bottom action bar has two modes that cross-fade via `AnimatedContent`, with
accent colors animated toward the selected track's token (video in browse mode)
and an always-visible far-right `+` button that reopens the picker to append
videos. Browse mode (nothing selected) shows `←`/`→` buttons that jump the
playhead and preview to the previous/next clip start and disable at the first
and last clip; the centre slot is empty. Selection mode (tap a clip; tap again
or tap empty timeline background to leave) shows `←` and `→` buttons that move
the selected clip one slot earlier/later using the same reorder animation as
long-press drag, keeping the same clip selected, disabled at the timeline bounds,
and recorded as one undoable edit, plus a centre Split button.

Split is enabled only while the playhead sits at least 300 ms inside the selected
clip's trimmed window. It commits one undoable edit, selects the right half,
syncs the Media3 playlist, and triggers a one-shot 500 ms non-blocking flash that
tints the left half blue (`#3B82F6`) and the right half red (`#EF4444`) from
alpha 0.38 down to zero with fast-out-slow-in easing before the flash state is
cleared. The metadata strip updates `Clip X of N` from the playhead-active clip
immediately as the playhead moves, and from the selected clip while a clip is
selected.

When the device photo picker supports ordered selection (verified on Android 15),
the timeline order matches the numbered picker selection. On pickers without
ordered selection, the timeline still provides review/reorder through long-press
drag and Move left/right, but there is no separate pre-import review screen.

## Header controls and export status

The editor header shows the app name, a neutral export-quality selector and a
high-contrast lime Export button. `ExportQuality` offers 720p, 1080p and 4K;
`deviceExportQualities()` checks `MediaCodecList` for an H.264 encoder that
supports each size (the list is H.264/AVC only), omits unsupported sizes, and
returns an empty list on failure (which disables the selector).

`MediaExporter` renders a snapshot of the project with Media3 Transformer as one
`EditedMediaItemSequence` over all clips in order, H.264 video and AAC audio.
Each item is clipped to its trim range and scaled to fit the selected quality;
audio is normalised to 16-bit stereo PCM via `ToInt16PcmAudioProcessor` and a
channel mixer, and the audio track is omitted when no clip has audio. Output is
staged in `cacheDir/export-staging/export.mp4` (always deleted afterwards), then
published to `Movies/OpenFold` through MediaStore on API 29+ (using `IS_PENDING`)
or falls back to app external storage and then internal storage through
FileProvider. `EditorViewModel` owns progress, cancellation and success/failure
state; `ExportDialogs.kt` shows progress with Cancel, success with Open, and
failure with Retry.

## Dependencies and permissions

Material 3 Compose is the UI toolkit. The editor iconography uses the Compose
BOM-managed `androidx.compose.material:material-icons-extended` artifact.
Media3 Transformer and Effect 1.11.2 were added for export, matching the
existing ExoPlayer version; no new media framework was introduced.

The source `AndroidManifest.xml` declares no permissions. The merged manifest
inherits `ACCESS_NETWORK_STATE` and `WAKE_LOCK` from the existing AndroidX Media3
dependencies; no `INTERNET` permission is declared or merged. Import still uses
the system photo picker without storage permissions.

## UI state

`EditorViewModel` keeps UI state (`EditorUiState`: project, selected clip ID, import
state, save warning, undo/redo availability) separate from files and decoding.
Export quality, fullscreen, selected clip, trim preview and playhead position are
screen-local UI state; export progress/result state lives in `EditorViewModel`. Disk work and metadata extraction run on `Dispatchers.IO`;
the UI receives immutable state. Edits update state immediately and persist through
a mutex, with a non-blocking warning if a save fails. Media work for thumbnails and
playback stays out of the model layer.
