package com.example.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.example.core.DuplicatePolicy
import com.example.core.UrlUtils
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Storage Access Framework helper that creates nested folder trees from sanitized naming templates
 * (e.g. `{artist}/{album}/{track_num} - {title}`) using DocumentFile findFile()/createDirectory(),
 * with clean fallback to app-specific external Music/SoundVault when no SAF tree is chosen.
 */
class SafStorageHelper(private val context: Context) {

    data class WriteResult(
        val contentUri: String,
        val displayPath: String,
        val skipped: Boolean = false
    )

    fun getOrCreateSafSubdirectories(rootTree: DocumentFile, dirSegments: List<String>): DocumentFile? {
        var current: DocumentFile = rootTree
        for (rawSegment in dirSegments) {
            val safe = UrlUtils.sanitizeSegment(rawSegment, "Misc")
            val existing = current.findFile(safe)
            current = when {
                existing != null && existing.isDirectory -> existing
                existing == null -> current.createDirectory(safe) ?: return null
                else -> current.createDirectory("${safe}_dir") ?: return null
            }
        }
        return current
    }

    fun writeAudioFile(
        treeUriString: String,
        dirSegments: List<String>,
        baseFileName: String,
        extension: String,
        mimeType: String,
        sourceFile: File,
        duplicatePolicy: DuplicatePolicy
    ): WriteResult {
        val safeExt = extension.lowercase().trimStart('.').ifBlank { "m4a" }
        val safeBase = UrlUtils.sanitizeSegment(baseFileName, "Untitled")
        val targetFileName = "$safeBase.$safeExt"

        if (treeUriString.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull()
            val rootDoc = treeUri?.let { DocumentFile.fromTreeUri(context, it) }
            if (rootDoc != null && rootDoc.canWrite()) {
                val targetDir = getOrCreateSafSubdirectories(rootDoc, dirSegments)
                    ?: throw IllegalStateException("Could not create nested SAF folder: ${dirSegments.joinToString("/")}")

                val existing = targetDir.findFile(targetFileName)
                if (existing != null) {
                    when (duplicatePolicy) {
                        DuplicatePolicy.SKIP -> return WriteResult(
                            contentUri = existing.uri.toString(),
                            displayPath = (dirSegments + targetFileName).joinToString("/"),
                            skipped = true
                        )
                        DuplicatePolicy.OVERWRITE -> {
                            existing.delete()
                        }
                        DuplicatePolicy.RENAME -> {
                            val uniqueName = findUniqueDocName(targetDir, safeBase, safeExt)
                            val doc = targetDir.createFile(mimeType, uniqueName)
                                ?: throw IllegalStateException("Unable to create SAF file: $uniqueName")
                            copyToDocument(sourceFile, doc.uri)
                            return WriteResult(
                                contentUri = doc.uri.toString(),
                                displayPath = (dirSegments + uniqueName).joinToString("/")
                            )
                        }
                    }
                }

                val doc = targetDir.createFile(mimeType, targetFileName)
                    ?: throw IllegalStateException("Unable to create SAF file: $targetFileName")
                copyToDocument(sourceFile, doc.uri)
                return WriteResult(
                    contentUri = doc.uri.toString(),
                    displayPath = (dirSegments + targetFileName).joinToString("/")
                )
            }
        }

        // App-specific Music/SoundVault fallback (no storage permissions required)
        val baseDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
            "SoundVault"
        )
        val targetDir = dirSegments.fold(baseDir) { acc, seg ->
            File(acc, UrlUtils.sanitizeSegment(seg, "Misc"))
        }
        if (!targetDir.exists()) targetDir.mkdirs()

        var outFile = File(targetDir, targetFileName)
        if (outFile.exists()) {
            when (duplicatePolicy) {
                DuplicatePolicy.SKIP -> return WriteResult(
                    contentUri = Uri.fromFile(outFile).toString(),
                    displayPath = (dirSegments + outFile.name).joinToString("/"),
                    skipped = true
                )
                DuplicatePolicy.OVERWRITE -> outFile.delete()
                DuplicatePolicy.RENAME -> outFile = findUniqueLocalFile(targetDir, safeBase, safeExt)
            }
        }

        FileInputStream(sourceFile).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        return WriteResult(
            contentUri = Uri.fromFile(outFile).toString(),
            displayPath = (dirSegments + outFile.name).joinToString("/")
        )
    }

    fun writeSidecarText(
        treeUriString: String,
        dirSegments: List<String>,
        fileName: String,
        content: String,
        mimeType: String = "text/plain"
    ) {
        if (content.isBlank()) return
        val safeName = UrlUtils.sanitizeSegment(fileName, "sidecar.txt")

        if (treeUriString.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull()
            val rootDoc = treeUri?.let { DocumentFile.fromTreeUri(context, it) }
            if (rootDoc != null && rootDoc.canWrite()) {
                val targetDir = getOrCreateSafSubdirectories(rootDoc, dirSegments) ?: return
                targetDir.findFile(safeName)?.delete()
                val doc = targetDir.createFile(mimeType, safeName) ?: return
                context.contentResolver.openOutputStream(doc.uri, "wt")?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                return
            }
        }

        val baseDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
            "SoundVault"
        )
        val targetDir = dirSegments.fold(baseDir) { acc, seg ->
            File(acc, UrlUtils.sanitizeSegment(seg, "Misc"))
        }
        if (!targetDir.exists()) targetDir.mkdirs()
        File(targetDir, safeName).writeText(content, Charsets.UTF_8)
    }

    fun appendM3u8Entry(
        treeUriString: String,
        playlistName: String,
        trackTitle: String,
        durationSec: Int,
        relativePath: String
    ) {
        val safePlaylist = UrlUtils.sanitizeSegment(playlistName, "SoundVault").ifBlank { "SoundVault" }
        val fileName = "$safePlaylist.m3u8"
        val entryLine = "#EXTINF:${durationSec.coerceAtLeast(0)},$trackTitle\n$relativePath\n"

        if (treeUriString.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull()
            val rootDoc = treeUri?.let { DocumentFile.fromTreeUri(context, it) }
            if (rootDoc != null && rootDoc.canWrite()) {
                val existing = rootDoc.findFile(fileName)
                val existingText = if (existing != null) {
                    runCatching {
                        context.contentResolver.openInputStream(existing.uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    }.getOrDefault("")
                } else "#EXTM3U\n"
                if (existingText.contains(relativePath)) return
                val updated = existingText + entryLine
                val target = existing ?: rootDoc.createFile("audio/x-mpegurl", fileName) ?: return
                context.contentResolver.openOutputStream(target.uri, "wt")?.use {
                    it.write(updated.toByteArray(Charsets.UTF_8))
                }
                return
            }
        }

        val baseDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
            "SoundVault"
        )
        if (!baseDir.exists()) baseDir.mkdirs()
        val m3uFile = File(baseDir, fileName)
        val existingText = if (m3uFile.exists()) m3uFile.readText(Charsets.UTF_8) else "#EXTM3U\n"
        if (!existingText.contains(relativePath)) {
            m3uFile.writeText(existingText + entryLine, Charsets.UTF_8)
        }
    }

    private fun copyToDocument(sourceFile: File, destUri: Uri) {
        context.contentResolver.openOutputStream(destUri, "wt")?.use { out ->
            FileInputStream(sourceFile).use { input ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        } ?: throw IllegalStateException("Failed to open SAF output stream.")
    }

    private fun findUniqueDocName(dir: DocumentFile, base: String, ext: String): String {
        var idx = 1
        while (idx < 1000) {
            val candidate = "$base ($idx).$ext"
            if (dir.findFile(candidate) == null) return candidate
            idx++
        }
        return "$base (${System.currentTimeMillis()}).$ext"
    }

    private fun findUniqueLocalFile(dir: File, base: String, ext: String): File {
        var idx = 1
        while (idx < 1000) {
            val candidate = File(dir, "$base ($idx).$ext")
            if (!candidate.exists()) return candidate
            idx++
        }
        return File(dir, "$base (${System.currentTimeMillis()}).$ext")
    }

    fun getDisplayFolderName(treeUri: Uri): String = runCatching {
        DocumentFile.fromTreeUri(context, treeUri)?.name?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: "Selected Folder"

    fun fileExistsAtUri(uriString: String): Boolean {
        if (uriString.isBlank()) return false
        return runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                uri.path?.let { File(it).exists() } ?: false
            } else {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            }
        }.getOrDefault(false)
    }

    /**
     * Opens a SAF tree/folder URI in the system document viewer with explicit MIME_TYPE_DIR
     * and read grant flags, returning false safely if no handler is available.
     */
    fun openFolder(treeOrFolderUri: String): Boolean {
        val raw = treeOrFolderUri.trim()
        if (raw.isBlank()) return false
        return runCatching {
            val parsed = Uri.parse(raw)
            val targetUri = if (DocumentsContract.isTreeUri(parsed)) {
                val docId = runCatching { DocumentsContract.getTreeDocumentId(parsed) }.getOrNull()
                if (!docId.isNullOrBlank()) {
                    DocumentsContract.buildDocumentUriUsingTree(parsed, docId)
                } else parsed
            } else {
                parsed
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(targetUri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    companion object {
        fun mimeForFormat(ext: String): String = when (ext.lowercase().trimStart('.')) {
            "mp3" -> "audio/mpeg"
            "m4a", "mp4" -> "audio/mp4"
            "opus", "webm" -> "audio/ogg"
            "flac" -> "audio/flac"
            else -> "audio/mp4"
        }
    }
}
