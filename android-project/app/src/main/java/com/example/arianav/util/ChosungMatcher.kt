package com.example.arianav.util

/** Korean initial-consonant (초성) matching used for local favorites/recents search. */
object ChosungMatcher {

    private val CHOSUNG = charArrayOf(
        'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ',
        'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
    )

    fun toChosung(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (ch in '\uAC00'..'\uD7A3') {
                sb.append(CHOSUNG[(ch.code - 0xAC00) / 588])
            } else {
                sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    /** True when [query] matches [target] by substring or by Korean initial consonants. */
    fun matches(query: String, target: String): Boolean {
        val q = query.trim().lowercase().replace(" ", "")
        if (q.isEmpty()) return false
        val t = target.lowercase()
        if (t.replace(" ", "").contains(q)) return true
        val qChosung = toChosung(q)
        val tChosung = toChosung(t)
        // Pure consonants ("ㄱㄴㅇ") match initials; mixed queries are also checked.
        if (qChosung.isNotEmpty() && tChosung.replace(" ", "").contains(qChosung)) return true
        return false
    }

    fun isChosungOnly(query: String): Boolean {
        val q = query.replace(" ", "")
        if (q.isEmpty()) return false
        return q.all { ch ->
            CHOSUNG.contains(ch) || ch in 'ㄳ'..'ㅣ'
        }
    }
}
