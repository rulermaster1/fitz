package io.github.rulermaster1.fitz.voice

import java.text.Normalizer

/**
 * Pure string helpers for speech-vocabulary matching (no Android APIs; unit-tested on the JVM): a compact
 * Metaphone-style phonetic key, Levenshtein similarity and tokenising with character offsets.
 */
object Phonetics {
    private val diacritics = Regex("\\p{Mn}+")
    private val tokenRx = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}'’]*")

    data class Token(val text: String, val start: Int, val end: Int) {
        val lower: String get() = text.lowercase()
    }

    fun tokens(s: String): List<Token> = tokenRx.findAll(s).map { Token(it.value, it.range.first, it.range.last + 1) }.toList()

    /** Lowercase ASCII letters and digits only ("What's App" → "whatsapp", "Café" → "cafe"). */
    fun squash(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(diacritics, "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** 1 = identical, 0 = nothing in common. */
    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val m = maxOf(a.length, b.length)
        return 1.0 - levenshtein(a, b).toDouble() / m
    }

    private fun isVowel(c: Char?) = c != null && c in "aeiou"

    /**
     * Simplified Metaphone of the squashed string: consonant skeleton with common English spelling rules
     * ("ph"→F, "ck"→K, soft c/g, silent gh/kn/wr…). Leading vowel kept as 'A'. Digits pass through.
     */
    fun key(input: String): String {
        var w = squash(input)
        if (w.isEmpty()) return ""
        when {
            w.startsWith("kn") || w.startsWith("gn") || w.startsWith("pn") || w.startsWith("wr") || w.startsWith("ae") -> w = w.substring(1)
            w.startsWith("x") -> w = "s" + w.substring(1)
            w.startsWith("wh") -> w = "w" + w.substring(2)
        }
        val out = StringBuilder()
        fun at(i: Int): Char? = w.getOrNull(i)
        fun emit(c: Char) { if (out.isEmpty() || out.last() != c) out.append(c) }
        var i = 0
        while (i < w.length) {
            val c = w[i]
            if (c != 'c' && i > 0 && at(i - 1) == c && !c.isDigit()) { i++; continue }
            when (c) {
                'a', 'e', 'i', 'o', 'u' -> if (i == 0) emit('A')
                'b' -> if (!(i == w.length - 1 && at(i - 1) == 'm')) emit('B')
                'c' -> when {
                    at(i + 1) == 'i' && at(i + 2) == 'a' -> emit('X')
                    at(i + 1) == 'h' -> { emit(if (at(i - 1) == 's') 'K' else 'X'); i++ }
                    at(i + 1) in setOf('i', 'e', 'y') -> emit('S')
                    at(i + 1) == 'k' -> { emit('K'); i++ }
                    else -> emit('K')
                }
                'd' -> if (at(i + 1) == 'g' && at(i + 2) in setOf('e', 'i', 'y')) { emit('J'); i++ } else emit('T')
                'g' -> when {
                    at(i + 1) == 'h' && !isVowel(at(i + 2)) && i + 2 <= w.length -> { i++ } // silent gh ("night")
                    at(i + 1) == 'n' && (i + 2 == w.length) -> Unit
                    at(i + 1) in setOf('i', 'e', 'y') -> emit('J')
                    else -> emit('K')
                }
                'h' -> if (isVowel(at(i + 1)) && at(i - 1) !in setOf('c', 's', 'p', 't', 'g')) emit('H')
                'k' -> if (at(i - 1) != 'c') emit('K')
                'p' -> if (at(i + 1) == 'h') { emit('F'); i++ } else emit('P')
                'q' -> emit('K')
                's' -> when {
                    at(i + 1) == 'h' -> { emit('X'); i++ }
                    at(i + 1) == 'i' && at(i + 2) in setOf('o', 'a') -> emit('X')
                    else -> emit('S')
                }
                't' -> when {
                    at(i + 1) == 'i' && at(i + 2) in setOf('o', 'a') -> emit('X')
                    at(i + 1) == 'h' -> { emit('0'); i++ }
                    at(i + 1) == 'c' && at(i + 2) == 'h' -> Unit
                    else -> emit('T')
                }
                'v' -> emit('F')
                'w' -> if (isVowel(at(i + 1))) emit('W')
                'x' -> { emit('K'); emit('S') }
                'y' -> if (isVowel(at(i + 1))) emit('Y')
                'z' -> emit('S')
                else -> emit(c.uppercaseChar())
            }
            i++
        }
        return out.toString()
    }

    /** Combined sound + spelling similarity of two phrases, 0..1. */
    fun phraseScore(a: String, b: String): Double {
        val ka = key(a); val kb = key(b)
        if (ka.isEmpty() || kb.isEmpty()) return 0.0
        return 0.6 * similarity(ka, kb) + 0.4 * similarity(squash(a), squash(b))
    }

    /** Very frequent English words: never treated as misheard names on their own. */
    val COMMON: Set<String> = """
        a about after again all also am an and any are as at back be because been before being but by can could day
        did do does doing done down each even every few for from get go going good got had has have he her here him his
        how i if in into is it its just know last let like look make many me more most much my need new next no not now
        of off ok okay on one only open or other our out over please put right said say see send set she should show so
        some start still stop take tell text than thank thanks that the their them then there these they thing this those
        time to today tomorrow too two up us use very want was way we well were what when where which while who why will
        with would yeah yes yesterday yet you your call message play find search turn remind reminder minutes hour hours
        morning evening night week month year home work mom dad talk there's it's i'm don't can't what's that's
        screen card image question timer phone single circle button page file files photo photos picture video list note
        notes email emails app apps settings battery clock alarm weather news music song songs place places name number
        red blue green yellow black white orange purple pink brown grey gray color colour small big large first second
        third last best little long short high low left right top bottom side table chart data report document link
        website web site online price money order today's people person friend family thing things something anything
        nothing everything someone everyone help create make add remove delete edit change update check read write
        run test try show give keep find open close save share copy paste select choose click tap swipe scroll type
        should could would might must shall about above below again against between during through under until
        answer reply summary summarise summarize explain translate image's water food lunch dinner breakfast coffee
        meeting event events calendar schedule task tasks reminder message messages chat chats text texts call calls
        word words sentence line lines letter letters book books game games movie movies show shows store shop
    """.trim().split(Regex("\\s+")).toSet()

    fun isCommon(word: String) = word.lowercase() in COMMON
}
