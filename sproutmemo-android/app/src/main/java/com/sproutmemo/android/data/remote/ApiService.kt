package com.sproutmemo.android.data.remote

import com.sproutmemo.android.data.remote.model.*
import okhttp3.MultipartBody
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.*

interface ApiService {

    // ── Authentication ──
    @POST("auth/login")
    suspend fun login(
        @Body body: Map<String, String>
    ): Response<ApiResponse<Map<String, Any>>>

    @GET("auth/me")
    suspend fun getCurrentUser(): Response<ApiResponse<UserDto>>

    @PUT("auth/profile")
    suspend fun updateProfile(
        @Body body: UpdateProfileRequest
    ): Response<ApiResponse<UserDto>>

    // ── Metadata Dimensions ──
    @GET("stages")
    suspend fun getStages(
        @Query("only_active") onlyActive: Boolean = true
    ): Response<ApiResponse<PaginatedData<StageDto>>>

    @GET("semesters")
    suspend fun getSemesters(
        @Query("only_active") onlyActive: Boolean = true
    ): Response<ApiResponse<PaginatedData<SemesterDto>>>

    @GET("semester_settings/subjects")
    suspend fun getSemesterSubjects(
        @Query("semester_id") semesterId: String,
        @Query("only_active") onlyActive: Boolean = true
    ): Response<ApiResponse<PaginatedData<SemesterSubjectMappingDto>>>

    @GET("subjects")
    suspend fun getSubjects(
        @Query("only_active") onlyActive: Boolean = true
    ): Response<ApiResponse<PaginatedData<SubjectDto>>>

    @GET("system/units")
    suspend fun getUnits(): Response<ApiResponse<PaginatedData<UnitDto>>>

    // ── Question Books (习题册) ──
    @GET("source_books")
    suspend fun getQuestionBooks(
        @Query("semester_id") semesterId: String,
        @Query("subject_id") subjectId: String,
        @Query("student_id") studentId: String? = null,
        @Query("source_type") sourceType: String? = null,
        @Query("category_code") categoryCode: String? = null,
        @Query("unit_code") unitCode: String? = null,
        @Query("name_query") nameQuery: String? = null,
        @Query("only_active") onlyActive: Boolean = true,
        @Query("include_deleted") includeDeleted: Boolean = false
    ): Response<ApiResponse<PaginatedData<QuestionBookDto>>>

    @POST("source_books")
    suspend fun createQuestionBook(
        @Body body: Map<String, String?>
    ): Response<ApiResponse<QuestionBookDto>>

    @PUT("source_books/{id}")
    suspend fun updateQuestionBook(
        @Path("id") id: String,
        @Body body: UpdateBookRequest
    ): Response<ApiResponse<QuestionBookDto>>

    @POST("source_books/{id}/move")
    suspend fun moveQuestionBook(
        @Path("id") id: String,
        @Query("direction") direction: String
    ): Response<ApiResponse<Map<String, Any>>>

    @DELETE("source_books/{id}")
    suspend fun deleteQuestionBook(
        @Path("id") id: String
    ): Response<ApiResponse<Map<String, Any>>>

    // ── Notes (习题笔记) ──
    @GET("notes")
    suspend fun getNotes(
        @Query("page") page: Int = 1,
        @Query("size") pageSize: Int = 20,
        @Query("semester_id") semesterId: String? = null,
        @Query("subject_id") subjectId: String? = null,
        @Query("mastery_level") masteryLevel: String? = null,
        @Query("unit_code") unitCode: String? = null,
        @Query("source_type") sourceType: String? = null,
        @Query("question_source_id") questionSourceId: String? = null,
        @Query("paper_category") paperCategory: String? = null,
        @Query("difficulty_stars") difficultyStars: Int? = null,
        @Query("student_id") studentId: String? = null
    ): Response<ApiResponse<PaginatedData<NoteDto>>>

    @GET("system/paper-categories")
    suspend fun getPaperCategories(): Response<ApiResponse<PaginatedData<PaperCategoryDto>>>

    @GET("notes/attachment-roles")
    suspend fun getAttachmentRoles(): Response<ApiResponse<PaginatedData<AttachmentRoleDto>>>

    @Multipart
    @POST("notes")
    suspend fun createNote(
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
        @Part attachments: List<MultipartBody.Part>
    ): Response<ApiResponse<NoteDto>>

    @GET("notes/{id}")
    suspend fun getNoteDetail(
        @Path("id") id: String
    ): Response<ApiResponse<NoteDto>>

    @DELETE("notes/{id}")
    suspend fun deleteNote(
        @Path("id") id: String,
        @Header("X-Idempotency-Key") idempotencyKey: String? = null
    ): Response<ApiResponse<Map<String, Any>>>

    @Multipart
    @PUT("notes/{id}")
    suspend fun updateNote(
        @Path("id") id: String,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
        @Part attachments: List<MultipartBody.Part>
    ): Response<ApiResponse<NoteDto>>

    @POST("notes/{id}/attachments/{attachmentId}/rotate")
    suspend fun rotateNoteAttachment(
        @Path("id") id: String,
        @Path("attachmentId") attachmentId: String,
        @Body body: Map<String, Int>,
        @Header("X-Idempotency-Key") idempotencyKey: String? = null
    ): Response<ApiResponse<NoteDto>>

    // ── Stage-First Media Staging & Atomic Commit ──
    @POST("media/check")
    suspend fun checkMedia(
        @Body body: MediaCheckRequestDto
    ): Response<ApiResponse<MediaCheckResponseDto>>

    @Multipart
    @POST("media/upload")
    suspend fun uploadSingleMedia(
        @Part file: MultipartBody.Part,
        @Part("client_media_id") clientMediaId: RequestBody,
        @Part("file_type") fileType: RequestBody,
        @Part("sha256") sha256: RequestBody?,
        @Part("student_id") studentId: RequestBody?
    ): Response<ApiResponse<StagedMediaOutDto>>

    @POST("media/chunks/init")
    suspend fun initChunkedUpload(
        @Body body: ChunkInitRequestDto
    ): Response<ApiResponse<ChunkInitResponseDto>>

    @Multipart
    @PUT("media/chunks/{uploadId}/{chunkIndex}")
    suspend fun uploadMediaChunk(
        @Path("uploadId") uploadId: String,
        @Path("chunkIndex") chunkIndex: Int,
        @Part file: MultipartBody.Part
    ): Response<ApiResponse<ChunkUploadResponseDto>>

    @POST("media/chunks/{uploadId}/complete")
    suspend fun completeChunkedUpload(
        @Path("uploadId") uploadId: String,
        @Body body: ChunkCompleteRequestDto
    ): Response<ApiResponse<StagedMediaOutDto>>

    @POST("notes/commit")
    suspend fun commitCreateNote(
        @Header("X-Idempotency-Key") idempotencyKey: String,
        @Body body: NoteCommitCreateRequestDto
    ): Response<ApiResponse<NoteDto>>

    @PUT("notes/{id}/commit")
    suspend fun commitUpdateNote(
        @Path("id") id: String,
        @Header("X-Idempotency-Key") idempotencyKey: String,
        @Body body: NoteCommitUpdateRequestDto
    ): Response<ApiResponse<NoteDto>>

    @POST("notes/{id}/attachments/{attachmentId}/rotate")
    suspend fun commitRotateAttachment(
        @Path("id") id: String,
        @Path("attachmentId") attachmentId: String,
        @Header("X-Idempotency-Key") idempotencyKey: String,
        @Body body: RotateAttachmentRequestDto
    ): Response<ApiResponse<NoteDto>>

    // ── Daily Review (抽题复习) ──
    @GET("review/presets")
    suspend fun getReviewPresets(
        @Query("semester_id") semesterId: String? = null,
        @Query("student_id") studentId: String? = null
    ): Response<ApiResponse<ReviewPresetDataDto>>

    @GET("review/recent-stats")
    suspend fun getRecentReviewStats(
        @Query("student_id") studentId: String? = null
    ): Response<ApiResponse<List<RecentStatRowDto>>>

    @GET("review/preview")
    suspend fun generateReviewPreview(
        @Query("semester_id") semesterId: String,
        @Query("subject_id") subjectId: String? = null,
        @Query("unit_code") unitCode: Int? = null,
        @Query("strategy_code") strategyCode: String = "INTELLIGENT",
        @Query("count_preset_code") countPresetCode: String = "PRESET_10",
        @Query("student_id") studentId: String? = null
    ): Response<ApiResponse<List<NoteDto>>>

    @POST("review/session")
    suspend fun createReviewSession(
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<ApiResponse<ReviewSessionDto>>

    @GET("review/active-sessions")
    suspend fun getActiveReviewSession(
        @Query("student_id") studentId: String? = null
    ): Response<ApiResponse<ReviewSessionDto>>

    @GET("review/session/{session_id}")
    suspend fun getReviewSessionDetails(
        @Path("session_id") sessionId: String
    ): Response<ApiResponse<ReviewSessionDto>>

    @POST("review/session/{session_id}/submit")
    suspend fun submitReviewItem(
        @Path("session_id") sessionId: String,
        @Body request: SubmitReviewItemRequest
    ): Response<ApiResponse<ReviewSessionDto>>

    @POST("review/session/{session_id}/abandon")
    suspend fun abandonReviewSession(
        @Path("session_id") sessionId: String
    ): Response<ApiResponse<Map<String, Any>>>

    @GET("review/history")
    suspend fun getReviewHistory(
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0,
        @Query("subject_id") subjectId: String? = null,
        @Query("student_id") studentId: String? = null,
        @Query("year_month") yearMonth: String? = null
    ): Response<ApiResponse<PaginatedData<ReviewSessionDto>>>

    // ── Parent Operations (家长关联与配置) ──
    @GET("parent/children")
    suspend fun getBoundChildren(): Response<ApiResponse<PaginatedData<UserDto>>>

    @PUT("parent/children/{id}/semester_offset")
    suspend fun updateSemesterOffset(
        @Path("id") childId: String,
        @Body body: Map<String, Int>
    ): Response<ApiResponse<UserDto>>

    // ── On-device STT Model Hosting ──
    @GET("stt/status")
    suspend fun getSttStatus(): Response<ApiResponse<SttStatusDataDto>>

    @POST("stt/models/sync")
    suspend fun syncSttModels(): Response<ApiResponse<SttSyncDataDto>>

    // ── Android App Self-Update (public, no auth required) ──
    @GET("app-update/latest")
    suspend fun getLatestAppRelease(): Response<ApiResponse<AppUpdateLatestDto>>
}
