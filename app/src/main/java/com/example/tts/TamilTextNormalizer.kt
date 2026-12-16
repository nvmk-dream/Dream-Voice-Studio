package com.example.tts

/**
 * 100% offline Tamil text normalizer for MMS-Tam VITS TTS.
 * Expands numbers (including '8' which is absent from MMS-Tam tokens.txt),
 * currency, percentages, missing Grantha characters (ஸ்ரீ, ஃ), common English words,
 * and optionally converts formal written Tamil into natural colloquial spoken Tamil (பேச்சு வழக்கு).
 */
object TamilTextNormalizer {

    private val TAMIL_DIGITS = mapOf(
        '௦' to '0', '௧' to '1', '௨' to '2', '௩' to '3', '௪' to '4',
        '௫' to '5', '௬' to '6', '௭' to '7', '௮' to '8', '௯' to '9'
    )

    private val EXACT_SPOKEN_MAP: List<Pair<Regex, String>> = listOf(
        Regex("""(?<![\p{IsTamil}])மிகவும்(?![\p{IsTamil}])""") to "ரொம்ப",
        Regex("""(?<![\p{IsTamil}])நன்றாக(?![\p{IsTamil}])""") to "நல்லா",
        Regex("""(?<![\p{IsTamil}])என்னுடைய(?![\p{IsTamil}])""") to "என்னோட",
        Regex("""(?<![\p{IsTamil}])உன்னுடைய(?![\p{IsTamil}])""") to "உன்னோட",
        Regex("""(?<![\p{IsTamil}])உங்களுடைய(?![\p{IsTamil}])""") to "உங்களோட",
        Regex("""(?<![\p{IsTamil}])எங்களுடைய(?![\p{IsTamil}])""") to "எங்களோட",
        Regex("""(?<![\p{IsTamil}])நம்முடைய(?![\p{IsTamil}])""") to "நம்மளோட",
        Regex("""(?<![\p{IsTamil}])அவனுடைய(?![\p{IsTamil}])""") to "அவனோட",
        Regex("""(?<![\p{IsTamil}])அவளுடைய(?![\p{IsTamil}])""") to "அவளோட",
        Regex("""(?<![\p{IsTamil}])அவருடைய(?![\p{IsTamil}])""") to "அவரோட",
        Regex("""(?<![\p{IsTamil}])என்னால்(?![\p{IsTamil}])""") to "என்னால",
        Regex("""(?<![\p{IsTamil}])உன்னால்(?![\p{IsTamil}])""") to "உன்னால",
        Regex("""(?<![\p{IsTamil}])அவர்களால்(?![\p{IsTamil}])""") to "அவங்களால",
        Regex("""(?<![\p{IsTamil}])எங்கே(?![\p{IsTamil}])""") to "எங்க",
        Regex("""(?<![\p{IsTamil}])இங்கே(?![\p{IsTamil}])""") to "இங்க",
        Regex("""(?<![\p{IsTamil}])அங்கே(?![\p{IsTamil}])""") to "அங்க",
        Regex("""(?<![\p{IsTamil}])தற்போது(?![\p{IsTamil}])""") to "இப்போ",
        Regex("""(?<![\p{IsTamil}])இப்போது(?![\p{IsTamil}])""") to "இப்போ",
        Regex("""(?<![\p{IsTamil}])அப்போது(?![\p{IsTamil}])""") to "அப்போ",
        Regex("""(?<![\p{IsTamil}])எப்போது(?![\p{IsTamil}])""") to "எப்போ",
        Regex("""(?<![\p{IsTamil}])ஏனெனில்(?![\p{IsTamil}])""") to "ஏன்னா",
        Regex("""(?<![\p{IsTamil}])ஆனால்(?![\p{IsTamil}])""") to "ஆனா",
        Regex("""(?<![\p{IsTamil}])ஆகையால்(?![\p{IsTamil}])""") to "அதனால",
        Regex("""(?<![\p{IsTamil}])எனவே(?![\p{IsTamil}])""") to "அதனால",
        Regex("""(?<![\p{IsTamil}])உள்ளது(?![\p{IsTamil}])""") to "இருக்கு",
        Regex("""(?<![\p{IsTamil}])உள்ளன(?![\p{IsTamil}])""") to "இருக்கு",
        Regex("""(?<![\p{IsTamil}])இருக்கிறது(?![\p{IsTamil}])""") to "இருக்கு",
        Regex("""(?<![\p{IsTamil}])இருக்கின்றன(?![\p{IsTamil}])""") to "இருக்கு",
        Regex("""(?<![\p{IsTamil}])இருக்கிறேன்(?![\p{IsTamil}])""") to "இருக்கேன்",
        Regex("""(?<![\p{IsTamil}])இருக்கிறீர்கள்(?![\p{IsTamil}])""") to "இருக்கீங்க",
        Regex("""(?<![\p{IsTamil}])இருக்கிறார்கள்(?![\p{IsTamil}])""") to "இருக்காங்க",
        Regex("""(?<![\p{IsTamil}])இருக்கிறோம்(?![\p{IsTamil}])""") to "இருக்கோம்",
        Regex("""(?<![\p{IsTamil}])வேண்டும்(?![\p{IsTamil}])""") to "வேணும்",
        Regex("""(?<![\p{IsTamil}])வேண்டாம்(?![\p{IsTamil}])""") to "வேணாம்",
        Regex("""(?<![\p{IsTamil}])அவர்கள்(?![\p{IsTamil}])""") to "அவங்க",
        Regex("""(?<![\p{IsTamil}])இவர்கள்(?![\p{IsTamil}])""") to "இவங்க",
        Regex("""(?<![\p{IsTamil}])நீங்கள்(?![\p{IsTamil}])""") to "நீங்க",
        Regex("""(?<![\p{IsTamil}])நாங்கள்(?![\p{IsTamil}])""") to "நாங்க",
        Regex("""(?<![\p{IsTamil}])தாங்கள்(?![\p{IsTamil}])""") to "நீங்க",
        Regex("""(?<![\p{IsTamil}])வருகிறேன்(?![\p{IsTamil}])""") to "வரேன்",
        Regex("""(?<![\p{IsTamil}])வருகிறது(?![\p{IsTamil}])""") to "வருது",
        Regex("""(?<![\p{IsTamil}])வருகிறார்கள்(?![\p{IsTamil}])""") to "வராங்க",
        Regex("""(?<![\p{IsTamil}])வருகிறோம்(?![\p{IsTamil}])""") to "வரோம்",
        Regex("""(?<![\p{IsTamil}])வருகிறீர்கள்(?![\p{IsTamil}])""") to "வரீங்க",
        Regex("""(?<![\p{IsTamil}])போகிறேன்(?![\p{IsTamil}])""") to "போறேன்",
        Regex("""(?<![\p{IsTamil}])போகிறது(?![\p{IsTamil}])""") to "போகுது",
        Regex("""(?<![\p{IsTamil}])போகிறார்கள்(?![\p{IsTamil}])""") to "போறாங்க",
        Regex("""(?<![\p{IsTamil}])போகிறோம்(?![\p{IsTamil}])""") to "போறோம்",
        Regex("""(?<![\p{IsTamil}])செல்கிறேன்(?![\p{IsTamil}])""") to "போறேன்",
        Regex("""(?<![\p{IsTamil}])செல்கிறது(?![\p{IsTamil}])""") to "போகுது",
        Regex("""(?<![\p{IsTamil}])செல்கிறார்கள்(?![\p{IsTamil}])""") to "போறாங்க",
        Regex("""(?<![\p{IsTamil}])செய்கிறேன்(?![\p{IsTamil}])""") to "செய்றேன்",
        Regex("""(?<![\p{IsTamil}])செய்கிறது(?![\p{IsTamil}])""") to "செய்யுது",
        Regex("""(?<![\p{IsTamil}])செய்கிறார்கள்(?![\p{IsTamil}])""") to "செய்றாங்க",
        Regex("""(?<![\p{IsTamil}])செய்கிறோம்(?![\p{IsTamil}])""") to "செய்றோம்",
        Regex("""(?<![\p{IsTamil}])சொல்கிறேன்(?![\p{IsTamil}])""") to "சொல்றேன்",
        Regex("""(?<![\p{IsTamil}])சொல்கிறது(?![\p{IsTamil}])""") to "சொல்லுது",
        Regex("""(?<![\p{IsTamil}])சொல்கிறார்கள்(?![\p{IsTamil}])""") to "சொல்றாங்க",
        Regex("""(?<![\p{IsTamil}])சொல்கிறோம்(?![\p{IsTamil}])""") to "சொல்றோம்",
        Regex("""(?<![\p{IsTamil}])பண்ணுகிறேன்(?![\p{IsTamil}])""") to "பண்றேன்",
        Regex("""(?<![\p{IsTamil}])பண்ணுகிறது(?![\p{IsTamil}])""") to "பண்ணுது",
        Regex("""(?<![\p{IsTamil}])பண்ணுகிறார்கள்(?![\p{IsTamil}])""") to "பண்றாங்க",
        Regex("""(?<![\p{IsTamil}])பார்க்கிறேன்(?![\p{IsTamil}])""") to "பாக்குறேன்",
        Regex("""(?<![\p{IsTamil}])பார்க்கிறது(?![\p{IsTamil}])""") to "பாக்குது",
        Regex("""(?<![\p{IsTamil}])பார்க்கிறார்கள்(?![\p{IsTamil}])""") to "பாக்குறாங்க",
        Regex("""(?<![\p{IsTamil}])என்னிடம்(?![\p{IsTamil}])""") to "என்கிட்ட",
        Regex("""(?<![\p{IsTamil}])உன்னிடம்(?![\p{IsTamil}])""") to "உன்கிட்ட",
        Regex("""(?<![\p{IsTamil}])உங்களிடம்(?![\p{IsTamil}])""") to "உங்ககிட்ட",
        Regex("""(?<![\p{IsTamil}])அவனிடம்(?![\p{IsTamil}])""") to "அவன்கிட்ட",
        Regex("""(?<![\p{IsTamil}])அவரிடம்(?![\p{IsTamil}])""") to "அவர்கிட்ட",
        Regex("""(?<![\p{IsTamil}])சிறிது(?![\p{IsTamil}])""") to "கொஞ்சம்",
        Regex("""(?<![\p{IsTamil}])விரைவில்(?![\p{IsTamil}])""") to "சீக்கிரம்",
        Regex("""(?<![\p{IsTamil}])நிச்சயமாக(?![\p{IsTamil}])""") to "கண்டிப்பா"
    )

    private val VERB_SUFFIX_RULES: List<Pair<Regex, String>> = listOf(
        Regex("""([\p{IsTamil}]{2,})கிறேன்(?![\p{IsTamil}])""") to "$1றேன்",
        Regex("""([\p{IsTamil}]{2,})கிறோம்(?![\p{IsTamil}])""") to "$1றோம்",
        Regex("""([\p{IsTamil}]{2,})கிறீர்கள்(?![\p{IsTamil}])""") to "$1றீங்க",
        Regex("""([\p{IsTamil}]{2,})கிறார்கள்(?![\p{IsTamil}])""") to "$1றாங்க",
        Regex("""([\p{IsTamil}]{2,})கிறான்(?![\p{IsTamil}])""") to "$1றான்",
        Regex("""([\p{IsTamil}]{2,})கிறாள்(?![\p{IsTamil}])""") to "$1றா",
        Regex("""([\p{IsTamil}]{2,})கிறது(?![\p{IsTamil}])""") to "$1ுது",
        Regex("""([\p{IsTamil}]{2,})கின்றன(?![\p{IsTamil}])""") to "$1ுது"
    )

    private val ENGLISH_PHONETIC_MAP: Map<String, String> = mapOf(
        "ai" to "ஏ ஐ",
        "tts" to "டி டி எஸ்",
        "mp3" to "எம்பி த்ரீ",
        "wav" to "வேவ்",
        "zip" to "சிப்",
        "pdf" to "பி டி எப்",
        "ok" to "ஓகே",
        "okay" to "ஓகே",
        "app" to "ஆப்",
        "apps" to "ஆப்ஸ்",
        "phone" to "போன்",
        "mobile" to "மொபைல்",
        "time" to "டைம்",
        "hello" to "ஹலோ",
        "hi" to "ஹாய்",
        "sorry" to "சாரி",
        "please" to "ப்ளீஸ்",
        "thanks" to "தேங்க்ஸ்",
        "thank" to "தேங்க்",
        "you" to "யூ",
        "good" to "குட்",
        "morning" to "மார்னிங்",
        "night" to "நைட்",
        "video" to "வீடியோ",
        "audio" to "ஆடியோ",
        "voice" to "வாய்ஸ்",
        "studio" to "ஸ்டுடியோ",
        "online" to "ஆன்லைன்",
        "offline" to "ஆப்லைன்",
        "internet" to "இன்டர்நெட்",
        "wifi" to "வைபை",
        "google" to "கூகுள்",
        "youtube" to "யூடியூப்",
        "whatsapp" to "வாட்ஸ்அப்",
        "sir" to "சார்",
        "bro" to "ப்ரோ",
        "tamil" to "தமிழ்",
        "update" to "அப்டேட்",
        "download" to "டவுன்லோட்",
        "save" to "சேவ்",
        "play" to "ப்ளே",
        "stop" to "ஸ்டாப்",
        "test" to "டெஸ்ட்",
        "mms" to "எம் எம் எஸ்",
        "onnx" to "ஓ என் என் எக்ஸ்",
        "hz" to "ஹெர்ட்ஸ்"
    )

    fun normalizeForTts(input: String, spokenStyle: Boolean = true): String {
        if (input.isBlank()) return ""

        // 1. Normalize Tamil digits & unsupported Grantha/Unicode symbols
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(TAMIL_DIGITS[ch] ?: ch)
        }
        var text = sb.toString()
            .replace("ஸ்ரீ", "சிறீ")
            .replace("ஶ்ரீ", "சிறீ")
            .replace("ஶ", "ச")
            .replace("அஃது", "அக்து")
            .replace("இஃது", "இக்து")
            .replace("எஃகு", "எக்கு")
            .replace("ஆஃப்", "ஆப்")
            .replace("ஃ", "க்")
            .replace("&", " மற்றும் ")
            .replace("+", " கூட்டல் ")

        // 2. Currency & percentages & time
        text = Regex("""₹\s*(\d+(?:\.\d+)?)""").replace(text) { m ->
            "${expandNumberToken(m.groupValues[1], spokenStyle)} ரூபாய்"
        }
        text = Regex("""(\d+(?:\.\d+)?)\s*%""").replace(text) { m ->
            "${expandNumberToken(m.groupValues[1], spokenStyle)} சதவீதம்"
        }
        text = Regex("""\b(\d{1,2}):(\d{2})\b""").replace(text) { m ->
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val min = m.groupValues[2].toLongOrNull() ?: 0L
            if (min == 0L) {
                "${numberToTamilWords(h, spokenStyle)} மணி"
            } else {
                "${numberToTamilWords(h, spokenStyle)} ${numberToTamilWords(min, spokenStyle)}"
            }
        }

        // 3. Remaining numbers (integers and decimals) -> Tamil words
        text = Regex("""\b\d+(?:\.\d+)?\b""").replace(text) { m ->
            expandNumberToken(m.value, spokenStyle)
        }

        // 4. English words / abbreviations -> Tamil phonetic equivalents
        text = Regex("""\b[A-Za-z][A-Za-z0-9]*\b""").replace(text) { m ->
            transliterateEnglishWord(m.value)
        }

        // 5. Written Tamil -> Natural Spoken Tamil (பேச்சு வழக்கு)
        if (spokenStyle) {
            for ((regex, replacement) in EXACT_SPOKEN_MAP) {
                text = regex.replace(text, replacement)
            }
            for ((regex, replacement) in VERB_SUFFIX_RULES) {
                text = regex.replace(text, replacement)
            }
        }

        // 6. Strip punctuation / symbols absent from MMS-Tam tokens.txt to avoid skipped tokens
        text = text.replace(Regex("""[.!?,;:"“”‘’()\[\]{}<>/\\|@#$^*_=~`\-–—…।]"""), " ")
        return text.replace(Regex("""\s+"""), " ").trim()
    }

    internal fun expandNumberToken(token: String, spokenStyle: Boolean): String {
        val parts = token.split('.')
        if (parts.size == 2) {
            val whole = parts[0].toLongOrNull() ?: 0L
            val fracDigits = parts[1].mapNotNull { ch ->
                ch.digitToIntOrNull()?.let { numberToTamilWords(it.toLong(), spokenStyle) }
            }.joinToString(" ")
            return "${numberToTamilWords(whole, spokenStyle)} புள்ளி $fracDigits".trim()
        }
        val num = token.toLongOrNull() ?: return token
        return numberToTamilWords(num, spokenStyle)
    }

    internal fun numberToTamilWords(number: Long, spokenStyle: Boolean = true): String {
        if (number == 0L) return "பூஜ்ஜியம்"
        if (number < 0L) return "மைனஸ் ${numberToTamilWords(-number, spokenStyle)}"
        if (number > 999_999_999L) {
            return number.toString().map { ch ->
                numberToTamilWords((ch - '0').toLong(), spokenStyle)
            }.joinToString(" ")
        }

        val n = number.toInt()
        val ones = if (spokenStyle) {
            arrayOf("", "ஒண்ணு", "ரெண்டு", "மூணு", "நாலு", "அஞ்சு", "ஆறு", "ஏழு", "எட்டு", "ஒன்பது")
        } else {
            arrayOf("", "ஒன்று", "இரண்டு", "மூன்று", "நான்கு", "ஐந்து", "ஆறு", "ஏழு", "எட்டு", "ஒன்பது")
        }
        val teens = arrayOf(
            "பத்து", "பதினொன்று", "பன்னிரண்டு", "பதிமூன்று", "பதினான்கு",
            "பதினைந்து", "பதினாறு", "பதினேழு", "பதினெட்டு", "பத்தொன்பது"
        )
        val tens = arrayOf(
            "", "பத்து", "இருபது", "முப்பது", "நாற்பது", "ஐம்பது",
            "அறுபது", "எழுபது", "எண்பது", "தொண்ணூறு"
        )
        val tensPrefix = arrayOf(
            "", "பத்து", "இருபத்தி", "முப்பத்தி", "நாற்பத்தி", "ஐம்பத்தி",
            "அறுபத்தி", "எழுபத்தி", "எண்பத்தி", "தொண்ணூற்றி"
        )
        val hundreds = arrayOf(
            "", "நூறு", "இருநூறு", "முந்நூறு", "நானூறு", "ஐநூறு",
            "அறுநூறு", "எழுநூறு", "எண்ணூறு", "தொள்ளாயிரம்"
        )
        val hundredsPrefix = arrayOf(
            "", "நூற்றி", "இருநூற்றி", "முந்நூற்றி", "நானூற்றி", "ஐநூற்றி",
            "அறுநூற்றி", "எழுநூற்றி", "எண்ணூற்றி", "தொள்ளாயிரத்தி"
        )

        fun underThousand(v: Int): String {
            if (v == 0) return ""
            val h = v / 100
            val rem = v % 100
            val sb = StringBuilder()
            if (h > 0) {
                sb.append(if (rem == 0) hundreds[h] else hundredsPrefix[h])
            }
            if (rem > 0) {
                if (sb.isNotEmpty()) sb.append(' ')
                when {
                    rem < 10 -> sb.append(ones[rem])
                    rem in 10..19 -> sb.append(teens[rem - 10])
                    else -> {
                        val t = rem / 10
                        val o = rem % 10
                        if (o == 0) sb.append(tens[t]) else sb.append("${tensPrefix[t]} ${ones[o]}")
                    }
                }
            }
            return sb.toString()
        }

        val parts = mutableListOf<String>()
        val crore = n / 10_000_000
        val lakh = (n % 10_000_000) / 100_000
        val thousand = (n % 100_000) / 1_000
        val rest = n % 1_000

        if (crore > 0) {
            parts.add(if (crore == 1) "ஒரு கோடி" else "${underThousand(crore)} கோடி")
        }
        if (lakh > 0) {
            parts.add(if (lakh == 1) "ஒரு லட்சம்" else "${underThousand(lakh)} லட்சம்")
        }
        if (thousand > 0) {
            parts.add(
                when {
                    thousand == 1 && rest == 0 -> "ஆயிரம்"
                    thousand == 1 -> "ஆயிரத்தி"
                    rest == 0 -> "${underThousand(thousand)} ஆயிரம்"
                    else -> "${underThousand(thousand)} ஆயிரத்தி"
                }
            )
        }
        if (rest > 0) {
            parts.add(underThousand(rest))
        }
        return parts.joinToString(" ").trim()
    }

    internal fun transliterateEnglishWord(word: String): String {
        val lower = word.lowercase()
        ENGLISH_PHONETIC_MAP[lower]?.let { return it }

        // Short acronyms (2..4 uppercase letters like SMS, USB) -> spell out in Tamil phonetics
        if (word.length in 2..4 && word.all { it.isUpperCase() }) {
            return word.map { ch -> spellAsciiLetter(ch.lowercaseChar()) }.joinToString(" ")
        }

        // Phonetic approximation for general English words
        val out = StringBuilder()
        var i = 0
        while (i < lower.length) {
            val rem = lower.substring(i)
            when {
                rem.startsWith("sh") -> { out.append("ஷ"); i += 2 }
                rem.startsWith("ch") -> { out.append("ச"); i += 2 }
                rem.startsWith("th") -> { out.append("த"); i += 2 }
                rem.startsWith("ph") -> { out.append("ப"); i += 2 }
                rem.startsWith("ng") -> { out.append("ங்"); i += 2 }
                rem.startsWith("oo") -> { out.append("ஊ"); i += 2 }
                rem.startsWith("ee") -> { out.append("ஈ"); i += 2 }
                rem.startsWith("ai") -> { out.append("ஐ"); i += 2 }
                else -> {
                    out.append(
                        when (lower[i]) {
                            'a' -> "அ"
                            'b' -> "ப"
                            'c' -> "க"
                            'd' -> "ட"
                            'e' -> "எ"
                            'f' -> "ப"
                            'g' -> "க"
                            'h' -> "ஹ"
                            'i' -> "இ"
                            'j' -> "ஜ"
                            'k' -> "க"
                            'l' -> "ல"
                            'm' -> "ம"
                            'n' -> "ன"
                            'o' -> "ஒ"
                            'p' -> "ப"
                            'q' -> "க்யூ"
                            'r' -> "ர"
                            's' -> "ச"
                            't' -> "ட"
                            'u' -> "உ"
                            'v' -> "வ"
                            'w' -> "வ"
                            'x' -> "எக்ஸ்"
                            'y' -> "ய"
                            'z' -> "ச"
                            else -> ""
                        }
                    )
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun spellAsciiLetter(ch: Char): String = when (ch) {
        'a' -> "ஏ"
        'b' -> "பி"
        'c' -> "சி"
        'd' -> "டி"
        'e' -> "இ"
        'f' -> "எப்"
        'g' -> "ஜி"
        'h' -> "எச்"
        'i' -> "ஐ"
        'j' -> "ஜே"
        'k' -> "கே"
        'l' -> "எல்"
        'm' -> "எம்"
        'n' -> "என்"
        'o' -> "ஓ"
        'p' -> "பி"
        'q' -> "க்யூ"
        'r' -> "ஆர்"
        's' -> "எஸ்"
        't' -> "டி"
        'u' -> "யூ"
        'v' -> "வி"
        'w' -> "டபிள்யூ"
        'x' -> "எக்ஸ்"
        'y' -> "வை"
        'z' -> "இசட்"
        else -> ""
    }
}
