package blbl.cat3399.core.util

private val HTML_ENTITY_REGEX =
    Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z][a-zA-Z0-9]{1,8});")

/**
 * Decodes the HTML entities the comment / description APIs leave in plain-text fields, e.g.
 * `&#34;` -> `"`, `&amp;` -> `&`, `&nbsp;` -> a space.
 *
 * The app renders these fields as plain text (not HTML), so escaping them only leaks the raw
 * entity into the UI. Unknown entities are left untouched.
 */
fun decodeHtmlEntities(text: String): String {
    if (!text.contains('&')) return text
    return HTML_ENTITY_REGEX.replace(text) { match ->
        when (val entity = match.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp" -> " "
            "hellip" -> "…"
            "mdash" -> "—"
            "ndash" -> "–"
            "middot" -> "·"
            "ldquo" -> "“"
            "rdquo" -> "”"
            "lsquo" -> "‘"
            "rsquo" -> "’"
            else -> {
                val codePoint =
                    when {
                        entity.startsWith("#x", ignoreCase = true) -> entity.substring(2).toIntOrNull(16)
                        entity.startsWith("#") -> entity.substring(1).toIntOrNull()
                        else -> null
                    }
                if (codePoint != null && codePoint in 1..0x10FFFF) {
                    String(Character.toChars(codePoint))
                } else {
                    match.value
                }
            }
        }
    }
}
