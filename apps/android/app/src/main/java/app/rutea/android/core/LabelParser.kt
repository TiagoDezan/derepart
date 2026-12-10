package app.rutea.android.core

/**
 * On-device reading of Spanish shipping labels ("C/ San Migel 15, 2ºB · 29620 Torremolinos").
 * Same rules as the iOS LabelParser: enough to work offline and in demo mode; the API
 * (/api/recognition/text) does the full job with geocoder cross-checks.
 */
object LabelParser {
    private val streetPrefixes = listOf(
        "c/" to "Calle ", "c." to "Calle ", "cl." to "Calle ", "cl " to "Calle ", "calle" to "Calle",
        "avda." to "Avenida ", "avda" to "Avenida", "av." to "Avenida ", "avenida" to "Avenida",
        "pza." to "Plaza ", "plaza" to "Plaza", "pº" to "Paseo ", "paseo" to "Paseo",
        "ctra." to "Carretera ", "carretera" to "Carretera", "urb." to "Urbanización ", "camino" to "Camino",
    )
    private val postal = Regex("""\b(0[1-9]|[1-4]\d|5[0-2])\d{3}\b""")
    private val phoneRe = Regex("""(\+34\s?)?[6789]\d{2}\s?\d{3}\s?\d{3}""")
    private val numberRe = Regex(""",?\s*(nº\s*|n\.?\s*)?(\d{1,4}[A-Za-z]?)\b""")

    fun parse(text: String): Pair<ParsedLabel, Double> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var f = ParsedLabel()
        var score = 0.0

        postalLine(lines)?.let { (cp, city) ->
            f = f.copy(postalCode = cp, city = city)
            score += 0.35
        }

        lines.firstOrNull(::isStreetLine)?.let { line ->
            val (street, number, complement) = splitStreet(line)
            f = f.copy(street = street, number = number, complement = complement)
            score += if (number != null) 0.45 else 0.3
        }

        phoneRe.find(text)?.let {
            f = f.copy(phone = it.value.replace(" ", ""))
            score += 0.05
        }

        val skip = listOf("destinatario", "remitente", "envío", "envio", "pedido", "peso", "ref")
        lines.firstOrNull { l ->
            val lower = l.lowercase()
            !isStreetLine(l) && l.none { it.isDigit() } && skip.none { lower.startsWith(it) } && l.length > 3
        }?.let { name ->
            f = f.copy(recipientName = name.split(" ").joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } })
            score += 0.15
        }
        return f to minOf(score, 1.0)
    }

    fun isStreetLine(line: String): Boolean {
        val lower = line.lowercase()
        return streetPrefixes.any { lower.startsWith(it.first) }
    }

    private fun postalLine(lines: List<String>): Pair<String, String?>? {
        for (line in lines) {
            val m = postal.find(line) ?: continue
            var rest = line.substring(m.range.last + 1).trim(' ', '-', ',', '·')
            rest = rest.substringBefore("(").trim()
            return m.value to rest.ifEmpty { null }
        }
        return null
    }

    fun splitStreet(raw: String): Triple<String, String?, String?> {
        var line = raw
        val lower = line.lowercase()
        streetPrefixes.firstOrNull { lower.startsWith(it.first) }?.let { (prefix, full) ->
            line = full.trim() + " " + line.drop(prefix.length).trim()
        }
        // "Calle Real 40, 2ºB" → street "Calle Real", number "40", complement "2ºB"
        val m = numberRe.find(line) ?: return Triple(line.trim(), null, null)
        val street = line.substring(0, m.range.first).trim(' ', ',')
        val number = m.value.trim(' ', ',', 'n', 'N', 'º', '.')
        val complement = line.substring(m.range.last + 1).trim(' ', ',', '-')
        return Triple(street, number.ifEmpty { null }, complement.ifEmpty { null })
    }
}
