package id.asistenjp.app

import java.text.Normalizer
import java.util.Locale
import java.util.regex.Pattern

data class MatchResult(
    val lolos: Boolean,
    val produk: String,
    val skor: Int,
    val total: Int,
    val minMatch: Int,
    val matched: List<String>
)

object JpMatcher {
    private val combiningMarks = Pattern.compile("\\p{M}+")
    private val nonAlnum = Pattern.compile("[^a-z0-9\\s]")
    private val multiSpace = Pattern.compile("\\s+")

    fun normalizeForMatch(raw: String): String {
        val nfkd = Normalizer.normalize(raw, Normalizer.Form.NFKD)
        val noMarks = combiningMarks.matcher(nfkd).replaceAll("")
        val lower = noMarks.lowercase(Locale.ROOT)
        val clean = nonAlnum.matcher(lower).replaceAll(" ")
        return multiSpace.matcher(clean).replaceAll(" ").trim()
    }

    fun normalizeTargetName(raw: String): String {
        return multiSpace.matcher(raw.trim().lowercase(Locale.ROOT)).replaceAll(" ")
    }

    fun extractPhoneDigits(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 9) return ""
        return when {
            digits.startsWith("0") -> "62" + digits.substring(1)
            digits.startsWith("8") -> "62$digits"
            else -> digits
        }
    }

    fun isSameTarget(expectedRaw: String, candidateRaw: String): Boolean {
        val expTrim = expectedRaw.trim()
        val candTrim = candidateRaw.trim()
        if (expTrim.isEmpty() || candTrim.isEmpty()) return false

        val expPhone = extractPhoneDigits(expTrim)
        val candPhone = extractPhoneDigits(candTrim)
        if (expPhone.isNotEmpty() && candPhone.isNotEmpty()) {
            return expPhone == candPhone
        }

        return normalizeTargetName(expTrim) == normalizeTargetName(candTrim)
    }

    private fun buildItemPattern(itemLine: String): Pattern? {
        val alts = itemLine.split("|")
            .map { normalizeForMatch(it) }
            .filter { it.isNotEmpty() }
            .map { part ->
                val escaped = part.split(" ")
                    .filter { it.isNotEmpty() }
                    .joinToString("\\s+") { Pattern.quote(it) }
                escaped
            }
            .filter { it.isNotEmpty() }

        if (alts.isEmpty()) return null
        return Pattern.compile("\\b(?:" + alts.joinToString("|") + ")\\b")
    }

    // Murni cek isi produk (tanpa syarat nomor penjual maupun grup label admin)
    fun evaluate(rawText: String, rules: List<ProductRule>): MatchResult {
        if (rawText.isBlank()) {
            return MatchResult(false, "", 0, 0, 1, emptyList())
        }
        val normalized = normalizeForMatch(rawText)
        if (normalized.isEmpty()) {
            return MatchResult(false, "", 0, 0, 1, emptyList())
        }

        var bestPass: MatchResult? = null
        var bestAny: MatchResult? = null

        for (rule in rules) {
            val matched = mutableListOf<String>()
            for (item in rule.items) {
                val p = buildItemPattern(item)
                if (p != null && p.matcher(normalized).find()) {
                    matched.add(item)
                }
            }
            val result = MatchResult(
                lolos = matched.size >= rule.minMatch,
                produk = rule.nama,
                skor = matched.size,
                total = rule.items.size,
                minMatch = rule.minMatch,
                matched = matched
            )

            val ratio = result.skor.toDouble() / maxOf(1, result.total).toDouble()
            val bestRatio = (bestAny?.skor?.toDouble() ?: -1.0) / maxOf(1, bestAny?.total ?: 1).toDouble()
            if (bestAny == null || ratio > bestRatio) {
                bestAny = result
            }
            if (result.lolos && (bestPass == null || result.skor > bestPass.skor)) {
                bestPass = result
            }
        }

        return bestPass ?: bestAny ?: MatchResult(false, "", 0, 0, 1, emptyList())
    }
}
