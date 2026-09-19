package blue.catbird.mls

/** Preserve ordered/repeated protocol scope parameters across the FFI HTTP boundary. */
internal fun decodePreparedQueryItems(query: ByteArray?): List<Pair<String, String>>? {
    if (query == null || query.isEmpty()) return null
    fun decode(value: String) = java.net.URLDecoder.decode(value, Charsets.UTF_8.name())
    return query.toString(Charsets.UTF_8).split('&').filter { it.isNotEmpty() }.map { pair ->
        val parts = pair.split('=', limit = 2)
        val key = decode(parts[0])
        require(key.isNotBlank()) { "Prepared query has an empty key" }
        key to decode(parts.getOrElse(1) { "" })
    }
}
