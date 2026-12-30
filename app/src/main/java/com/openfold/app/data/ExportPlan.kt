package com.openfold.app.data

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Why a project cannot be handed to the export pipeline as-is. */
sealed interface ExportValidationError {
    data object NoClips : ExportValidationError
    data class MissingAsset(val clipIndex: Int) : ExportValidationError
    data class InvalidClipRange(val clipIndex: Int) : ExportValidationError
    data object NoDuration : ExportValidationError
}

/** Purely checks the project model before any codec or file work starts. */
fun validateExportProject(project: EditorProject): ExportValidationError? {
    if (project.clips.isEmpty()) return ExportValidationError.NoClips
    project.clips.forEachIndexed { index, clip ->
        val asset = project.assetFor(clip) ?: return ExportValidationError.MissingAsset(index)
        if (clip.sourceInMs < 0L ||
            clip.sourceOutMs <= clip.sourceInMs ||
            clip.sourceOutMs > asset.durationMs
        ) {
            return ExportValidationError.InvalidClipRange(index)
        }
    }
    if (project.totalDurationMs <= 0L) return ExportValidationError.NoDuration
    return null
}

fun exportValidationMessage(error: ExportValidationError): String = when (error) {
    ExportValidationError.NoClips -> "Add at least one clip before exporting."
    is ExportValidationError.MissingAsset ->
        "Clip ${error.clipIndex + 1} is missing its source video. Re-import your videos and try again."
    is ExportValidationError.InvalidClipRange ->
        "Clip ${error.clipIndex + 1} has an invalid trim range. Reset its trim and try again."
    ExportValidationError.NoDuration ->
        "The timeline has no playable duration. Add a clip before exporting."
}

/**
 * Whether the exported sequence needs an audio track at all. If no clip has
 * audio, the sequence declares only video so no empty silent track is encoded.
 */
fun shouldExportAudio(project: EditorProject): Boolean =
    project.clips.any { clip -> project.assetFor(clip)?.hasAudio == true }

/**
 * Maps Media3 Transformer error codes to user-facing guidance. The numeric
 * ranges mirror androidx.media3.transformer.ExportException.ERROR_CODE_* so
 * the mapping stays pure and unit-testable without loading Media3.
 */
fun exportFailureMessage(errorCode: Int?): String = when (errorCode) {
    null -> "Export failed unexpectedly. Your original clips are unchanged. Try again or choose a lower quality."
    in 2000..2099 ->
        "Couldn't read or write the video files. Check that you have free storage space and try again."
    in 3000..3099 ->
        "This device couldn't decode one of the clips. The file may use an unsupported format or codec."
    in 4000..4099 ->
        "This device couldn't encode the selected video quality. Try a lower quality."
    in 5000..5099 ->
        "Something went wrong while processing video frames. Try again or choose a lower quality."
    in 6000..6099 ->
        "Something went wrong while processing audio. Try exporting again."
    in 7000..7099 ->
        "Couldn't finish writing the video file. Check available storage and try again."
    else ->
        "Export failed unexpectedly. Your original clips are unchanged. Try again or choose a lower quality."
}

fun exportFailureTitle(errorCode: Int?): String = when (errorCode) {
    in 2000..2099, in 7000..7099 -> "Couldn't save the video"
    in 3000..3099 -> "Couldn't read a clip"
    in 4000..4099 -> "Couldn't encode this quality"
    else -> "Couldn't export video"
}

private val EXPORT_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

/** User-visible MP4 file name; the timestamp keeps exports easy to tell apart. */
fun exportFileName(timestamp: LocalDateTime): String =
    "OpenFold_${timestamp.format(EXPORT_TIMESTAMP)}.mp4"
