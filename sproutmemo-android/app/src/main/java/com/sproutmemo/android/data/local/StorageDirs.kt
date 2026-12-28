package com.sproutmemo.android.data.local

import android.content.Context
import java.io.File

/**
 * Android 端物理存储目录分层与清理统一入口。
 *
 * - L1（设备级永久区）：`filesDir/stt_models/` —— 退登/换号/切服 100% 保留。
 * - L3（会话用户草稿区）：`filesDir/note_drafts/` —— 仅在确认清理草稿后清空。
 * - L3（用户临时媒体缓存）：`cacheDir/user_scoped/` —— 退登/换号/切服全量清空，并兼容扫除历史根目录散落临时文件。
 */
object StorageDirs {
    const val STT_MODELS_DIR_NAME = "stt_models"
    const val SERVER_SCOPED_DIR_NAME = "server_scoped"
    const val APP_UPDATES_DIR_NAME = "app_updates"
    const val NOTE_DRAFTS_DIR_NAME = "note_drafts"
    const val NOTE_OUTBOX_DIR_NAME = "note_outbox"
    const val METADATA_CACHE_DIR_NAME = "session_metadata_cache"
    const val USER_SCOPED_DIR_NAME = "user_scoped"
    private const val LEGACY_EDITED_IMAGES_DIR = "edited_images"

    private val LEGACY_TEMP_MEDIA_PREFIXES = listOf(
        "REC_",
        "VID_",
        "temp_VID_",
        "IMG_",
        "AUD_",
        "DL_",
        "CAP_"
    )

    private val LEGACY_TEMP_MEDIA_SUFFIXES = listOf(
        ".m4a",
        ".tmp"
    )

    /** L1：离线语音模型根目录（`filesDir/stt_models`）。 */
    fun sttModelsDir(filesDir: File): File = ensureDir(File(filesDir, STT_MODELS_DIR_NAME))

    fun sttModelsDir(context: Context): File = sttModelsDir(context.filesDir)

    /** L2：服务器公共客户端更新包缓存目录（`cacheDir/server_scoped/app_updates`）。 */
    fun appUpdatesCacheDir(cacheDir: File): File =
        ensureDir(File(File(cacheDir, SERVER_SCOPED_DIR_NAME), APP_UPDATES_DIR_NAME))

    fun appUpdatesCacheDir(context: Context): File = appUpdatesCacheDir(context.cacheDir)

    fun clearAppUpdatesCache(cacheDir: File) {
        val dir = File(File(cacheDir, SERVER_SCOPED_DIR_NAME), APP_UPDATES_DIR_NAME)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    fun clearAppUpdatesCache(context: Context) {
        clearAppUpdatesCache(context.cacheDir)
    }

    /** L3：笔记草稿根目录（`filesDir/note_drafts`）。 */
    fun noteDraftsDir(filesDir: File): File = ensureDir(File(filesDir, NOTE_DRAFTS_DIR_NAME))

    fun noteDraftsDir(context: Context): File = noteDraftsDir(context.filesDir)

    /** L3：离线提交队列与托管媒体根目录（`filesDir/note_outbox`）。 */
    fun noteOutboxDir(filesDir: File): File = ensureDir(File(filesDir, NOTE_OUTBOX_DIR_NAME))

    fun noteOutboxDir(context: Context): File = noteOutboxDir(context.filesDir)

    fun clearNoteOutbox(filesDir: File) {
        val dir = File(filesDir, NOTE_OUTBOX_DIR_NAME)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    fun clearNoteOutbox(context: Context) {
        clearNoteOutbox(context.filesDir)
    }

    /** L3：离线元数据磁盘快照目录（`filesDir/session_metadata_cache`）。 */
    fun metadataCacheDir(filesDir: File): File = ensureDir(File(filesDir, METADATA_CACHE_DIR_NAME))

    fun metadataCacheDir(context: Context): File = metadataCacheDir(context.filesDir)

    fun clearMetadataCache(filesDir: File) {
        val dir = File(filesDir, METADATA_CACHE_DIR_NAME)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    fun clearMetadataCache(context: Context) {
        clearMetadataCache(context.filesDir)
    }

    /** L3：用户隐私临时媒体与裁剪输出目录（`cacheDir/user_scoped`）。 */
    fun userMediaCacheDir(cacheDir: File): File = ensureDir(File(cacheDir, USER_SCOPED_DIR_NAME))

    fun userMediaCacheDir(context: Context): File = userMediaCacheDir(context.cacheDir)

    /**
     * 清理 L3 用户临时媒体缓存（整目录清空 `user_scoped/`、`edited_images/` + 扫尾历史散落于 `cacheDir` 根目录的临时媒体文件）。
     * 严禁触碰 `filesDir/stt_models/` 与 ExoPlayer / Coil 独立缓存目录（各自交由专用方法清空）。
     */
    fun clearUserScopedMedia(cacheDir: File) {
        val scopedDir = File(cacheDir, USER_SCOPED_DIR_NAME)
        if (scopedDir.exists()) {
            scopedDir.deleteRecursively()
        }
        val legacyEdited = File(cacheDir, LEGACY_EDITED_IMAGES_DIR)
        if (legacyEdited.exists()) {
            legacyEdited.deleteRecursively()
        }
        sweepLegacyRootTempFiles(cacheDir)
    }

    fun clearUserScopedMedia(context: Context) {
        clearUserScopedMedia(context.cacheDir)
    }

    private fun sweepLegacyRootTempFiles(cacheDir: File) {
        val children = cacheDir.listFiles() ?: return
        children.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            val matchesPrefix = LEGACY_TEMP_MEDIA_PREFIXES.any { name.startsWith(it) }
            val matchesSuffix = LEGACY_TEMP_MEDIA_SUFFIXES.any { name.endsWith(it) }
            if (matchesPrefix || matchesSuffix) {
                runCatching { file.delete() }
            }
        }
    }

    private fun ensureDir(dir: File): File {
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }
}

