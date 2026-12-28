package com.sproutmemo.android.data.sync

import com.google.gson.Gson
import com.sproutmemo.android.data.remote.ApiService
import com.sproutmemo.android.data.remote.model.ChunkCompleteRequestDto
import com.sproutmemo.android.data.remote.model.ChunkInitRequestDto
import com.sproutmemo.android.data.remote.model.MediaCheckRequestDto
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import retrofit2.Response
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

class MediaStageHttpException(
    val httpCode: Int,
    override val message: String
) : Exception(message)

class MediaStageMissingFileException(
    override val message: String
) : Exception(message)

internal class MediaStageUploader {
    companion object {
        const val SINGLE_UPLOAD_MAX_BYTES = 2L * 1024L * 1024L
        const val CHUNK_SIZE_BYTES = 2L * 1024L * 1024L
        private const val IO_BUFFER_SIZE = 65_536
        private val gson = Gson()

        fun computeFileSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(IO_BUFFER_SIZE)
            FileInputStream(file).use { fis ->
                while (true) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun extractErrorMessage(res: Response<*>, fallback: String): String {
            return try {
                val raw = res.errorBody()?.string()
                if (!raw.isNullOrBlank()) {
                    val map = gson.fromJson(raw, Map::class.java)
                    (map["msg"] as? String) ?: (map["detail"] as? String) ?: fallback
                } else {
                    fallback
                }
            } catch (_: Exception) {
                fallback
            }
        }
    }

    suspend fun stageMediaItem(
        uploadApi: ApiService,
        targetStudentId: String,
        initialItem: OutboxMediaItem,
        taskMediaDir: File,
        transcodeVideoFn: (srcFile: File, quality: String, outDir: File) -> File?,
        onItemCheckpoint: (OutboxMediaItem) -> Unit
    ): OutboxMediaItem {
        if (!initialItem.stagedMediaId.isNullOrBlank() && initialItem.stageState == MediaStageState.STAGED) {
            return initialItem
        }

        var item = initialItem
        val normalizedId = OutboxMediaIdPolicy.normalizeClientMediaId(item.clientMediaId)
        val normalizedName = OutboxMediaIdPolicy.normalizeOriginalName(item.originalName)
        if (normalizedId != item.clientMediaId || normalizedName != item.originalName) {
            item = item.copy(clientMediaId = normalizedId, originalName = normalizedName)
            onItemCheckpoint(item)
        }
        var file = File(item.localPath)
        if (!file.exists() || !file.isFile) {
            throw MediaStageMissingFileException("本地附件已丢失：${item.originalName}")
        }

        // 1. Transcode video if handed off prior to compression
        if (item.needsTranscode && item.fileType.equals("VIDEO", ignoreCase = true)) {
            item = item.copy(stageState = MediaStageState.TRANSCODING)
            onItemCheckpoint(item)
            val compressed = transcodeVideoFn(file, item.targetVideoQuality ?: "720p", taskMediaDir)
            if (compressed != null && compressed.exists() && compressed.length() > 0L) {
                if (compressed.absolutePath != file.absolutePath && file.parentFile?.absolutePath == taskMediaDir.absolutePath) {
                    runCatching { file.delete() }
                }
                file = compressed
                item = item.copy(
                    localPath = compressed.absolutePath,
                    originalName = OutboxMediaIdPolicy.normalizeOriginalName(compressed.name),
                    fileSize = compressed.length(),
                    totalBytes = compressed.length(),
                    sha256 = null,
                    needsTranscode = false,
                    stageState = MediaStageState.UPLOADING
                )
            } else {
                item = item.copy(
                    needsTranscode = false,
                    fileSize = file.length(),
                    totalBytes = file.length(),
                    stageState = MediaStageState.UPLOADING
                )
            }
            onItemCheckpoint(item)
        } else {
            val len = file.length()
            item = item.copy(
                fileSize = len,
                totalBytes = len,
                stageState = MediaStageState.UPLOADING
            )
            onItemCheckpoint(item)
        }

        val fileSize = file.length()
        val sha256 = item.sha256?.takeIf { it.isNotBlank() } ?: computeFileSha256(file)
        if (sha256 != item.sha256) {
            item = item.copy(sha256 = sha256, fileSize = fileSize, totalBytes = fileSize)
            onItemCheckpoint(item)
        }

        // 2. Student-scoped SHA-256 instant check / dedup
        val checkRes = uploadApi.checkMedia(
            MediaCheckRequestDto(
                client_media_id = item.clientMediaId,
                sha256 = sha256,
                file_size = fileSize,
                file_type = item.fileType,
                original_name = item.originalName,
                student_id = targetStudentId.ifBlank { null }
            )
        )
        if (!checkRes.isSuccessful) {
            throw MediaStageHttpException(checkRes.code(), extractErrorMessage(checkRes, "媒体校验失败 (${checkRes.code()})"))
        }
        val checkData = checkRes.body()?.data
        if (checkRes.body()?.code == 200 && checkData?.hit == true && !checkData.staged_media_id.isNullOrBlank()) {
            val done = item.copy(
                stagedMediaId = checkData.staged_media_id,
                uploadedBytes = fileSize,
                totalBytes = fileSize,
                stageState = MediaStageState.STAGED
            )
            onItemCheckpoint(done)
            return done
        }

        // 3. Single-shot stream upload for <= 2MB, chunked resume for > 2MB
        return if (fileSize <= SINGLE_UPLOAD_MAX_BYTES) {
            uploadSingle(uploadApi, targetStudentId, item, file, fileSize, sha256, onItemCheckpoint)
        } else {
            uploadChunked(uploadApi, targetStudentId, item, file, fileSize, sha256, onItemCheckpoint)
        }
    }

    private suspend fun uploadSingle(
        uploadApi: ApiService,
        targetStudentId: String,
        item: OutboxMediaItem,
        file: File,
        fileSize: Long,
        sha256: String,
        onItemCheckpoint: (OutboxMediaItem) -> Unit
    ): OutboxMediaItem {
        val textPlain = "text/plain".toMediaTypeOrNull()
        val mediaMime = mimeTypeFor(item.fileType, file.name).toMediaTypeOrNull()
        val reqBody = StreamingSliceRequestBody(
            file = file,
            offset = 0L,
            length = fileSize,
            mediaType = mediaMime
        ) { deltaWritten ->
            onItemCheckpoint(item.copy(uploadedBytes = deltaWritten.coerceAtMost(fileSize), totalBytes = fileSize))
        }
        val part = MultipartBody.Part.createFormData("file", item.originalName, reqBody)
        val res = uploadApi.uploadSingleMedia(
            file = part,
            clientMediaId = item.clientMediaId.toRequestBody(textPlain),
            fileType = item.fileType.toRequestBody(textPlain),
            sha256 = sha256.toRequestBody(textPlain),
            studentId = targetStudentId.takeIf { it.isNotBlank() }?.toRequestBody(textPlain)
        )
        if (!res.isSuccessful || res.body()?.code != 200 || res.body()?.data == null) {
            throw MediaStageHttpException(res.code(), extractErrorMessage(res, "媒体上传失败 (${res.code()})"))
        }
        val staged = res.body()!!.data!!
        val done = item.copy(
            stagedMediaId = staged.staged_media_id,
            uploadedBytes = fileSize,
            totalBytes = fileSize,
            stageState = MediaStageState.STAGED
        )
        onItemCheckpoint(done)
        return done
    }

    private suspend fun uploadChunked(
        uploadApi: ApiService,
        targetStudentId: String,
        initialItem: OutboxMediaItem,
        file: File,
        fileSize: Long,
        sha256: String,
        onItemCheckpoint: (OutboxMediaItem) -> Unit
    ): OutboxMediaItem {
        var item = initialItem
        val totalChunks = ((fileSize + CHUNK_SIZE_BYTES - 1L) / CHUNK_SIZE_BYTES).toInt().coerceAtLeast(1)
        val initRes = uploadApi.initChunkedUpload(
            ChunkInitRequestDto(
                client_media_id = item.clientMediaId,
                sha256 = sha256,
                file_size = fileSize,
                file_type = item.fileType,
                original_name = item.originalName,
                total_chunks = totalChunks,
                student_id = targetStudentId.ifBlank { null }
            )
        )
        if (!initRes.isSuccessful || initRes.body()?.code != 200 || initRes.body()?.data == null) {
            throw MediaStageHttpException(initRes.code(), extractErrorMessage(initRes, "初始化分片上传失败 (${initRes.code()})"))
        }
        val initData = initRes.body()!!.data!!
        if (initData.already_staged && initData.staged_media_id.isNotBlank()) {
            val done = item.copy(
                stagedMediaId = initData.staged_media_id,
                uploadId = initData.upload_id,
                uploadedBytes = fileSize,
                totalBytes = fileSize,
                stageState = MediaStageState.STAGED
            )
            onItemCheckpoint(done)
            return done
        }

        val uploadId = initData.upload_id
        val received = initData.received_chunks.toMutableSet()
        item = item.copy(
            uploadId = uploadId,
            stagedMediaId = null,
            uploadedBytes = receivedChunkBytes(received, totalChunks, fileSize),
            totalBytes = fileSize
        )
        onItemCheckpoint(item)

        val octetMime = "application/octet-stream".toMediaTypeOrNull()
        for (chunkIndex in 0 until totalChunks) {
            if (chunkIndex in received) continue
            val offset = chunkIndex.toLong() * CHUNK_SIZE_BYTES
            val len = minOf(CHUNK_SIZE_BYTES, fileSize - offset)
            val baseBytes = receivedChunkBytes(received, totalChunks, fileSize)
            val chunkBody = StreamingSliceRequestBody(
                file = file,
                offset = offset,
                length = len,
                mediaType = octetMime
            ) { writtenInChunk ->
                val approx = (baseBytes + writtenInChunk).coerceAtMost(fileSize)
                onItemCheckpoint(item.copy(uploadedBytes = approx))
            }
            val part = MultipartBody.Part.createFormData("file", "$chunkIndex.part", chunkBody)
            val putRes = uploadApi.uploadMediaChunk(uploadId, chunkIndex, part)
            if (!putRes.isSuccessful || putRes.body()?.code != 200) {
                throw MediaStageHttpException(putRes.code(), extractErrorMessage(putRes, "分片 $chunkIndex 上传失败 (${putRes.code()})"))
            }
            received.add(chunkIndex)
            val nextBytes = receivedChunkBytes(received, totalChunks, fileSize)
            item = item.copy(uploadedBytes = nextBytes)
            onItemCheckpoint(item)
        }

        val completeRes = uploadApi.completeChunkedUpload(uploadId, ChunkCompleteRequestDto(sha256 = sha256))
        if (!completeRes.isSuccessful || completeRes.body()?.code != 200 || completeRes.body()?.data == null) {
            throw MediaStageHttpException(completeRes.code(), extractErrorMessage(completeRes, "合并分片校验失败 (${completeRes.code()})"))
        }
        val completed = completeRes.body()!!.data!!
        val finalItem = item.copy(
            stagedMediaId = completed.staged_media_id,
            uploadedBytes = fileSize,
            totalBytes = fileSize,
            stageState = MediaStageState.STAGED
        )
        onItemCheckpoint(finalItem)
        return finalItem
    }

    private fun receivedChunkBytes(received: Set<Int>, totalChunks: Int, fileSize: Long): Long {
        var sum = 0L
        for (idx in received) {
            if (idx < 0 || idx >= totalChunks) continue
            val start = idx.toLong() * CHUNK_SIZE_BYTES
            val len = minOf(CHUNK_SIZE_BYTES, fileSize - start)
            if (len > 0L) sum += len
        }
        return sum.coerceAtMost(fileSize)
    }

    private fun mimeTypeFor(fileType: String, fileName: String): String {
        val lower = fileName.lowercase()
        return when (fileType.uppercase()) {
            "IMAGE" -> if (lower.endsWith(".png")) "image/png" else "image/jpeg"
            "VIDEO" -> "video/mp4"
            "AUDIO" -> if (lower.endsWith(".mp3")) "audio/mpeg" else "audio/mp4"
            else -> "application/octet-stream"
        }
    }

    private class StreamingSliceRequestBody(
        private val file: File,
        private val offset: Long,
        private val length: Long,
        private val mediaType: okhttp3.MediaType?,
        private val onProgress: (Long) -> Unit
    ) : RequestBody() {
        override fun contentType(): okhttp3.MediaType? = mediaType
        override fun contentLength(): Long = length

        override fun writeTo(sink: BufferedSink) {
            val buffer = ByteArray(IO_BUFFER_SIZE)
            var remaining = length
            var totalWritten = 0L
            var lastEmit = 0L
            FileInputStream(file).use { fis ->
                if (offset > 0L) {
                    var skipped = 0L
                    while (skipped < offset) {
                        val s = fis.skip(offset - skipped)
                        if (s <= 0L) break
                        skipped += s
                    }
                }
                while (remaining > 0L) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = fis.read(buffer, 0, toRead)
                    if (read <= 0) break
                    sink.write(buffer, 0, read)
                    remaining -= read
                    totalWritten += read
                    if (totalWritten - lastEmit >= IO_BUFFER_SIZE || remaining == 0L) {
                        lastEmit = totalWritten
                        onProgress(totalWritten)
                    }
                }
            }
        }
    }
}

