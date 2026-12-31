package com.openfold.app.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Owns the app-managed copy of each imported source and the project manifest
 * (assets plus ordered clips with non-destructive trims). Every method does
 * disk I/O and must be called off the main thread.
 */
class MediaLibrary(context: Context) {
    private val filesDir: File = context.filesDir
    private val mediaDir = File(filesDir, "media")
    private val libraryDir = File(filesDir, "library")
    private val projectFile = File(libraryDir, PROJECT_FILE)
    private val legacyManifestFile = File(libraryDir, LEGACY_MANIFEST_FILE)

    /** Loads the saved project and removes asset directories it no longer references. */
    fun recoverProject(): EditorProject {
        val stored = readProject()
        if (stored != null) {
            val pruned = stored.pruneUnusedAssets()
            cleanupOrphans(pruned.assets.mapTo(HashSet()) { it.id })
            return pruned
        }
        if (projectFile.exists()) {
            // The manifest exists but is unreadable: keep media files untouched.
            return EditorProject()
        }
        val legacy = readLegacyAsset()
        if (legacy != null) {
            val migrated = EditorProject(
                assets = listOf(legacy),
                clips = listOf(
                    TimelineClip(
                        id = UUID.randomUUID().toString(),
                        assetId = legacy.id,
                        sourceInMs = 0L,
                        sourceOutMs = legacy.durationMs,
                    ),
                ),
            )
            try {
                writeProject(migrated)
                legacyManifestFile.delete()
            } catch (e: IOException) {
                // The migrated project is still usable this session.
            }
            cleanupOrphans(setOf(legacy.id))
            return migrated
        }
        cleanupOrphans(emptySet())
        return EditorProject()
    }

    fun newAssetDirectory(): Pair<String, File> {
        if (!mediaDir.exists() && !mediaDir.mkdirs()) {
            throw IOException("Could not create the media directory.")
        }
        val id = UUID.randomUUID().toString()
        val directory = File(mediaDir, id)
        if (!directory.mkdirs()) {
            throw IOException("Could not create an asset directory.")
        }
        return id to directory
    }

    /** Atomically saves [project], then removes unreferenced asset directories. */
    fun saveProject(project: EditorProject) {
        writeProject(project)
        legacyManifestFile.delete()
        cleanupOrphans(project.assets.mapTo(HashSet()) { it.id })
    }

    fun deleteAsset(id: String) {
        File(mediaDir, id).deleteRecursively()
    }

    private fun cleanupOrphans(keepIds: Set<String>) {
        val children = mediaDir.listFiles() ?: return
        for (child in children) {
            if (child.name !in keepIds) {
                child.deleteRecursively()
            }
        }
    }

    private fun readProject(): EditorProject? {
        if (!projectFile.isFile) return null
        return try {
            val json = JSONObject(projectFile.readText(Charsets.UTF_8))
            if (json.optInt("schemaVersion", -1) != SCHEMA_VERSION) return null

            val assetsArray = json.getJSONArray("assets")
            val assets = ArrayList<MediaAsset>(assetsArray.length())
            val assetsById = HashMap<String, MediaAsset>()
            for (i in 0 until assetsArray.length()) {
                val asset = parseAsset(assetsArray.getJSONObject(i)) ?: return null
                if (assetsById.put(asset.id, asset) != null) return null
                assets.add(asset)
            }

            val clipsArray = json.getJSONArray("clips")
            val clips = ArrayList<TimelineClip>(clipsArray.length())
            val clipIds = HashSet<String>()
            for (i in 0 until clipsArray.length()) {
                val item = clipsArray.getJSONObject(i)
                val id = item.getString("id")
                if (id.isBlank() || !clipIds.add(id)) return null
                val assetId = item.getString("assetId")
                val asset = assetsById[assetId] ?: return null
                val sourceInMs = item.getLong("sourceInMs")
                val sourceOutMs = item.getLong("sourceOutMs")
                if (sourceInMs < 0L || sourceOutMs > asset.durationMs || sourceOutMs <= sourceInMs) return null
                clips.add(TimelineClip(id, assetId, sourceInMs, sourceOutMs))
            }
            EditorProject(assets = assets, clips = clips)
        } catch (e: Exception) {
            null
        }
    }

    private fun readLegacyAsset(): MediaAsset? {
        if (!legacyManifestFile.isFile) return null
        return try {
            val json = JSONObject(legacyManifestFile.readText(Charsets.UTF_8))
            if (json.optInt("schemaVersion", -1) != LEGACY_SCHEMA_VERSION) null else parseAsset(json)
        } catch (e: Exception) {
            null
        }
    }

    private fun parseAsset(json: JSONObject): MediaAsset? {
        val id = json.optString("id")
        if (!ID_PATTERN.matches(id)) return null

        val relativePath = json.optString("relativePath")
        if (!relativePath.startsWith("media/$id/")) return null

        val mediaRoot = mediaDir.canonicalFile
        val assetRoot = File(mediaRoot, id)
        val file = File(filesDir, relativePath).canonicalFile
        if (!file.path.startsWith(assetRoot.path + File.separator) || !file.isFile) return null

        val durationMs = json.optLong("durationMs", 0L)
        val width = json.optInt("width", 0)
        val height = json.optInt("height", 0)
        if (durationMs <= 0L || width <= 0 || height <= 0) return null

        val displayName = json.optString("displayName").takeIf { it.isNotBlank() } ?: "Imported video"
        val mimeType = if (!json.has("mimeType") || json.isNull("mimeType")) {
            null
        } else {
            json.optString("mimeType").takeIf { it.isNotBlank() }
        }
        return MediaAsset(
            id = id,
            relativePath = relativePath,
            displayName = displayName,
            mimeType = mimeType,
            sizeBytes = json.optLong("sizeBytes", file.length()),
            durationMs = durationMs,
            width = width,
            height = height,
            rotationDegrees = ((json.optInt("rotationDegrees", 0) % 360) + 360) % 360,
            hasAudio = json.optBoolean("hasAudio", false),
        )
    }

    private fun writeProject(project: EditorProject) {
        if (!libraryDir.exists() && !libraryDir.mkdirs()) {
            throw IOException("Could not create the library directory.")
        }
        val assets = JSONArray()
        project.assets.forEach { asset ->
            assets.put(
                JSONObject().apply {
                    put("id", asset.id)
                    put("relativePath", asset.relativePath)
                    put("displayName", asset.displayName)
                    put("mimeType", asset.mimeType ?: JSONObject.NULL)
                    put("sizeBytes", asset.sizeBytes)
                    put("durationMs", asset.durationMs)
                    put("width", asset.width)
                    put("height", asset.height)
                    put("rotationDegrees", asset.rotationDegrees)
                    put("hasAudio", asset.hasAudio)
                },
            )
        }
        val clips = JSONArray()
        project.clips.forEach { clip ->
            clips.put(
                JSONObject().apply {
                    put("id", clip.id)
                    put("assetId", clip.assetId)
                    put("sourceInMs", clip.sourceInMs)
                    put("sourceOutMs", clip.sourceOutMs)
                },
            )
        }
        val json = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("assets", assets)
            put("clips", clips)
        }
        val atomicFile = AtomicFile(projectFile)
        val out = atomicFile.startWrite()
        try {
            out.write(json.toString(2).toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(out)
        } catch (e: Exception) {
            atomicFile.failWrite(out)
            throw IOException("Could not save the project manifest.", e)
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 2
        const val LEGACY_SCHEMA_VERSION = 1
        const val PROJECT_FILE = "project.json"
        const val LEGACY_MANIFEST_FILE = "current_asset.json"
        val ID_PATTERN = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
