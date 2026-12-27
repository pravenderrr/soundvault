package com.example.core

import android.content.Context
import android.os.Environment
import coil.Coil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class StorageBreakdown(
    val imageCacheBytes: Long = 0L,
    val tempCacheBytes: Long = 0L,
    val appAudioBytes: Long = 0L,
    val databaseBytes: Long = 0L,
    val isScanning: Boolean = false,
    val isClearing: Boolean = false
) {
    val totalBytes: Long
        get() = imageCacheBytes + tempCacheBytes + appAudioBytes + databaseBytes
}

/**
 * Non-destructive app storage measurement and cache cleaner.
 * Never deletes user audio files, Room database records, or active in-progress `.part` downloads.
 */
object StorageUtils {

    private const val COIL_CACHE_DIR_NAME = "coil_image_cache"
    private const val TEMP_DOWNLOAD_DIR_NAME = "dl_tmp"

    suspend fun computeBreakdown(context: Context): StorageBreakdown = withContext(Dispatchers.IO) {
        val imageCacheDir = File(context.cacheDir, COIL_CACHE_DIR_NAME)
        val imageBytes = folderSize(imageCacheDir)

        val tempBytes = context.cacheDir.listFiles().orEmpty()
            .filter { it.name != COIL_CACHE_DIR_NAME }
            .sumOf { folderSize(it) }

        val audioDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        val audioBytes = audioDir?.let { folderSize(it) } ?: 0L

        val dbFile = context.getDatabasePath("soundvault.db")
        val dbBytes = listOf(
            dbFile,
            File(dbFile.path + "-wal"),
            File(dbFile.path + "-shm")
        ).sumOf { if (it.exists() && it.isFile) it.length() else 0L }

        StorageBreakdown(
            imageCacheBytes = imageBytes,
            tempCacheBytes = tempBytes,
            appAudioBytes = audioBytes,
            databaseBytes = dbBytes
        )
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun clearImageCache(context: Context): Long = withContext(Dispatchers.IO) {
        val imageCacheDir = File(context.cacheDir, COIL_CACHE_DIR_NAME)
        val before = folderSize(imageCacheDir)
        runCatching {
            val loader = Coil.imageLoader(context)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        // Also sweep residual files inside the cache folder in case Coil disk cache was uninitialized
        deleteChildren(imageCacheDir, skipPartFiles = false)
        val after = folderSize(imageCacheDir)
        (before - after).coerceAtLeast(0L)
    }

    /**
     * Clears residual cache files while explicitly protecting active `.part` download files
     * so in-progress transfers are never corrupted.
     */
    suspend fun clearTempCache(context: Context, protectActiveDownloads: Boolean): Long = withContext(Dispatchers.IO) {
        val before = context.cacheDir.listFiles().orEmpty()
            .filter { it.name != COIL_CACHE_DIR_NAME }
            .sumOf { folderSize(it) }

        context.cacheDir.listFiles().orEmpty()
            .filter { it.name != COIL_CACHE_DIR_NAME }
            .forEach { child ->
                if (child.name == TEMP_DOWNLOAD_DIR_NAME) {
                    deleteChildren(child, skipPartFiles = protectActiveDownloads)
                } else if (child.isDirectory) {
                    deleteChildren(child, skipPartFiles = protectActiveDownloads)
                    if (child.listFiles().isNullOrEmpty()) {
                        runCatching { child.delete() }
                    }
                } else {
                    val isPart = child.name.endsWith(".part", ignoreCase = true)
                    if (!(protectActiveDownloads && isPart)) {
                        runCatching { child.delete() }
                    }
                }
            }

        val after = context.cacheDir.listFiles().orEmpty()
            .filter { it.name != COIL_CACHE_DIR_NAME }
            .sumOf { folderSize(it) }
        (before - after).coerceAtLeast(0L)
    }

    /**
     * Clears both Coil image caches and temporary download/app caches while keeping
     * active `.part` files intact whenever downloads are running.
     */
    suspend fun clearAllCaches(context: Context, protectActiveDownloads: Boolean): Long {
        val imgFreed = clearImageCache(context)
        val tmpFreed = clearTempCache(context, protectActiveDownloads)
        return imgFreed + tmpFreed
    }

    internal fun deleteChildren(dir: File, skipPartFiles: Boolean) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles().orEmpty().forEach { child ->
            if (child.isDirectory) {
                deleteChildren(child, skipPartFiles)
                if (child.listFiles().isNullOrEmpty()) {
                    runCatching { child.delete() }
                }
            } else {
                val isPart = child.name.endsWith(".part", ignoreCase = true)
                if (!(skipPartFiles && isPart)) {
                    runCatching { child.delete() }
                }
            }
        }
    }

    internal fun folderSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
