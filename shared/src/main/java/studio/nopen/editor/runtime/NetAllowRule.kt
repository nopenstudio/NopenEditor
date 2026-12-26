package studio.nopen.editor.runtime

/**
 * Validated `--net-allow` host/port rule for NopenOS API 3.5 (`os:ag`).
 * Rejects wildcard-all (`*`), invalid ports, spaces, and control characters.
 */
data class NetAllowRule(
    val hostPattern: String,
    val portMin: Int,
    val portMax: Int = portMin,
) {
    init {
        require(isValidHostPattern(hostPattern)) { "Geçersiz alan adı kalıbı: $hostPattern" }
        require(portMin in 1..65535 && portMax in portMin..65535) {
            "Geçersiz port aralığı: $portMin-$portMax"
        }
    }

    fun format(): String = if (portMin == portMax) "$hostPattern:$portMin" else "$hostPattern:$portMin-$portMax"

    companion object {
        private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        private val LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")

        fun parse(raw: String): NetAllowRule {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Boş ağ kuralı kabul edilmez." }
            val host: String
            val portPart: String
            if (trimmed.startsWith("[")) {
                val close = trimmed.indexOf(']')
                require(close > 1 && close + 2 <= trimmed.length && trimmed[close + 1] == ':') {
                    "IPv6 kuralı [adres]:port biçiminde olmalı: $trimmed"
                }
                host = trimmed.substring(1, close).lowercase()
                portPart = trimmed.substring(close + 2)
            } else {
                val colon = trimmed.lastIndexOf(':')
                require(colon > 0 && colon < trimmed.length - 1) {
                    "Kural alanadi:port biçiminde olmalı: $trimmed"
                }
                host = trimmed.substring(0, colon).lowercase()
                portPart = trimmed.substring(colon + 1)
            }
            val dash = portPart.indexOf('-')
            val (pMin, pMax) = if (dash >= 0) {
                val a = portPart.substring(0, dash).toIntOrNull()
                val b = portPart.substring(dash + 1).toIntOrNull()
                require(a != null && b != null) { "Geçersiz port aralığı: $trimmed" }
                a to b
            } else {
                val p = portPart.toIntOrNull()
                require(p != null) { "Geçersiz port: $trimmed" }
                p to p
            }
            return NetAllowRule(host, pMin, pMax)
        }

        fun parseList(text: String): List<NetAllowRule> = text
            .split('\n', ',', ';')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .map(::parse)
            .distinct()

        private fun isValidHostPattern(raw: String): Boolean {
            if (raw.isEmpty() || raw.length > 253) return false
            if (raw == "*" || raw.contains("://") || raw.any { it <= ' ' || it >= '\u007f' || it in "\\/@?#" }) {
                return false
            }
            if (':' in raw) {
                // IPv6 literal inside brackets already stripped
                return raw.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }
            }
            if (IPV4_REGEX.matches(raw)) {
                return raw.split('.').all { it.toIntOrNull() in 0..255 }
            }
            val domain = if (raw.startsWith("*.")) {
                val rest = raw.substring(2)
                // Require at least two labels after "*." so "*.com" or "*" cannot bypass domain scoping
                if (rest.count { it == '.' } < 1) return false
                rest
            } else {
                if ('*' in raw) return false
                raw
            }
            val normalized = domain.removeSuffix(".")
            if (normalized.isEmpty() || normalized.startsWith('.') || normalized.endsWith('.')) return false
            return normalized.split('.').all { LABEL_REGEX.matches(it) }
        }
    }
}
