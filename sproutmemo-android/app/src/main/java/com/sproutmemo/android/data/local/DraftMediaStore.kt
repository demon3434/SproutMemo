package com.sproutmemo.android.data.local

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 管理笔记草稿的私有持久媒体目录与相机捕获临时文件。
 * 所有持久化副本存放在 `filesDir/note_drafts/`，避免受相册 `content://` 临时授权失效及 `cacheDir` 清理影响。
 */
object DraftMediaStore {
    private const val TAG = "DraftMediaStore"
    private const val ROOT_FOLDER = "note_drafts"
    private const val MEDIA_FOLDER = "media"
    private const val CAPTURES_FOLDER = "captures"

    fun getRootDir(context: Context): File = StorageDirs.noteDraftsDir(context)

    fun clearAllDrafts(context: Context) {
        clearAllDraftsInDir(getRootDir(context))
    }

    fun clearAllDraftsInDir(baseDir: File) {
        if (!baseDir.exists()) return
        baseDir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
    }

    fun sanitizeScopeKey(scopeKey: String): String {
        return scopeKey.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
    }

    fun getScopeDir(context: Context, scopeKey: String): File {
        return File(getRootDir(context), sanitizeScopeKey(scopeKey)).apply {
            if (!exists()) mkdirs()
        }
    }

    fun getMediaDir(context: Context, scopeKey: String): File {
        return File(getScopeDir(context, scopeKey), MEDIA_FOLDER).apply {
            if (!exists()) mkdirs()
        }
    }

    fun getCaptureDir(context: Context): File {
        return File(getRootDir(context), CAPTURES_FOLDER).apply {
            if (!exists()) mkdirs()
        }
    }

    fun createCaptureFile(context: Context, isVideo: Boolean): File {
        val dir = getCaptureDir(context)
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val suffix = UUID.randomUUID().toString().take(6)
        val ext = if (isVideo) "mp4" else "jpg"
        return File(dir, "CAP_${timeStamp}_$suffix.$ext").apply {
            try {
                if (!exists()) createNewFile()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to pre-create capture file: ${e.message}")
            }
        }
    }

    /**
     * 将任意本地 URI（`content://` 或外部 `file://`）复制保存至当前作用域的私有媒体目录。
     * 若源文件已位于该作用域媒体目录且存在，则直接复用。
     */
    fun persistToDraftMedia(
        context: Context,
        scopeKey: String,
        sourceUri: Uri,
        type: String,
        prefix: String = "ORIG"
    ): File? {
        val mediaDir = getMediaDir(context, scopeKey)
        if (sourceUri.scheme == "file") {
            val existing = sourceUri.path?.let { File(it) }
            if (existing != null && existing.exists() && existing.length() > 0L) {
                val isAlreadyOwned = try {
                    existing.canonicalFile.parentFile == mediaDir.canonicalFile
                } catch (_: Exception) {
                    false
                }
                if (isAlreadyOwned) {
                    return existing
                }
            }
        }

        val ext = resolveExtension(context, sourceUri, type)
        val shortId = UUID.randomUUID().toString().replace("-", "").take(12)
        val destFile = File(mediaDir, "${prefix}_$shortId.$ext")
        val tmpFile = File(mediaDir, "${prefix}_$shortId.$ext.tmp")

        return try {
            val inputStream = when (sourceUri.scheme?.lowercase()) {
                "file" -> {
                    val path = sourceUri.path ?: return null
                    val file = File(path)
                    if (!file.exists()) return null
                    FileInputStream(file)
                }
                "http", "https" -> return null
                else -> context.contentResolver.openInputStream(sourceUri)
            } ?: return null

            inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }

            if (!tmpFile.exists() || tmpFile.length() <= 0L) {
                tmpFile.delete()
                return null
            }

            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
            if (destFile.exists() && destFile.length() > 0L) destFile else null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist media from $sourceUri: ${e.message}", e)
            tmpFile.delete()
            null
        }
    }

    fun pruneUnreferencedFiles(context: Context, scopeKey: String, referencedPaths: Set<String>) {
        val mediaDir = getMediaDir(context, scopeKey)
        if (!mediaDir.exists()) return
        val canonicalKeep = referencedPaths.mapNotNull { path ->
            try {
                File(path).canonicalPath
            } catch (_: Exception) {
                null
            }
        }.toSet()
        mediaDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val canonical = try {
                    file.canonicalPath
                } catch (_: Exception) {
                    file.absolutePath
                }
                if (canonical !in canonicalKeep) {
                    file.delete()
                }
            }
        }
    }

    fun cleanupScope(context: Context, scopeKey: String) {
        val scopeDir = File(getRootDir(context), sanitizeScopeKey(scopeKey))
        if (scopeDir.exists()) {
            scopeDir.deleteRecursively()
        }
    }

    fun deleteOwnedFileIfExists(context: Context, uri: Uri?) {
        if (uri == null) return
        if (uri.scheme == "content" && uri.authority == "com.sproutmemo.android.fileprovider") {
            try {
                context.contentResolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            return
        }
        if (uri.scheme != "file") return
        val path = uri.path ?: return
        val file = File(path)
        if (!file.exists()) return
        try {
            val rootCanonical = getRootDir(context).canonicalPath
            val cacheCanonical = context.cacheDir.canonicalPath
            val fileCanonical = file.canonicalPath
            if (fileCanonical.startsWith(rootCanonical) || fileCanonical.startsWith(cacheCanonical)) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun resolveExtension(context: Context, uri: Uri, type: String): String {
        val mime = try {
            if (uri.scheme == "content") context.contentResolver.getType(uri) else null
        } catch (_: Exception) {
            null
        }
        val fromMime = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            ?.lowercase(Locale.US)
            ?.takeIf { it.isNotBlank() }
        if (fromMime != null) {
            return if (fromMime == "jpeg") "jpg" else fromMime
        }

        val candidate = uri.lastPathSegment
            ?.substringAfterLast('/', "")
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.US)
            ?.takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
        if (candidate != null) {
            return if (candidate == "jpeg") "jpg" else candidate
        }

        return when (type) {
            "image" -> "jpg"
            "video" -> "mp4"
            else -> "m4a"
        }
    }
}
