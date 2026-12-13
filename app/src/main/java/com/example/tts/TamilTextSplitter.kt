package com.example.tts

object TamilTextSplitter {
    private const val MAX_CHUNK_CHARS = 180

    fun splitIntoSentences(input: String): List<String> {
        val normalized = input
            .replace("\r\n", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val rawSegments = normalized
            .split(Regex("""(?<=[.!?।;:\n])\s*"""))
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
