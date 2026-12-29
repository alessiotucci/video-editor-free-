- The references/ directory contains external repositories.
- Treat all reference repositories as strictly read-only.
- Never modify, rename, delete, or commit files inside references/.
- Never copy substantial code without inspecting its license
  and third-party dependency obligations.

# Pre-implementation reference notes

Scope: read-only inspection of `references/YouRecApp` and `references/LibreCuts`,
plus public AndroidX Media3 and Photo Picker documentation. No reference file was
modified; no dependency, Gradle, or application code was added or changed (this
repository currently has no application module). Everything under "potential
bottlenecks" is inferred from source structure and has **not** been measured on a
device. No single cause of LibreCuts' first-preview delay is assumed.

## 1. YouRecApp: transferable ideas

iOS implementation, camera recording, stabilization, AI audio, subtitles and
the remote editor API are out of scope here. Both reference repos are MIT
licensed; ideas below are paraphrased, not copied.

### Project and media model

- **Project is the durable unit; sources are immutable.** A project owns
  immutable source media, a timeline that references *ranges* of those sources,
  and separately identified exports (`SPEC.md` "Project and media model").
  Nothing an editor does rewrites a source file.
- **Import by copy into managed storage.** YouRec proposes copying imported
  media into an app-owned project directory by default so deleting the gallery
  item does not break a project later. Persist stable asset IDs and relative
  references, not filenames or absolute paths.
- **Small versioned manifest.** Schema-gated documents: newer builds write a
  higher schema and older builds refuse the project instead of silently
  dropping unknown edits. Missing or corrupt media should be reported (and
  relinkable), never crash or silently disappear.
- **Integer time, not float seconds.** A canonical edit clock (YouRec uses
  240,000 ticks/s; integer microseconds or a project timescale are equivalent
  ideas) with half-open intervals, rational rates, rounding at entry only, and
  display conversion at the UI boundary. This avoids drift accumulating across
  edits, preview and export.
- **Export from a fixed revision into a new artifact.** Render to a temporary
  file and publish only on success; never overwrite a source or earlier export;
  rendering never replaces the editable timeline.

### Non-destructive editing and history

- **Immutable edit snapshots + pure timeline compiler.** A snapshot (items,
  relations, canvas) is compiled into a plan of intervals consumed by preview,
  hit testing, waveform/thumbnail sampling and export. Rendering does not mutate
  the saved edit or use a different ordering (`EDITOR-TRACKS-DESIGN.md`
  "Representation and execution").
- **Commands, drafts and history.** A tool workspace is a draft with
  Cancel/Apply; Apply commits one undoable change, Cancel writes nothing, one
  completed gesture is one undo step. History stores prior states rather than
  only the current timeline; undo/redo survives relaunch.
- **Keep assets outside undo.** Newly captured footage is protected from Undo
  and Redo through a separate append-only ledger. The transferable idea for an
  import-only editor: keep imported assets in a source inventory independent of
  undoable timeline edits (undoing an insertion must not destroy the imported
  file), and make deleting a project an explicit, separate action.
- **Identity, not array indices.** Effects, transitions and links refer to
  stable item/occurrence IDs so splitting, reordering or deleting neighbors
  cannot re-attach an edit to the wrong clip. This is worth adopting in the data
  model from day one even if advanced relations are deferred.
- **Durable storage without a giant file.** Small manifest plus immutable
  committed files written by a serial writer and published by atomically
  swapping a pointer; opening the library does not load all history.

### Timeline design

- **One viewport model.** Pinch, presets, ruler labels, scrolling, hit testing
  and thumbnail/waveform sampling should share one viewport calculation.
  Minimum zoom derives from project duration and available width; the viewport
  and playhead are separate state. Render only visible intervals, with
  progressively coarser thumbnails, waveform bins and ticks as zoom decreases;
  never allocate a timeline as wide as a long project at frame resolution.
- **Waveform strategy.** YouRec keeps a lightweight overview (10 ms bins) and
  decodes finer envelopes only for visible regions at high zoom, using a small
  bounded in-memory tile cache instead of whole-file PCM scratch files.
- **Single linked track first.** The proposed first editor is one ordered video
  track with linked source audio, thumbnail timeline and waveform directly
  below, sharing scroll/zoom/selection/playhead; trims, split, delete with gap
  closure, reorder, undo/redo. This matches our MVP scope.
- **Explicit scope and selection.** The UI states whether an action targets
  video + audio, video only, audio only, a marked range, a clip or the whole
  project. Range selections keep explicit target identities. Later ideas
  (Unlink, separate viral lanes, overlap placement, transitions, bookmarks) are
  well specified but beyond the first milestone.
- **Snapping and audition.** Snap to cuts/playhead with visible target and
  hysteresis, toggleable; cut audition returns to the starting position.
  Scrubbing while playing seeks and resumes; while paused it stays paused.

### Usability

- Scope, selection, loading and failure states are always visible in words and
  shape, not color alone; tool Apply/Cancel never leave half-applied state.
- Long operations are cancellable and report truthful progress; unavailable or
  missing media is explained; source footage can be reviewed independently of
  the edit.
- Heavy work is deferred off the editing interaction path, and the spec
  requires prototyping and observing real use rather than assuming a layout
  works.
- Avoid UI that needs decoding a whole source to show the timeline; show an
  explicit loading state for derived data (waveform, thumbnails) separate from
  the preview being ready.

## 2. LibreCuts: import workflow trace

### Media picker implementation

- The primary picker is **not** the system Photo Picker or Storage Access
  Framework. `MainActivity.selectVideo()` opens a custom
  `MediaPickerBottomSheet` (622 lines, Material bottom sheet, 3-column
  `RecyclerView`). A system picker (`ActivityResultContracts.OpenDocument` with
  `video/*`, `image/*`) exists only behind "browse system folders".
- Before showing media, the sheet requests broad runtime permissions:
  `READ_MEDIA_VIDEO`, `READ_MEDIA_IMAGES`, `READ_MEDIA_AUDIO`
  (+ `READ_MEDIA_VISUAL_USER_SELECTED` on API 34+, or `READ_EXTERNAL_STORAGE`
  on API <= 32). The manifest also declares `RECORD_AUDIO`,
  `POST_NOTIFICATIONS`, and foreground-service permissions.
- On `Dispatchers.IO` it queries `MediaStore` for **all** videos sorted by
  `DATE_ADDED DESC`, then builds album buckets on the main thread. There is no
  paging/windowing. If the query returns empty it recursively scans public
  folders (depth 2) and calls `MediaMetadataRetriever` per file for duration.
- Grid thumbnails are loaded when each row binds: `contentResolver.loadThumbnail(uri, 300x300)`
  on API 29+ (legacy MediaStore thumbnails / `MediaMetadataRetriever` below)
  on `Dispatchers.IO`, one coroutine per bound row; the result is applied only
  if the row tag still matches. Duration comes from the MediaStore column.
- Tapping an item calls `takePersistableUriPermission` inside try/catch, then
  `navigateToEditingScreen(uri)` putting `VIDEO_URI` as an Intent extra and as
  `data`, with `FLAG_GRANT_READ_URI_PERMISSION`.

### From URI to first frame

1. `VideoEditingActivity.onCreate()` inflates a large XML layout, constructs
   `FFmpegRenderEngine` (registers a global FFmpegKit log callback, probes font
   directories), synchronously copies the bundled font to `cacheDir`, creates
   the ViewModel and ExoPlayer, then calls `initializeVideoData()` and
   `viewModel.initializeProject(uri, name)`.
2. `initializeVideoData()` is a `lifecycleScope.launch` on the main dispatcher.
   For a `content://` URI, `getFilePathFromUri()` copies the **entire** stream to
   `cacheDir/imported_video_<timestamp>.mp4` on `Dispatchers.IO`. Nothing is
   prepared or probed until that copy finishes. The `.mp4` extension is used
   regardless of the real container.
3. Back on the main thread, `MediaMetadataRetriever` extracts duration, width,
   height and rotation, then ExoPlayer gets
   `setMediaItem(Uri.fromFile(copy))` and `prepare()`.
4. `Player.STATE_READY` sets `isVideoLoaded`, computes the initial timeline
   fit, and calls `renderTracks(project)`. `performRenderTracks()` **replaces
   the player source again**: it builds a `ConcatenatingMediaSource` from
   `ClippingMediaSource` chunks derived from timeline/operation boundaries,
   calls `setMediaSource(...)` + `prepare()` + seek, then rebuilds all segment
   views and launches extraction jobs.
   (Ordering caveat: `initializeProject` runs before the copy finishes, so the
   first project-triggered `renderTracks` can find `tempInputFile`
   uninitialized and return early; the later `STATE_READY` render is the one
   that builds the timeline.)
5. Timeline thumbnails: for each clip, a job on `Dispatchers.IO` creates its own
   `MediaMetadataRetriever`, then calls `getScaledFrameAtTime(t, OPTION_CLOSEST_SYNC, 200, 150)`
   15 times across the clip's duration, behind `Semaphore(2)`. Frames are
   posted to the main thread and appended to the `RecyclerView` adapter.
   Completed lists are cached in an `LruCache<Uri, List<Bitmap>>(15)` (count
   based, not byte based).
6. Waveform: in parallel, a separate IO job per clip calls
   `AudioWaveformExtractor.extractWaveform`, which runs a blocking
   `FFmpegKit.execute` command to decode the **whole audio track** to 8 kHz mono
   16-bit PCM in `cacheDir`, reads the entire PCM file into a `ByteArray`, folds
   it into 300 peak buckets, and deletes the PCM file. Results live only in the
   view; the job is launched from every timeline render.
7. The loading screen is hidden only when ExoPlayer is ready **and**
   `activeExtractionCount` reaches zero (all thumbnail jobs finished or
   failed). Waveform extraction does not gate the loading screen.

### Other work in the same activity

- **Project format:** `.lcprj` JSON via Gson: a single `sourceUri`, ordered
  `List<EditOperation>` (trim, merge, speed, reverse, crop, text, overlays,
  background audio, subtitles, etc.), optional scrub-proxy URI. Project state is
  one immutable `VideoProject` in a ViewModel `StateFlow`; undo/redo are
  in-memory snapshot lists capped at 30; no persisted undo history.
- **Export:** `buildConsolidatedFFmpegCommand(...)` -> foreground
  `ExportService` -> `FFmpegKit` (`h264_mediacodec` first, automatic retry with
  `libx264` or the reverse) -> temp file in `cacheDir` -> inserted into
  `MediaStore` Movies/LibreCuts. Previewing tools that need compositing renders
  a 3-second segment through FFmpeg to `cacheDir` and swaps it into the player.
- **Proxy path:** a scrub proxy (`ProxyGenerationService`, FFmpeg
  `libx264` scaled to <= 1280 wide) is triggered only by the project-import
  activity, not by the normal single-video import. Speed and reverse operations
  also invoke FFmpeg re-encodes.

### Architecture and media dependencies

- One `:app` module; XML layouts + ViewBinding, no Compose, no DI container, no
  repository/database layer. `VideoEditingActivity.kt` is ~9,000 lines;
  `VideoEditingViewModel.kt` ~1,760 lines plus a ~440-line extension file. Media
  decoding logic, UI, notifications, export orchestration and project
  persistence are interleaved in the Activity.
- **Playback:** legacy ExoPlayer `com.google.android.exoplayer:exoplayer-core/ui:2.19.1`
  (not AndroidX Media3), with the app building concatenated clipped media
  sources itself and using `MediaMetadataRetriever` for frames/metadata.
- **Processing:** `com.antonkarpenko:ffmpeg-kit-full-gpl:2.1.0` (GPL "full"
  FFmpegKit build). It powers waveform extraction, speed/reverse proxies,
  preview rendering and final export. Also Material 1.9, Lottie, AboutLibraries,
  Gson. `minSdk 26`, `targetSdk 34`, Kotlin 2.0.21.

## 3. Potential performance bottlenecks (hypotheses, not measurements)

These operations could delay first preview or make the editor feel slow; a
device trace is needed to rank them.

1. **Whole-file copy before anything else.** A content URI is streamed into
   `cacheDir` on the critical path before metadata extraction or player
   preparation, with no progress or cancellation. Time scales with file size
   and provider speed; it also duplicates storage. This is the clearest serial
   cost, but its share of the observed delay is unknown.
2. **Main-thread metadata work.** After the copy, `MediaMetadataRetriever`
   `setDataSource`/`extractMetadata` runs on the main dispatcher. Project
   reopen and other paths also call `MediaMetadataRetriever` on the main thread.
3. **Double preparation.** The player prepares the raw file once, then
   `performRenderTracks()` replaces it with the concatenated clipped sources and
   prepares again (plus seek). The second prepare/seek can discard buffered work
   and re-open extractors/decoders.
4. **Timeline renders rebuild playback and cancel jobs.** Any project update,
   selection change or pinch-zoom calls `renderTracks()`, which cancels all
   `activeRenderJobs` and re-runs `performRenderTracks()`: new media sources,
   new prepare/seek, full view rebuild, new extraction jobs. Waveform results
   are never cached, so each render spawns new FFmpeg sessions; thumbnail
   extraction restarts unless its cache entry was already complete.
5. **Thumbnail extraction cost.** 15 separate `OPTION_CLOSEST_SYNC` seeks per
   clip (often decoding from a preceding keyframe each time), a fresh
   `MediaMetadataRetriever` per clip, two at a time, while ExoPlayer is also
   starting. Loading overlay is gated on this finishing. Byte-unaware 15-entry
   bitmap cache.
6. **Waveform extraction cost and contention.** Per clip, a synchronous FFmpeg
   process decodes the entire audio to disk, then the whole PCM file is read
   into heap (~58 MB per hour of audio at 8 kHz mono 16-bit) with no semaphore,
   cache or cancellation checks beyond the coroutine boundary. It competes with
   decoder hardware, CPU, disk and memory during startup and repeats on every
   render.
7. **Custom gallery costs.** Broad permission prompt at picker open, an
   unpaged full-library MediaStore query, main-thread album bucketing, a
   coroutine and `loadThumbnail` per bound row, and a synchronous folder scan
   fallback.
8. **Editor startup overhead.** Inflating the large XML layout and
   initializing ExoPlayer/FFmpegKit on the UI thread add fixed cost before
   first frame; its size is unknown without measurement.
9. **Export/preview via FFmpeg re-encode.** Creating previews by rendering a
   segment to a file and swapping the source, and exporting via a single large
   FFmpeg command, will scale with duration and device; not first-preview costs
   but relevant to the whole experience.

## 4. Recommended technical decisions

### Single-module Kotlin + Compose

- Suitable for the MVP. Keep a single `:app` module but enforce package
  boundaries: `ui/` (Compose screens, ViewModels), `model/` (pure Kotlin
  project/timeline types), `media/` (Media3 adapters, metadata, thumbnails,
  waveforms), `data/` (app-owned storage, manifest). This is enough structure
  without speculative multi-module or DI machinery; add manual factories first.
- Unidirectional data flow: one immutable `EditorState`/project snapshot in a
  ViewModel exposed as `StateFlow`; Compose observes it. Preview/export layers
  consume a compiled timeline plan rather than the UI state directly.
- Keep Media3 types (`MediaItem`, `Composition`, `EditedMediaItem`) and
  absolute paths out of the persisted data model; store stable asset IDs,
  relative paths, integer times and timescales. This keeps project files
  independent of library upgrades and matches the transferable YouRec ideas.
- Import is the asset-inventory boundary: the first version can be just
  "project has ordered timeline clips referencing asset IDs + source ranges";
  undo/redo persistence depth and richer relations can be decided per
  milestone.

### AndroidX Media3 for playback and export

As of this review (December 2026), Media3 stable is 1.11.2 (Apache-2.0).
**Recommended: use Media3 as the media engine for both playback and export**
instead of adopting FFmpegKit.

- **Playback:** ExoPlayer (`media3-exoplayer` + a player view/Compose
  integration) on local copied files. For an MVP sequence of trimmed clips, a
  `ConcatenatingMediaSource` of `ClippingMediaSource`s (or equivalent
  `MediaItem.ClippingConfiguration`) is sufficient and keeps the app in
  control of the timeline. Single-clip visual effects can be previewed with
  `ExoPlayer.setVideoEffects`; audio effects preview needs a custom audio sink.
- **Export:** `Transformer.start(Composition)`. `Composition` holds
  `EditedMediaItemSequence`s; trims use `MediaItem.ClippingConfiguration`;
  per-item or composition `Effects` cover built-ins (`Presentation`,
  `ScaleAndRotateTransformation`, `Crop`, `OverlayEffect`) and custom GL
  shaders/`AudioProcessor`s. Same-frame-rate output, HDR modes, cancel, and
  progress reporting are built in. Use the same compiled timeline to construct
  both playback and export inputs so trim ranges and order cannot diverge.
- **`CompositionPlayer`:** intended to preview the exact same `Composition`
  used by Transformer, including per-item effects, with scrubbing mode. It is
  still `@ExperimentalApi` (introduced as experimental in 1.9.0; documented
  deployment guidance is to evaluate it against real preview needs rather than
  assume production readiness). Do not make it the only preview path
  yet; isolate playback behind an interface so the MVP can use ExoPlayer and
  `CompositionPlayer` can be evaluated or adopted behind the same interface.
- **Known constraints to design around:**
  - Transformer relies on device `MediaCodec` encoders (no bundled software
    encoder); supported output formats and HDR behavior vary by device. HDR
    editing requires a supported device/API level and an encoder with
    `FEATURE_HdrEditing` (Media3 docs are inconsistent between API 31 and 33
    for HDR editing; verify on target devices). Without it, HDR input is
    tone-mapped to SDR.
  - Output has at most one video and one audio track. All audio items must
    output 16-bit PCM with the same channel count (use
    `ChannelMixingAudioProcessor`/`ToInt16PcmAudioProcessor`). A sequence that
    starts HDR must stay HDR.
  - Crossfades between sequences are not supported by `Composition`; gap/blank
    and silent audio are generated for missing tracks in a declared sequence.
  - Complex compositing (masks, chroma key, custom transitions, multi-layer
    picture-in-picture) requires custom GL effects and is much less turnkey
    than FFmpeg filters. Out of MVP scope.
  - Speed changes: `EditedMediaItem.Builder.setSpeed(...)` supports a
    `SpeedParameters` form for pitch-preserving time stretching since 1.11.0.
    Export resume is only for a single continuous A/V sequence without speed
    effects. Trim/transmux optimizations are still experimental.
- **Licensing/maintenance:** Apache-2.0 AndroidX library with hardware-backed
  encode/decode, versus LibreCuts' GPL FFmpegKit fork. This fits an original
  shipped app. FFmpeg is not recommended for the MVP; revisit only if a
  measured requirement (e.g., a specific codec or filter) cannot be met by
  Media3 plus platform APIs.

### Minimal import workflow with the system Photo Picker

1. **No storage permissions, no custom gallery.** Use
   `ActivityResultContracts.PickVisualMedia` with
   `PickVisualMedia.VideoOnly` (activity library 1.7.0+ handles the fallback
   to `ACTION_OPEN_DOCUMENT` on older devices). Do not declare
   `READ_MEDIA_*`. Use `PickMultipleVisualMedia` later if multi-select is
   wanted.
2. **Navigate immediately, then copy once.** On selection, open the editor (or
   a draft project) right away with an explicit "Preparing clip..." state and a
   cancel action; run the copy in an application-scoped coroutine (survives
   configuration changes) on `Dispatchers.IO.limitedParallelism(2-3)`. Stream
   the content URI with a buffer to `filesDir/imports/<assetId>/source.tmp`,
   deriving the extension from `ContentResolver.getType()` (not a hard-coded
   `.mp4`), optionally hashing while copying, then close and atomically rename.
   The picker grant is temporary; persist the **app-owned copy**, not the
   picker URI, as the project's source. If the grant is still valid and you
   choose to keep it, release it once the copy is durable.
3. **Probe on the copy, off the main thread.** After the copy, extract
   duration, dimensions, rotation, frame rate, bitrate and codec from the
   local file on IO; write the versioned project manifest atomically. Until
   then show an indeterminate/estimating state. Handle audio-less files,
   variable frame rate, corrupt/unsupported files, and low storage with clear
   messages and cleanup of `source.tmp`.
4. **First preview independent of derived data.** Prepare ExoPlayer against
   the local copy as soon as it is renamed, show the first frame/poster as soon
   as available, and never wait for filmstrip or waveform work. Build playback
   sources once per actual timeline change; do not rebuild/reset the player on
   selection, scroll or zoom.
5. **Defer and cache derived data.**
   - Thumbnails: extract only visible timeline ranges, on a bounded dispatcher,
     small sizes (e.g., 200x150 or viewport-derived), cached on disk by
     `(assetId, contentGeneration, timeBucket, size)`, with an in-memory cache
     sized by bytes. Generate the poster frame first for immediate UI.
   - Waveform: stream-decode audio incrementally (e.g., `MediaExtractor` +
     `MediaCodec`, or Media3 audio processing) into a cached low-resolution
     overview, then refine visible regions on demand. Do not write whole-file
     PCM or run synchronous FFmpeg sessions per clip.
   - Scrub proxy/transcode: only after measurements show a real device problem
     (e.g., long-GOP 4K HEVC scrubbing); never on the import path by default.
6. **Respect lifecycle and privacy.** All parsing/decoding/export stays
   on-device; no network permission or cloud step is needed. Cloud-backed
   picker items may stream over the network during the copy, so progress and
   cancel are essential. If imports should continue while the user leaves the
   app, schedule the copy with a foreground service/WorkManager; otherwise tie
   it to the app process and clean up staging on process death. Do not expose
   partially copied files to the editor as valid assets.

## 5. Unresolved questions requiring device testing

1. **LibreCuts baseline attribution:** on target hardware and representative
   files, measure where import time actually goes (copy, metadata, first
   `prepare`, second `prepare`, frame extraction) with Perfetto/Macrobenchmark.
   Validate or reject each bottleneck above; do not cite one as the cause
   without this.
2. **Copy cost and UX threshold:** time to copy typical local files (1080p30
   short clips, 4K60 multi-minute HEVC/HDR) and cloud-provider picks; whether
   in-app copy is fast enough or needs background continuation, progress, and
   resume. Also measure free-space impact of duplicated storage and behavior
   on near-full devices.
3. **Photo Picker behavior across the device/API matrix:** availability and
   fallback rendering, returned URI shape, whether original HEVC/HDR/rotation
   metadata is preserved or transcoded on each OEM, display name/size
   accuracy, multi-select limits, and large-file behavior.
4. **ExoPlayer first frame and scrubbing:** time to first frame from the local
   copy, seek/scrub latency and dropped-frame behavior on long-GOP 4K HEVC and
   HDR files, decoder fallback/errors for unsupported or unusual codecs, and
   A/V sync at clip joins.
5. **Media3 Transformer export matrix:** available hardware encoders and
   supported resolutions/frame rates (H.264/HEVC, 1080p/4K, 30/60 fps), HDR
   keep vs tone-map quality, rotation metadata, frame accuracy at cut
   boundaries, A/V sync and duration at joins, speed change with pitch
   preservation, audio channel handling, export speed, thermal throttling,
   cancel/temp-file cleanup, and behavior when export is long.
6. **`CompositionPlayer` readiness:** stability, seek/scrub mode latency,
   memory, effects parity with export, and progress since 1.11.x; decide
   whether to adopt it or keep ExoPlayer for preview.
7. **Thumbnail and waveform extraction choices:** compare
   `MediaMetadataRetriever.getScaledFrameAtTime`, `ContentResolver.loadThumbnail`,
   and any Media3/MediaCodec pipeline for latency, accuracy, codec support and
   memory; measure incremental waveform decoding cost per minute on low- and
   mid-range devices. Verify audio-less files and variable-frame-rate input.
8. **Memory, lifecycle and recovery:** concurrent 4K decode + thumbnail +
   waveform work on low-RAM devices; behavior when the app is backgrounded
   mid-copy; process death/rotation during import; cleanup of staging files and
   reopening a project whose source copy is missing or corrupt.