package com.example.tts

data class SpeechSegment(
    val text: String,
    val pauseAfterMs: Long = 220L
)

object TamilTextSplitter {
    private const val MAX_CHUNK_CHARS = 180

    fun splitIntoSentences(input: String): List<String> {
        val normalized = input
            .replace("\r\n", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val rawSegments = normalized
            .split(Regex("""(?:(?<=[.!?।;\n])|(?<=:)(?!\d))\s*"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val result = mutableListOf<String>()
        for (segment in rawSegments) {
            if (segment.length <= MAX_CHUNK_CHARS) {
                result.add(segment)
            } else {
                result.addAll(splitLongClause(segment))
            }
        }
        return result
    }

    /**
     * Splits input into natural speech segments with pause durations and normalizes
     * each segment (spoken Tamil conversion, numbers, English words, unsupported symbols).
     */
    fun splitIntoSegments(input: String, spokenStyle: Boolean = true): List<SpeechSegment> {
        val normalized = input
            .replace("\r\n", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val rawSentences = normalized
            .split(Regex("""(?:(?<=[.!?।;\n])|(?<=:)(?!\d))\s*"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val segments = mutableListOf<SpeechSegment>()
        for (sentence in rawSentences) {
            val endPause = when (sentence.lastOrNull()) {
                '?', '!' -> 310L
                ',', ';', ':' -> 140L
                else -> 250L
            }
            val clauses = if (sentence.length <= MAX_CHUNK_CHARS && !sentence.contains(',')) {
                listOf(sentence)
            } else {
                splitByCommaAndLength(sentence)
            }
            for ((idx, clause) in clauses.withIndex()) {
                val cleanText = TamilTextNormalizer.normalizeForTts(clause, spokenStyle = spokenStyle)
                if (cleanText.isNotEmpty()) {
                    val pauseMs = if (idx < clauses.lastIndex) 130L else endPause
                    segments.add(SpeechSegment(text = cleanText, pauseAfterMs = pauseMs))
                }
            }
        }
        return segments
    }

    private fun splitByCommaAndLength(clause: String): List<String> {
        val commaParts = clause.split(Regex("""(?<=,)\s+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val result = mutableListOf<String>()
        for (part in commaParts) {
            if (part.length <= MAX_CHUNK_CHARS) {
                result.add(part)
            } else {
                result.addAll(splitLongClause(part))
            }
        }
        return result
    }

    private fun splitLongClause(clause: String): List<String> {
        val parts = mutableListOf<String>()
        val subClauses = clause.split(Regex("""(?<=,)\s+"""))
        var current = StringBuilder()

        for (sub in subClauses) {
            if (sub.length > MAX_CHUNK_CHARS) {
                if (current.isNotEmpty()) {
                    parts.add(current.toString().trim())
                    current = StringBuilder()
                }
                val words = sub.split(Regex("""\s+"""))
                for (word in words) {
                    if (current.length + word.length + 1 > MAX_CHUNK_CHARS && current.isNotEmpty()) {
                        parts.add(current.toString().trim())
                        current = StringBuilder()
                    }
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(word)
                }
            } else {
                if (current.length + sub.length + 1 > MAX_CHUNK_CHARS && current.isNotEmpty()) {
                    parts.add(current.toString().trim())
                    current = StringBuilder()
                }
                if (current.isNotEmpty()) current.append(' ')
                current.append(sub)
            }
        }
        if (current.isNotEmpty()) {
            parts.add(current.toString().trim())
        }
        return parts
    }
}
