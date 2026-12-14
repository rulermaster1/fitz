package io.github.rulermaster1.fitz.reports

/**
 * Removes secrets and personal data from text that may leave the device in a bug report. Pure Kotlin (JVM unit
 * tested). Order matters: secrets first (they contain digits), then URL queries, emails, IBANs, card numbers,
 * phone numbers and finally any remaining long digit run. Over-redaction is preferred to leaking.
 */
object Scrubber {
    const val KEY = "[key]"
    const val EMAIL = "[email]"
    const val PHONE = "[phone]"
    const val CARD = "[card]"
    const val IBAN = "[iban]"
    const val NUMBER = "[number]"
    const val IP = "[ip]"
    const val TEXT = "[text]"

    private val KEY_PATTERNS = listOf(
        Regex("""sk-ant-[A-Za-z0-9_\-]{8,}"""),
        Regex("""(?<![A-Za-z0-9_\-])sk-[A-Za-z0-9_\-]{16,}"""),
        Regex("""(?<![A-Za-z0-9_\-])AIza[0-9A-Za-z_\-]{20,}"""),
        Regex("""(?<![A-Za-z0-9_\-])gsk_[A-Za-z0-9]{16,}"""),
        Regex("""(?<![A-Za-z0-9_\-])xai-[A-Za-z0-9_\-]{16,}"""),
        Regex("""(?<![A-Za-z0-9_\-])(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}"""),
        Regex("""(?<![A-Za-z0-9_\-])github_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""(?<![A-Za-z0-9])AKIA[0-9A-Z]{16}(?![A-Za-z0-9])"""),
        Regex("""(?<![A-Za-z0-9])xox[abposr]-[A-Za-z0-9\-]{10,}"""),
        Regex("""(?<![A-Za-z0-9_\-])(?:pk|rk|sk)_(?:live|test)_[A-Za-z0-9]{10,}"""),
        // JWTs.
        Regex("""(?<![A-Za-z0-9_\-])eyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}"""),
    )
    private val AUTH_SCHEME = Regex("""(?i)\b(Bearer|Basic|Token)\s+[A-Za-z0-9._~+/\-]{8,}=*""")
    private val KEY_VALUE = Regex(
        """(?i)\b(api[_-]?key|apikey|access[_-]?token|refresh[_-]?token|auth[_-]?token|client[_-]?secret|secret|password|passwd|pwd|x-api-key|x-goog-api-key|authorization)(["']?\s*[:=]\s*["']?)(?!(?:Bearer|Basic|Token)\b|\[)([^\s"',;&]{4,})""",
    )
    private val URL_QUERY = Regex("""\b((?:https?|ftp|wss?)://[^\s?#<>"'`)\]]+)[?#][^\s<>"'`)\]]*""")
    private val EMAIL_RE = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)*\.[A-Za-z]{2,}""")
    private val IBAN_RE = Regex("""\b[A-Z]{2}\d{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,4})?\b""")
    private val CARD_RE = Regex("""(?<![\w])(?:\d[ \-]?){12,18}\d(?![\w])""")
    private val PHONE_RE = Regex("""(?<![\w.:/\-])\+?\(?\d[\d ().\-]{5,}\d\)?(?![\w])""")
    private val DATE_RE = Regex("""^\d{4}[-./]\d{1,2}[-./]\d{1,2}$|^\d{1,2}[-./]\d{1,2}[-./]\d{2,4}$""")
    private val DECIMAL_RE = Regex("""^\d+\.\d+$""")
    private val IP_RE = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")
    private val DIGITS_RE = Regex("""(?<!\w)(?<!\d[.,])\d{6,}(?!\w)""")
    private val QUOTED = Regex("""“[^”\n]*”|"[^"\n]*"|‘[^’\n]*’|«[^»\n]*»|„[^“”\n]*[“”]""")

    /** Full scrub: secrets, URL queries, emails, IBANs, card numbers, phone numbers, long digit runs. */
    fun scrub(text: String): String {
        if (text.isEmpty()) return text
        var s = text
        s = secrets(s)
        s = URL_QUERY.replace(s) { m -> m.groupValues[1] + "?[…]" }
        s = EMAIL_RE.replace(s, EMAIL)
        s = IBAN_RE.replace(s) { m -> if (m.value.count { it.isDigit() } >= 8) IBAN else m.value }
        s = CARD_RE.replace(s, CARD)
        s = PHONE_RE.replace(s) { m -> phoneOrKeep(m.value) }
        s = DIGITS_RE.replace(s, NUMBER)
        return s
    }

    /** Only API keys, tokens and `key=value` secrets (used where other numbers matter, e.g. code). */
    fun secrets(text: String): String {
        var s = text
        KEY_PATTERNS.forEach { r -> s = r.replace(s, KEY) }
        s = AUTH_SCHEME.replace(s) { m -> m.groupValues[1] + " " + KEY }
        s = KEY_VALUE.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + KEY }
        return s
    }

    /** Replaces the contents of quoted strings ("…", “…”, «…») — typed text and message bodies in step summaries. */
    fun redactQuoted(text: String): String = QUOTED.replace(text) { m ->
        val v = m.value
        v.first() + TEXT + v.last()
    }

    /** Scrubs each line and caps the total size (keeps the most recent lines). */
    fun scrubLines(lines: List<String>, maxLines: Int = 200, maxChars: Int = 16_000): List<String> {
        val out = ArrayList<String>()
        var used = 0
        for (line in lines.asReversed()) {
            if (out.size >= maxLines) break
            val l = scrub(line).take(600)
            if (used + l.length + 1 > maxChars) break
            used += l.length + 1
            out += l
        }
        return out.asReversed()
    }

    private val LOG_HEADER = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}\s+[VDIWEFA]/[^(]*\(\s*\d+\):\s?)(.*)$""")

    /** Scrubs one `logcat -v time` line: the timestamp / tag / pid header is kept, the message is scrubbed. */
    fun scrubLogLine(line: String): String {
        val m = LOG_HEADER.find(line) ?: return scrub(line)
        return m.groupValues[1] + scrub(m.groupValues[2])
    }

    /** [scrubLogLine] over the most recent lines, capped by count and size. */
    fun scrubLogLines(lines: List<String>, maxLines: Int = 200, maxChars: Int = 16_000): List<String> {
        val out = ArrayList<String>()
        var used = 0
        for (line in lines.asReversed()) {
            if (out.size >= maxLines) break
            if (line.isBlank() || line.startsWith("--------- beginning of")) continue
            val l = scrubLogLine(line).take(600)
            if (used + l.length + 1 > maxChars) break
            used += l.length + 1
            out += l
        }
        return out.asReversed()
    }

    private fun phoneOrKeep(v: String): String {
        val t = v.trim()
        val digits = t.count { it.isDigit() }
        if (digits < 7 || digits > 15) return v
        // A bare digit run is left to the long-number rule.
        if (t.all { it.isDigit() }) return v
        if (DATE_RE.matches(t) || DECIMAL_RE.matches(t)) return v
        if (IP_RE.matches(t)) return IP
        // Keep surrounding whitespace the candidate swallowed.
        val lead = v.takeWhile { it == ' ' }
        val trail = v.takeLastWhile { it == ' ' }
        return lead + PHONE + trail
    }
}
