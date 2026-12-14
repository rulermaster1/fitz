package io.github.rulermaster1.fitz.update

/**
 * Semantic version (semver.org 2.0) with lenient parsing: a leading `v` is dropped, a missing minor/patch counts as 0
 * and build metadata (`+…`) is ignored for ordering. `0.9.1-beta.2` < `0.9.1-beta.10` < `0.9.1-rc.1` < `0.9.1`.
 */
data class Semver(
    val major: Int,
    val minor: Int,
    val patch: Int,
    /** Dot-separated pre-release identifiers (`beta`, `2`); empty for a release. */
    val pre: List<String> = emptyList(),
) : Comparable<Semver> {

    val isPrerelease: Boolean get() = pre.isNotEmpty()

    override fun compareTo(other: Semver): Int {
        compareValues(major, other.major).let { if (it != 0) return it }
        compareValues(minor, other.minor).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        // A release outranks any of its pre-releases.
        if (pre.isEmpty() || other.pre.isEmpty()) return compareValues(other.pre.size.coerceAtMost(1), pre.size.coerceAtMost(1))
        for (i in 0 until minOf(pre.size, other.pre.size)) {
            val c = compareIdent(pre[i], other.pre[i])
            if (c != 0) return c
        }
        return compareValues(pre.size, other.pre.size)
    }

    override fun toString(): String = "$major.$minor.$patch" + if (pre.isEmpty()) "" else "-" + pre.joinToString(".")

    companion object {
        private val RX = Regex("""^[vV]?(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$""")

        fun parse(s: String?): Semver? {
            val m = RX.matchEntire(s?.trim() ?: return null) ?: return null
            val (a, b, c, p) = m.destructured
            return Semver(
                a.toIntOrNull() ?: return null,
                b.ifEmpty { "0" }.toIntOrNull() ?: return null,
                c.ifEmpty { "0" }.toIntOrNull() ?: return null,
                if (p.isEmpty()) emptyList() else p.split('.').filter { it.isNotEmpty() },
            )
        }

        /** Numeric identifiers compare numerically and rank below alphanumeric ones, which compare in ASCII order. */
        private fun compareIdent(a: String, b: String): Int {
            val x = a.toLongOrNull()
            val y = b.toLongOrNull()
            return when {
                x != null && y != null -> compareValues(x, y)
                x != null -> -1
                y != null -> 1
                else -> a.compareTo(b)
            }
        }

        /** True when [candidate] is strictly newer than [current]; unparseable versions are never newer. */
        fun isNewer(candidate: String?, current: String?): Boolean {
            val a = parse(candidate) ?: return false
            val b = parse(current) ?: return true
            return a > b
        }
    }
}
