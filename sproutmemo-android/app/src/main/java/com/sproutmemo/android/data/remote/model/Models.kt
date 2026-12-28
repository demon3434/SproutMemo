package com.sproutmemo.android.data.remote.model

import com.google.gson.annotations.SerializedName

data class ApiResponse<T>(
    val code: Int = 200,
    val msg: String? = null,
    val data: T? = null
)

data class PaginatedData<T>(
    val items: List<T> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    @SerializedName("size") val page_size: Int = 10
) {
    val total_pages: Int get() = if (page_size > 0) (total + page_size - 1) / page_size else 1
}

data class TokenData(
    val access_token: String,
    val refresh_token: String,
    val token_type: String = "bearer"
)

data class UserDto(
    val id: String,
    val username: String,
    val nickname: String? = null,
    val role: String, // ADMIN, PARENT, STUDENT
    val is_active: Boolean = true,
    val enrollment_year: Int? = null,
    val semester_offset: Int? = null,
    val theme_id: Int? = null,
    val video_quality: String? = null,
    val bound_students: List<UserDto>? = null,
    val student_profile: StudentProfileDto? = null
)

data class StudentProfileDto(
    val enrollment_year: Int,
    val semester_offset: Int = 0
)

data class StageDto(
    val id: String,
    val name: String,
    val display_order: Int = 0,
    val is_active: Boolean = true
)

data class SemesterDto(
    val id: String,
    val name: String,
    val stage_id: String,
    val stage_name: String? = null,
    val display_order: Int = 0,
    val is_active: Boolean = true
)

data class SubjectDto(
    @SerializedName("id") val subject_id: String,
    val subject_name: String,
    val display_order: Int = 0,
    val is_active: Boolean = true
)

data class SemesterSubjectMappingDto(
    val id: String,
    val semester_id: String,
    val subject_id: String,
    val subject: SubjectDto? = null,
    val display_order: Int = 0
)

data class QuestionBookDto(
    val id: String,
    val name: String,
    val student_id: String? = null,
    val semester_id: String? = null,
    val subject_id: String? = null,
    val display_order: Int = 0,
    val is_active: Boolean = true
)

data class UpdateBookRequest(
    @SerializedName("name") val name: String? = null,
    @SerializedName("is_active") val is_active: Boolean? = null
)

data class UpdateProfileRequest(
    @SerializedName("password") val password: String? = null,
    @SerializedName("nickname") val nickname: String? = null,
    @SerializedName("semester_offset") val semester_offset: Int? = null,
    @SerializedName("theme_id") val theme_id: Int? = null,
    @SerializedName("video_quality") val video_quality: String? = null
)

data class UnitDto(
    val id: String,
    val name: String,
    val display_order: Int = 0
)

data class AttachmentRoleDto(
    val id: Int,
    val code: String,
    val name: String,
    val short_label: String,
    val color_token: String,
    val is_default: Boolean = false,
    val is_spoiler: Boolean = false,
    val sort_order: Int = 0
)

data class AttachmentDto(
    val id: String,
    val file_name: String? = null,
    val original_name: String? = null,
    val title: String? = null,
    val file_type: String? = null, // IMAGE, AUDIO, VIDEO
    val storage_path: String,
    val thumbnail_path: String? = null,
    val file_size: Long = 0L,
    val display_order: Int = 0,
    val role_id: Int? = null,
    val role: AttachmentRoleDto? = null
)

data class NoteDto(
    val id: String,
    val student_id: String,
    val stage_id: String,
    val semester_id: String,
    val subject_id: String,
    val stage_name: String? = null,
    val semester_name: String? = null,
    val subject_name: String? = null,
    val source_type: String, // BOOK, PAPER
    val question_source_id: String? = null,
    val question_source_name: String? = null,
    val paper_category: String? = null,
    val paper_category_name: String? = null,
    val source_paper_name: String? = null,
    val unit_code: String? = null,
    val unit_name: String? = null,
    val page_number: String? = null,
    val difficulty_stars: Int = 1,
    val mastery_level: String = "CLUELESS", // CLUELESS, PARTIAL, MASTERED
    val exclude_from_review: Boolean = false,
    val is_completed: Boolean = false,
    val auxiliary_text: String? = null,
    val answer_text: String? = null,
    val created_at: String? = null,
    val updated_at: String? = null,
    val attachments: List<AttachmentDto> = emptyList(),
    val review_log: ReviewLogDto? = null
) {
    val in_review_pool: Boolean
        get() = !exclude_from_review
}

data class ReviewLogDto(
    val duration_seconds: Double,
    val outcome_code: String,
    val new_mastery: String,
    val new_stars: Double,
    val created_at: String? = null
)

data class StatsOverviewDto(
    val review_pool_notes: Int = 0,
    val total_notes: Int = 0,
    val today_completed_notes: Int = 0,
    val mastery_clueless: Int = 0,
    val mastery_partial: Int = 0,
    val mastery_mastered: Int = 0,
    val subject_distribution: List<SubjectDistItemDto> = emptyList()
)

data class SubjectDistItemDto(
    val subject_name: String,
    val count: Int
)

data class RecentStatRowDto(
    val range: String,
    val review_count: Int = 0,
    val completed_count: Int = 0,
    val session_ratio: String = "0%",
    val total_questions: Int = 0,
    val correct_questions: Int = 0,
    val correct_ratio: String = "0%"
)

data class CountPresetDto(
    val code: String,
    val count_value: Int,
    val name: String,
    val sort_order: Int = 0
)

data class ReviewPresetDataDto(
    val strategies: List<Map<String, String>> = emptyList(),
    val count_presets: List<CountPresetDto> = emptyList(),
    val stats: StatsOverviewDto? = null
)

data class ReviewSessionDto(
    val id: String,
    val student_id: String,
    val semester_id: String? = null,
    val subject_id: String? = null,
    val semester_name: String? = null,
    val subject_name: String? = null,
    @SerializedName("strategy_code") val strategy: String,
    val target_count: Int = 0,
    val completed_count: Int = 0,
    val status: String, // IN_PROGRESS, COMPLETED, ABANDONED
    val created_at: String? = null,
    val notes: List<NoteDto>? = null
)

data class PaperCategoryDto(
    val code: String,
    val name: String,
    val sort_order: Int = 0
)

data class SubmitReviewItemRequest(
    @SerializedName("note_id") val noteId: String,
    @SerializedName("duration_seconds") val durationSeconds: Double,
    @SerializedName("outcome_code") val outcomeCode: String,
    @SerializedName("new_mastery") val newMastery: String,
    @SerializedName("new_stars") val newStars: Double,
    @SerializedName("exclude_from_review") val excludeFromReview: Boolean,
    @SerializedName("sequence_index") val sequenceIndex: Int
)

data class SttHostedModelDto(
    val id: String,
    val name: String,
    val version: String = "1.0",
    val engine_type: String = "offline_sensevoice",
    val badge: String = "",
    val description: String = "",
    val archive_name: String = "",
    val approx_size_mb: Int = 0,
    val size_bytes: Long = 0L,
    val sha256: String = "",
    val recommended: Boolean = false,
    val available_on_server: Boolean = false,
    val status: String = "missing",
    val download_progress: Int = 0,
    val error_message: String = "",
    val download_path: String = "",
    val file_updated_at: String = ""
)

data class SttStatusDataDto(
    val models: List<SttHostedModelDto> = emptyList()
)

data class SttSyncDataDto(
    val triggered: Boolean = false,
    val message: String = ""
)

data class AppUpdateLatestDto(
    val has_release: Boolean = false,
    val version_code: Long? = null,
    val version_name: String? = null,
    val package_name: String? = null,
    val abi_list: List<String> = emptyList(),
    val file_name: String? = null,
    val file_size: Long = 0L,
    val sha256: String? = null,
    val release_notes: String = "",
    val uploaded_at: String? = null,
    val download_url: String? = null
)

