package blue.catbird.feature.circles.data

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.StreamReadFeature
import java.security.MessageDigest
import java.util.Base64

/** Retains exact source ranges so signed JSON (including unknown fields) reaches native verification unchanged. */
internal class CircleRawJson private constructor(
    private val source: ByteArray,
    private val start: Int,
    private val end: Int,
    val token: JsonToken,
    private val fields: Map<String, CircleRawJson>,
    val children: List<CircleRawJson>,
    val string: String?,
    val number: Long?,
) {
    operator fun get(name: String): CircleRawJson? = fields[name]

    fun requireField(name: String): CircleRawJson = checkNotNull(fields[name]) { "Incomplete Circle response." }

    fun unavailableId(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(source, start, end - start)
        return "unavailable-" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
    }

    fun raw(): String = source.decodeToString(start, end, throwOnInvalidSequence = true)

    fun array(): List<CircleRawJson> {
        check(token == JsonToken.START_ARRAY) { "Invalid Circle response." }
        return children
    }

    companion object {
        private val factory =
            JsonFactory
                .builder()
                .streamReadConstraints(
                    StreamReadConstraints
                        .builder()
                        .maxTokenCount(180_000)
                        .maxNestingDepth(256)
                        .build(),
                ).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build()

        fun parse(bytes: ByteArray): CircleRawJson =
            factory.createParser(bytes).use { parser ->
                checkNotNull(parser.nextToken())
                val value = read(bytes, parser, 0)
                check(parser.nextToken() == null) { "Invalid Circle response." }
                value
            }

        private fun read(
            bytes: ByteArray,
            parser: JsonParser,
            depth: Int,
        ): CircleRawJson {
            check(depth < 256) { "Circle response is too deeply nested." }
            val start = parser.currentTokenLocation().byteOffset.toInt()
            val token = parser.currentToken()
            var fields: Map<String, CircleRawJson> = emptyMap()
            var children: List<CircleRawJson> = emptyList()
            var string: String? = null
            var number: Long? = null
            when (token) {
                JsonToken.START_OBJECT ->
                    fields =
                        buildMap {
                            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                                val field = parser.currentName()
                                checkNotNull(parser.nextToken())
                                put(field, read(bytes, parser, depth + 1))
                            }
                            check(parser.currentToken() == JsonToken.END_OBJECT)
                        }
                JsonToken.START_ARRAY ->
                    children =
                        buildList {
                            while (parser.nextToken() != JsonToken.END_ARRAY) {
                                checkNotNull(parser.currentToken())
                                add(read(bytes, parser, depth + 1))
                            }
                        }
                JsonToken.VALUE_STRING -> string = parser.text
                JsonToken.VALUE_NUMBER_INT -> number = parser.text.toLongOrNull()
                JsonToken.VALUE_NUMBER_FLOAT, JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE, JsonToken.VALUE_NULL -> Unit
                else -> error("Invalid Circle response.")
            }
            return CircleRawJson(bytes, start, parser.currentLocation().byteOffset.toInt(), token, fields, children, string, number)
        }
    }
}
