package com.sproutmemo.android.ui.components.voice

data class MergedVoiceText(
    val text: String,
    val cursorOffset: Int
)

private val ALL_PUNCTUATION = setOf(
    '。', '！', '？', '，', '、', '；', '：', '～', '…',
    '.', ',', '!', '?', ';', ':', '~', '—', '-'
)

private val ASCII_PUNCTUATION = setOf('.', ',', '!', '?', ';', ':')
private val TRAILING_SENTENCE_PUNCTUATION = setOf('。', '！', '？', '，', '、', '.', ',', '!', '?', ';', '；', ':', '：')

private fun Char.isAsciiAlphaNum(): Boolean =
    (this in 'a'..'z') || (this in 'A'..'Z') || (this in '0'..'9')

private fun stripTitleTrailingPeriod(text: String): String {
    val stripped = text.trimEnd { it == '。' || it == '.' }
    return stripped.ifBlank { text }
}

/**
 * Smart cursor-aware text merger with punctuation and spacing normalization.
 */
fun smartMergeVoiceText(
    existing: String,
    incoming: String,
    isTitleLike: Boolean = false,
    insertOffset: Int? = null
): MergedVoiceText {
    val rawIncoming = incoming.trim()
    if (rawIncoming.isEmpty()) {
        val safeCursor = (insertOffset ?: existing.length).coerceIn(0, existing.length)
        return MergedVoiceText(existing, safeCursor)
    }

    if (insertOffset != null && insertOffset in 0 until existing.length) {
        val before = existing.substring(0, insertOffset)
        val after = existing.substring(insertOffset)
        var piece = rawIncoming

        if (before.isNotEmpty() && before.last() in ALL_PUNCTUATION) {
            piece = piece.trimStart { it in ALL_PUNCTUATION }
        }
        if (after.isNotEmpty() && after.first() in ALL_PUNCTUATION) {
            piece = piece.trimEnd { it in ALL_PUNCTUATION }
        }
        if (piece.isEmpty()) {
            return MergedVoiceText(existing, insertOffset)
        }

        val prefixSpace = if (
            before.isNotEmpty() &&
            before.last().isAsciiAlphaNum() &&
            piece.first().isAsciiAlphaNum()
        ) " " else ""

        val suffixSpace = if (
            after.isNotEmpty() &&
            piece.last().isAsciiAlphaNum() &&
            after.first().isAsciiAlphaNum()
        ) " " else ""

        val inserted = prefixSpace + piece + suffixSpace
        val merged = before + inserted + after
        return MergedVoiceText(merged, before.length + inserted.length)
    }

    if (existing.isBlank()) {
        val finalIncoming = if (isTitleLike) stripTitleTrailingPeriod(rawIncoming) else rawIncoming
        return MergedVoiceText(finalIncoming, finalIncoming.length)
    }

    val trimmedBase = existing.trimEnd(' ', '\t')
    val lastChar = trimmedBase.last()
    var piece = rawIncoming.trimStart { it in setOf('，', ',', '。', '.', '、', '；', ';') }
    if (piece.isEmpty()) {
        return MergedVoiceText(existing, existing.length)
    }
    if (isTitleLike) {
        piece = stripTitleTrailingPeriod(piece)
    }

    val merged = when {
        lastChar == '\n' -> trimmedBase + piece
        lastChar in ALL_PUNCTUATION -> {
            val needSpace = lastChar in ASCII_PUNCTUATION && piece.first().isAsciiAlphaNum()
            if (needSpace) "$trimmedBase $piece" else "$trimmedBase$piece"
        }
        isTitleLike -> "$trimmedBase $piece"
        lastChar.isAsciiAlphaNum() && piece.first().isAsciiAlphaNum() -> "$trimmedBase $piece"
        else -> "$trimmedBase，$piece"
    }

    return MergedVoiceText(merged, merged.length)
}

/**
 * Light cleanup for voice-entered page numbers: trims whitespace, removes trailing punctuation,
 * and collapses stray spaces between 'P'/'p' prefix and digits.
 */
fun cleanVoicePageNumber(raw: String): String {
    val trimmed = raw.trim()
        .trimEnd { it in TRAILING_SENTENCE_PUNCTUATION || it.isWhitespace() }
        .replace(Regex("\\s+"), " ")
    return trimmed.replace(Regex("(?i)^p\\s*\\.?\\s*(\\d+)"), "P.$1")
}

/**
 * Appends transcribed search keywords to an existing query without trailing sentence punctuation.
 */
fun appendVoiceSearchQuery(existing: String, incoming: String): String {
    val cleaned = incoming.trim()
        .trimEnd { it in TRAILING_SENTENCE_PUNCTUATION || it.isWhitespace() }
    if (cleaned.isEmpty()) return existing
    val base = existing.trimEnd()
    return if (base.isEmpty()) cleaned else "$base $cleaned"
}

