package id.pulzzstore.asistenjp.core

data class AdminEntry(
    val number: String,
    val name: String = "",
    val customCooldownSec: Int? = null,
    val enabled: Boolean = true,
    val totalJp: Int = 0,
    val lastJpAt: Long = 0L,
    val lastCheckedAt: Long = 0L,
    val lastContentHash: String = "",
    val recordedTemplate: String = ""
) {
    fun displayLabel(): String {
        return if (name.isNotBlank()) "$name ($number)" else number
    }

    companion object {
        fun normalizeNumber(raw: String): String {
            var digits = raw.replace(Regex("[^0-9]"), "")
            if (digits.startsWith("0")) {
                digits = "62" + digits.substring(1)
            } else if (digits.startsWith("8") && digits.length >= 9) {
                digits = "62$digits"
            }
            return digits
        }
    }
}
