# OpenFold architecture

Current slice: one local project consisting of an ordered, non-destructive timeline
of imported videos. The editor has a header export-quality selector, a fullscreen
preview, a transport row with real undo/redo, and thumbnail video timeline with
reserved audio/text lanes. There is still no export pipeline, captions or overlay
editing, filters, transitions, separate audio editing, cloud, social or AI feature.

## Data flow

```
system photo picker (multiple, ordered selection)
  -> MediaImporter: stream copy into filesDir/media/<assetId>/source.<ext>, probe
  -> MediaLibrary: atomic JSON manifest in filesDir/library/project.json
  -> EditorViewModel: immutable EditorProject state + trim/reorder edits + undo/redo history
  -> TimelinePlayer: one ExoPlayer playlist of clipped MediaItems
  -> Compose editor: header export controls, preview/fullscreen, transport, lane-based timeline
```

## Editing history and undo/redo

`data/EditHistory.kt` is a generic, bounded (100-entry) linear undo/redo stack.
`EditorViewModel` records the immutable project from before each real edit
(trim, reset trim or reorder) and skips no-op edits. A new edit drops the redo
branch. Undo and redo restore a snapshot, resolve the selected clip against it,
and persist it through the same save mutex as every other edit. `canUndo` and
`canRedo` are part of `EditorUiState` and drive the transport buttons.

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
trim clamping and clip moves. Trims are clamped to the source duration and always
keep at least `MIN_CLIP_DURATION_MS` (or the whole source if it is shorter).
Clip IDs, asset references and ranges stay with the clip through reordering.
`TimelineTrack` (`VIDEO`, `AUDIO`, `TEXT`) names the timeline lanes and is the
extension point for future per-track item lists; only video clips exist today
and no audio/text fields are persisted.

`src/test/.../TimelineTest.kt` covers the timeline rules, `EditHistoryTest.kt`
covers history sequencing, branch replacement, bounds and real trim/reorder
edits, and `ExportQualityTest.kt` covers quality filtering; all use JUnit 4
(test-only dependency; the app itself adds no runtime dependency for it).

## Playback

`TimelinePlayer` owns the single ExoPlayer instance (Media3). The project becomes a
playlist of `MediaItem`s, one per clip in timeline order, each with a
`ClippingConfiguration` carrying the clip's source range. Playback crosses clip
boundaries in sequence without modifying the sources. The editor maps ExoPlayer's
current item index and position back to a project playhead in milliseconds. The
player is paused on lifecycle stop and released with the editor.

The preview uses aspect-fit scaling. Its fullscreen button swaps the editor
layout for a preview that fills the available window, with a visible exit
button, hardware Back support, and a translucent play/pause and time pill. It
reuses the same ExoPlayer instance, so playback position and state carry over
when entering and leaving fullscreen. The transport row directly below the
preview in normal mode contains play/pause, undo, redo, current/total time and
the current clip label.

Reading the displayed clip from the playhead is deliberately separate from the
selected clip: selection controls trim handles and the bottom toolbar, while the
playhead controls the preview, title and clip position readout. Tapping a clip
selects it and seeks to its start.

## Timeline UI

The timeline is a fixed, centred playhead over a horizontally scrollable shared
viewport with three lanes: an editable video track and reserved audio and text
lanes. A fixed left rail holds Material icons (`Movie`, `MusicNote`,
`TextFields`) for the lanes. The audio and text lanes are empty, labelled
placeholders for future clips, waveforms and captions; they have no gestures or
model data. All lanes share the video clips' time-to-x mapping so future tracks
align with the same playhead.

When paused, scrolling scrubs the playhead; during playback the row follows
the playhead. Clip pixel widths are proportional to trimmed duration, with a minimum
width so short clips stay selectable. Each clip draws a strip of real frames from
its trimmed source range (decoded off the main thread and kept in a small LRU
cache) and its own border. The selected clip has a lime border and 28 dp trim
handles on both edges. Long-press on the clip interior starts reorder drag; the
handle areas consume horizontal drags for trimming first, so the two gestures do
not share a start zone. The bottom toolbar exposes icon buttons for Reset trim,
Move left, Move right and Add clips (the latter reopens the picker to append more
videos).

When the device photo picker supports ordered selection (verified on Android 15),
the timeline order matches the numbered picker selection. On pickers without
ordered selection, the timeline still provides review/reorder through long-press
drag and Move left/right, but there is no separate pre-import review screen.

## Header controls and export status

The editor header shows the app name, a neutral export-quality selector and a
high-contrast lime Export button. `ExportQuality` offers 720p, 1080p and 4K;
`deviceExportQualities()` checks `MediaCodecList` for an H.264 or HEVC encoder
that supports each size, omits unsupported sizes, and returns an empty list on
failure (which disables the selector). Quality selection is screen UI state
only. No export pipeline or export dependency exists yet: pressing Export opens
an informational dialog stating that export is not available and that nothing
was written. Selecting a quality does not create a file or start background work.

## Dependencies and permissions

Material 3 Compose is the UI toolkit. The editor iconography uses the Compose
BOM-managed `androidx.compose.material:material-icons-extended` artifact added in
this milestone; the project previously had no Material icon set. No export or
media framework was added.

The source `AndroidManifest.xml` declares no permissions. The merged manifest
inherits `ACCESS_NETWORK_STATE` and `WAKE_LOCK` from the existing AndroidX Media3
dependencies; no `INTERNET` permission is declared or merged. Import still uses
the system photo picker without storage permissions.

## UI state

`EditorViewModel` keeps UI state (`EditorUiState`: project, selected clip ID, import
state, save warning, undo/redo availability) separate from files and decoding.
Export quality, fullscreen, export notice, trim preview and playhead position are
screen-local UI state. Disk work and metadata extraction run on `Dispatchers.IO`;
the UI receives immutable state. Edits update state immediately and persist through
a mutex, with a non-blocking warning if a save fails. Media work for thumbnails and
playback stays out of the model layer.
