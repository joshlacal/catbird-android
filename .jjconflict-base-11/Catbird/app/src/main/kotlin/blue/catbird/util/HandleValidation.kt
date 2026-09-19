package blue.catbird.util

data class HandleValidation(
    val handleChars: Boolean,
    val hyphenStartOrEnd: Boolean,
    val totalLength: Boolean,
) {
    val overall: Boolean get() = handleChars && hyphenStartOrEnd && totalLength
}

fun validateServiceHandle(subdomain: String, host: String): HandleValidation {
    val cleanSub = subdomain.trim()
    val cleanHost = host.trim().removePrefix(".")
    val charsValid = cleanSub.isNotEmpty() && cleanSub.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    val hyphenValid = cleanSub.isNotEmpty() && !cleanSub.startsWith("-") && !cleanSub.endsWith("-")
    val totalLengthValid = "$cleanSub.$cleanHost".length in 3..253

    return HandleValidation(
        handleChars = charsValid,
        hyphenStartOrEnd = hyphenValid,
        totalLength = totalLengthValid,
    )
}
