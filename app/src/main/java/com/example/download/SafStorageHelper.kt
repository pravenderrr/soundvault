package com.example.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.example.core.DuplicatePolicy
import com.example.core.UrlUtils
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Storage Access Framework helper that creates nested folder trees from sanitized naming templates
 * (e.g. `{playlist}/{artist}/{track_num} - {title}`) using DocumentFile findFile()/createDirectory(),
 * with atomic overwrite, mutex-guarded .m3u8 exports, and clean fallback to app-specific external
 * Music/SoundVault when no SAF tree is chosen.
 */
class SafStorageHelper(private val context: Context) {

    private val m3uMutex = Mutex()

    data class WriteResult(
        val contentUri: String,
        val displayPath: String,
        val folderUri: String = "",
        val skipped: Boolean = false
    )

    data class MoveResult(
        val contentUri: String,
        val lyricsUri: String,
        val folderUri: String,
        val moved: Boolean = false,
        val copiedOnly: Boolean = false,
        val skipped: Boolean = false,
        val failedReason: String = ""
    )

    fun defaultAppStorageBaseDir(): File = File(
        context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
        "SoundVault"
    )

    fun hasWritePermission(treeUriString: String): Boolean {
        val raw = treeUriString.trim()
        if (raw.isBlank()) return false
        return runCatching {
            val uri = Uri.parse(raw)
            val persisted = context.contentResolver.persistedUriPermissions.any { perm ->
                perm.uri == uri && perm.isWritePermission && perm.isReadPermission
            }
            if (!persisted) return@runCatching false
            DocumentFile.fromTreeUri(context, uri)?.canWrite() == true
        }.getOrDefault(false)
    }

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
                val folderUriStr = targetDir.uri.toString()

                val existing = targetDir.findFile(targetFileName)
                if (existing != null) {
                    when (duplicatePolicy) {
                        DuplicatePolicy.SKIP -> return WriteResult(
                            contentUri = existing.uri.toString(),
                            displayPath = (dirSegments + targetFileName).joinToString("/"),
                            folderUri = folderUriStr,
                            skipped = true
                        )
                        DuplicatePolicy.OVERWRITE -> {
                            // Atomic overwrite: write temp sibling first, verify > 0 bytes, then replace
                            val tmpName = ".$targetFileName.${System.currentTimeMillis()}.tmp"
                            val tmpDoc = targetDir.createFile(mimeType, tmpName)
                                ?: throw IllegalStateException("Unable to create temp SAF file: $tmpName")
                            val written = try {
                                copyFileToDocument(sourceFile, tmpDoc.uri)
                            } catch (e: Exception) {
                                runCatching { tmpDoc.delete() }
                                throw e
                            }
                            if (written <= 0L) {
                                runCatching { tmpDoc.delete() }
                                throw IllegalStateException("Temp SAF file copy produced 0 bytes.")
                            }
                            val deletedOld = runCatching { existing.delete() }.getOrDefault(false)
                            if (deletedOld) {
                                val renamed = runCatching { tmpDoc.renameTo(targetFileName) }.getOrDefault(false)
                                val finalUri = if (renamed) {
                                    targetDir.findFile(targetFileName)?.uri ?: tmpDoc.uri
                                } else {
                                    tmpDoc.uri
                                }
                                return WriteResult(
                                    contentUri = finalUri.toString(),
                                    displayPath = (dirSegments + targetFileName).joinToString("/"),
                                    folderUri = folderUriStr
                                )
                            } else {
                                // Fallback: overwrite in place if provider disallowed delete
                                copyFileToDocument(sourceFile, existing.uri)
                                runCatching { tmpDoc.delete() }
                                return WriteResult(
                                    contentUri = existing.uri.toString(),
                                    displayPath = (dirSegments + targetFileName).joinToString("/"),
                                    folderUri = folderUriStr
                                )
                            }
                        }
                        DuplicatePolicy.RENAME -> {
                            val uniqueName = findUniqueDocName(targetDir, safeBase, safeExt)
                            val doc = targetDir.createFile(mimeType, uniqueName)
                                ?: throw IllegalStateException("Unable to create SAF file: $uniqueName")
                            copyFileToDocument(sourceFile, doc.uri)
                            return WriteResult(
                                contentUri = doc.uri.toString(),
                                displayPath = (dirSegments + uniqueName).joinToString("/"),
                                folderUri = folderUriStr
                            )
                        }
                    }
                }

                val doc = targetDir.createFile(mimeType, targetFileName)
                    ?: throw IllegalStateException("Unable to create SAF file: $targetFileName")
                copyFileToDocument(sourceFile, doc.uri)
                return WriteResult(
                    contentUri = doc.uri.toString(),
                    displayPath = (dirSegments + targetFileName).joinToString("/"),
                    folderUri = folderUriStr
                )
            }
        }

        // App-specific Music/SoundVault fallback (no storage permissions required)
        val baseDir = defaultAppStorageBaseDir()
        val targetDir = dirSegments.fold(baseDir) { acc, seg ->
            File(acc, UrlUtils.sanitizeSegment(seg, "Misc"))
        }
        if (!targetDir.exists()) targetDir.mkdirs()
        val folderUriStr = Uri.fromFile(targetDir).toString()

        var outFile = File(targetDir, targetFileName)
        if (outFile.exists()) {
            when (duplicatePolicy) {
                DuplicatePolicy.SKIP -> return WriteResult(
                    contentUri = Uri.fromFile(outFile).toString(),
                    displayPath = (dirSegments + outFile.name).joinToString("/"),
                    folderUri = folderUriStr,
                    skipped = true
                )
                DuplicatePolicy.OVERWRITE -> {
                    val tmpFile = File(targetDir, ".$targetFileName.${System.currentTimeMillis()}.tmp")
                    try {
                        FileInputStream(sourceFile).use { input ->
                            FileOutputStream(tmpFile).use { output ->
                                input.copyTo(output, bufferSize = 64 * 1024)
                            }
                        }
                        if (tmpFile.length() <= 0L) {
                            throw IllegalStateException("Temp local audio copy produced 0 bytes.")
                        }
                        if (!tmpFile.renameTo(outFile)) {
                            outFile.delete()
                            if (!tmpFile.renameTo(outFile)) {
                                tmpFile.copyTo(outFile, overwrite = true)
                                tmpFile.delete()
                            }
                        }
                    } catch (e: Exception) {
                        runCatching { if (tmpFile.exists()) tmpFile.delete() }
                        throw e
                    }
                    return WriteResult(
                        contentUri = Uri.fromFile(outFile).toString(),
                        displayPath = (dirSegments + outFile.name).joinToString("/"),
                        folderUri = folderUriStr
                    )
                }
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
            displayPath = (dirSegments + outFile.name).joinToString("/"),
            folderUri = folderUriStr
        )
    }

    /**
     * Moves an existing audio URI (and optional companion `.lrc`) into the new destination folder/segments.
     * Verifies copied bytes > 0 before deleting the source; if deleting the source is restricted by Android/SAF,
     * succeeds with `copiedOnly = true`.
     */
    fun moveOrCopyAudio(
        sourceUriString: String,
        sourceLyricsUriString: String,
        destTreeUriString: String,
        dirSegments: List<String>,
        baseFileName: String,
        extension: String,
        duplicatePolicy: DuplicatePolicy
    ): MoveResult {
        val safeExt = extension.lowercase().trimStart('.').ifBlank { "m4a" }
        val safeBase = UrlUtils.sanitizeSegment(baseFileName, "Untitled")
        val targetFileName = "$safeBase.$safeExt"
        val mimeType = mimeForFormat(safeExt)
        val srcUri = runCatching { Uri.parse(sourceUriString) }.getOrNull()
            ?: return MoveResult(sourceUriString, sourceLyricsUriString, "", failedReason = "Invalid source URI")

        val useSaf = destTreeUriString.isNotBlank() && hasWritePermission(destTreeUriString)
        val (destUri, folderUriStr, alreadySame) = if (useSaf) {
            val treeUri = Uri.parse(destTreeUriString)
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: return MoveResult(sourceUriString, sourceLyricsUriString, "", failedReason = "SAF folder unavailable")
            val targetDir = getOrCreateSafSubdirectories(rootDoc, dirSegments)
                ?: return MoveResult(sourceUriString, sourceLyricsUriString, "", failedReason = "Could not create SAF folder")
            val folderUri = targetDir.uri.toString()
            val existing = targetDir.findFile(targetFileName)
            if (existing != null && existing.uri.toString() == sourceUriString) {
                Triple(existing.uri, folderUri, true)
            } else if (existing != null && duplicatePolicy == DuplicatePolicy.SKIP) {
                return MoveResult(
                    contentUri = existing.uri.toString(),
                    lyricsUri = sourceLyricsUriString,
                    folderUri = folderUri,
                    skipped = true
                )
            } else {
                val chosenName = if (existing != null && duplicatePolicy == DuplicatePolicy.RENAME) {
                    findUniqueDocName(targetDir, safeBase, safeExt)
                } else {
                    targetFileName
                }
                if (existing != null && duplicatePolicy == DuplicatePolicy.OVERWRITE) {
                    // Use temp copy before deleting old
                    val tmpName = ".$chosenName.${System.currentTimeMillis()}.tmp"
                    val tmpDoc = targetDir.createFile(mimeType, tmpName)
                        ?: return MoveResult(sourceUriString, sourceLyricsUriString, folderUri, failedReason = "Create temp failed")
                    val bytes = copyUriToOutput(srcUri) {
                        context.contentResolver.openOutputStream(tmpDoc.uri, "wt")
                    }
                    if (bytes <= 0L) {
                        runCatching { tmpDoc.delete() }
                        return MoveResult(sourceUriString, sourceLyricsUriString, folderUri, failedReason = "Copy produced 0 bytes")
                    }
                    runCatching { existing.delete() }
                    runCatching { tmpDoc.renameTo(chosenName) }
                    val finalDocUri = targetDir.findFile(chosenName)?.uri ?: tmpDoc.uri
                    val deletedSrc = deleteUriQuietly(srcUri)
                    val newLyricsUri = moveCompanionLyrics(
                        sourceLyricsUriString,
                        destTreeUriString,
                        dirSegments,
                        "${chosenName.substringBeforeLast('.')}.lrc"
                    )
                    return MoveResult(
                        contentUri = finalDocUri.toString(),
                        lyricsUri = newLyricsUri,
                        folderUri = folderUri,
                        moved = deletedSrc,
                        copiedOnly = !deletedSrc
                    )
                }
                val doc = targetDir.createFile(mimeType, chosenName)
                    ?: return MoveResult(sourceUriString, sourceLyricsUriString, folderUri, failedReason = "Create SAF file failed")
                val bytes = copyUriToOutput(srcUri) {
                    context.contentResolver.openOutputStream(doc.uri, "wt")
                }
                if (bytes <= 0L) {
                    runCatching { doc.delete() }
                    return MoveResult(sourceUriString, sourceLyricsUriString, folderUri, failedReason = "Copy produced 0 bytes")
                }
                val deletedSrc = deleteUriQuietly(srcUri)
                val newLyricsUri = moveCompanionLyrics(
                    sourceLyricsUriString,
                    destTreeUriString,
                    dirSegments,
                    "${chosenName.substringBeforeLast('.')}.lrc"
                )
                return MoveResult(
                    contentUri = doc.uri.toString(),
                    lyricsUri = newLyricsUri,
                    folderUri = folderUri,
                    moved = deletedSrc,
                    copiedOnly = !deletedSrc
                )
            }
        } else {
            val baseDir = defaultAppStorageBaseDir()
            val targetDir = dirSegments.fold(baseDir) { acc, seg ->
                File(acc, UrlUtils.sanitizeSegment(seg, "Misc"))
            }
            if (!targetDir.exists()) targetDir.mkdirs()
            val folderUri = Uri.fromFile(targetDir).toString()
            val targetFile = File(targetDir, targetFileName)
            val targetUri = Uri.fromFile(targetFile)
            val sameFile = srcUri.scheme == "file" &&
                runCatching { File(srcUri.path.orEmpty()).canonicalPath == targetFile.canonicalPath }.getOrDefault(false)
            Triple(targetUri, folderUri, sameFile)
        }

        if (alreadySame) {
            return MoveResult(
                contentUri = sourceUriString,
                lyricsUri = sourceLyricsUriString,
                folderUri = folderUriStr,
                skipped = true
            )
        }

        // Local destination write
        val targetFile = File(destUri.path.orEmpty())
        val finalFile = when {
            !targetFile.exists() -> targetFile
            duplicatePolicy == DuplicatePolicy.SKIP -> return MoveResult(
                contentUri = Uri.fromFile(targetFile).toString(),
                lyricsUri = sourceLyricsUriString,
                folderUri = folderUriStr,
                skipped = true
            )
            duplicatePolicy == DuplicatePolicy.RENAME -> findUniqueLocalFile(targetFile.parentFile ?: defaultAppStorageBaseDir(), safeBase, safeExt)
            else -> targetFile
        }
        val tmpFile = File(finalFile.parentFile, ".${finalFile.name}.${System.currentTimeMillis()}.tmp")
        val bytes = copyUriToOutput(srcUri) { FileOutputStream(tmpFile) }
        if (bytes <= 0L) {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
            return MoveResult(sourceUriString, sourceLyricsUriString, folderUriStr, failedReason = "Copy produced 0 bytes")
        }
        if (!tmpFile.renameTo(finalFile)) {
            if (finalFile.exists()) finalFile.delete()
            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
        }
        val deletedSrc = deleteUriQuietly(srcUri)
        val newLyricsUri = moveCompanionLyrics(
            sourceLyricsUriString,
            destTreeUriString = "",
            dirSegments = dirSegments,
            fileName = "${finalFile.nameWithoutExtension}.lrc"
        )
        return MoveResult(
            contentUri = Uri.fromFile(finalFile).toString(),
            lyricsUri = newLyricsUri,
            folderUri = folderUriStr,
            moved = deletedSrc,
            copiedOnly = !deletedSrc
        )
    }

    private fun moveCompanionLyrics(
        sourceLyricsUriString: String,
        destTreeUriString: String,
        dirSegments: List<String>,
        fileName: String
    ): String {
        if (sourceLyricsUriString.isBlank()) return ""
        val srcUri = runCatching { Uri.parse(sourceLyricsUriString) }.getOrNull() ?: return ""
        val text = runCatching {
            if (srcUri.scheme == "file") {
                srcUri.path?.let { File(it).takeIf { f -> f.exists() }?.readText(Charsets.UTF_8) }
            } else {
                context.contentResolver.openInputStream(srcUri)?.bufferedReader()?.use { it.readText() }
            }
        }.getOrNull().orEmpty()
        if (text.isBlank()) return sourceLyricsUriString
        val writtenUri = writeSidecarText(
            treeUriString = destTreeUriString,
            dirSegments = dirSegments,
            fileName = fileName,
            content = text,
            mimeType = "text/plain"
        )
        if (writtenUri.isNotBlank() && writtenUri != sourceLyricsUriString) {
            deleteUriQuietly(srcUri)
            return writtenUri
        }
        return sourceLyricsUriString
    }

    private fun copyUriToOutput(
        srcUri: Uri,
        openOut: () -> java.io.OutputStream?
    ): Long = runCatching {
        val input: InputStream = if (srcUri.scheme == "file") {
            FileInputStream(File(srcUri.path.orEmpty()))
        } else {
            context.contentResolver.openInputStream(srcUri) ?: return@runCatching 0L
        }
        input.use { inStream ->
            val out = openOut() ?: return@runCatching 0L
            out.use { outStream ->
                inStream.copyTo(outStream, bufferSize = 64 * 1024)
            }
        }
    }.getOrDefault(0L)

    fun deleteUriQuietly(uri: Uri): Boolean = runCatching {
        if (uri.scheme == "file") {
            val f = uri.path?.let { File(it) } ?: return@runCatching false
            !f.exists() || f.delete()
        } else {
            DocumentFile.fromSingleUri(context, uri)?.delete()
                ?: (DocumentsContract.deleteDocument(context.contentResolver, uri))
        }
    }.getOrDefault(false)

    fun writeSidecarText(
        treeUriString: String,
        dirSegments: List<String>,
        fileName: String,
        content: String,
        mimeType: String = "text/plain"
    ): String {
        if (content.isBlank()) return ""
        val safeName = UrlUtils.sanitizeSegment(fileName, "sidecar.txt")

        if (treeUriString.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull()
            val rootDoc = treeUri?.let { DocumentFile.fromTreeUri(context, it) }
            if (rootDoc != null && rootDoc.canWrite()) {
                val targetDir = getOrCreateSafSubdirectories(rootDoc, dirSegments) ?: return ""
                targetDir.findFile(safeName)?.delete()
                val doc = targetDir.createFile(mimeType, safeName) ?: return ""
                context.contentResolver.openOutputStream(doc.uri, "wt")?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                return doc.uri.toString()
            }
        }

        val baseDir = defaultAppStorageBaseDir()
        val targetDir = dirSegments.fold(baseDir) { acc, seg ->
            File(acc, UrlUtils.sanitizeSegment(seg, "Misc"))
        }
        if (!targetDir.exists()) targetDir.mkdirs()
        val outFile = File(targetDir, safeName)
        outFile.writeText(content, Charsets.UTF_8)
        return Uri.fromFile(outFile).toString()
    }

    suspend fun appendM3u8Entry(
        treeUriString: String,
        playlistName: String,
        trackTitle: String,
        durationSec: Int,
        relativePath: String
    ) = m3uMutex.withLock {
        val safePlaylist = UrlUtils.sanitizeSegment(playlistName, "SoundVault").ifBlank { "SoundVault" }
        val fileName = "$safePlaylist.m3u8"
        val normalizedPath = relativePath.trim()
        val entryLine = "#EXTINF:${durationSec.coerceAtLeast(0)},$trackTitle\n$normalizedPath\n"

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
                if (existingText.lines().any { it.trim() == normalizedPath }) return@withLock
                val updated = existingText + entryLine
                val target = existing ?: rootDoc.createFile("audio/x-mpegurl", fileName) ?: return@withLock
                context.contentResolver.openOutputStream(target.uri, "wt")?.use {
                    it.write(updated.toByteArray(Charsets.UTF_8))
                }
                return@withLock
            }
        }

        val baseDir = defaultAppStorageBaseDir()
        if (!baseDir.exists()) baseDir.mkdirs()
        val m3uFile = File(baseDir, fileName)
        val existingText = if (m3uFile.exists()) m3uFile.readText(Charsets.UTF_8) else "#EXTM3U\n"
        if (existingText.lines().none { it.trim() == normalizedPath }) {
            m3uFile.writeText(existingText + entryLine, Charsets.UTF_8)
        }
    }

    private fun copyFileToDocument(sourceFile: File, destUri: Uri): Long {
        return context.contentResolver.openOutputStream(destUri, "wt")?.use { out ->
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
