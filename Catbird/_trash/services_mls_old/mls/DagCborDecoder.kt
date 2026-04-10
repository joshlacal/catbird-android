package blue.catbird.services.mls

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import timber.log.Timber

/**
 * CBOR frame header from AT Protocol WebSocket binary frames.
 * Binary frames contain two concatenated CBOR items: header + payload.
 * - op=1: regular message
 * - op=-1: error
 * - t: event type string (e.g., "#messageEvent")
 */
@Serializable
public data class CborFrameHeader(
  val op: Int = 0,
  val t: String = ""
)

/**
 * Decoder for AT Protocol DAG-CBOR WebSocket binary frames.
 *
 * AT Protocol WebSocket frames are two concatenated CBOR items:
 * 1. Header: `{op: int, t: string}` — op=1 means regular message, t is the event type
 * 2. Payload: the event body as a CBOR map
 *
 * Since kotlinx-serialization-cbor doesn't expose consumed byte count, we manually
 * parse CBOR major types to find where the first item (header) ends and the second
 * item (payload) begins. This mirrors the Rust `split_frame` approach in catmos.
 */
@OptIn(ExperimentalSerializationApi::class)
public object DagCborDecoder {

  private val cbor = Cbor {
    ignoreUnknownKeys = true
  }

  private const val TAG = "DagCborDecoder"

  /**
   * Split a binary WebSocket frame into header + payload bytes.
   * Returns null if the frame cannot be decoded.
   */
  public fun splitFrame(data: ByteArray): Pair<CborFrameHeader, ByteArray>? {
    return try {
      val headerLength = measureCborItem(data, 0)
      if (headerLength <= 0 || headerLength >= data.size) {
        Timber.w("$TAG: Invalid header length: $headerLength for data size ${data.size}")
        return null
      }

      val headerBytes = data.copyOfRange(0, headerLength)
      val header = cbor.decodeFromByteArray<CborFrameHeader>(headerBytes)
      val payload = data.copyOfRange(headerLength, data.size)

      Pair(header, payload)
    } catch (e: Exception) {
      Timber.w(e, "$TAG: Failed to split CBOR frame")
      null
    }
  }

  /**
   * Decode a CBOR payload into a [JsonObject] so existing JSON-based parsers
   * can process it without duplication.
   *
   * This performs a CBOR-to-JSON bridge: decodes the CBOR bytes into an
   * in-memory representation, then converts it to kotlinx.serialization JsonObject.
   */
  public fun decodePayloadToJson(payload: ByteArray): JsonObject? {
    return try {
      // Decode the CBOR payload into a raw CBOR value tree, then convert to JSON.
      // kotlinx-serialization-cbor can decode to JsonElement if the CBOR structure
      // is compatible (string keys, standard value types).
      val element = cbor.decodeFromByteArray<JsonElement>(payload)
      element as? JsonObject
    } catch (e: Exception) {
      Timber.d("$TAG: Direct CBOR-to-JsonElement failed, trying manual parse: ${e.message}")
      // Fallback: manually walk the CBOR bytes and build a JsonObject
      try {
        val (value, _) = parseCborValue(payload, 0)
        cborValueToJsonElement(value) as? JsonObject
      } catch (e2: Exception) {
        Timber.w(e2, "$TAG: Manual CBOR parse also failed")
        null
      }
    }
  }

  // ---------------------------------------------------------------------------
  // CBOR item length scanner
  //
  // CBOR encodes items as: major type (3 high bits) + additional info (5 low bits)
  // Major types:
  //   0: unsigned integer
  //   1: negative integer
  //   2: byte string (length-prefixed)
  //   3: text string (length-prefixed)
  //   4: array (count of items)
  //   5: map (count of key-value pairs)
  //   6: tag (followed by one item)
  //   7: simple values / float
  // ---------------------------------------------------------------------------

  /**
   * Measure the total byte length of a CBOR item starting at [offset].
   * Returns the number of bytes consumed, or -1 on error.
   */
  internal fun measureCborItem(data: ByteArray, offset: Int): Int {
    if (offset >= data.size) return -1

    val initial = data[offset].toInt() and 0xFF
    val majorType = initial shr 5
    val additionalInfo = initial and 0x1F

    // Read the argument value and how many bytes the argument header consumes
    val (argValue, headerSize) = readArgument(data, offset, additionalInfo)
    if (headerSize < 0) return -1

    return when (majorType) {
      0, 1 -> {
        // Unsigned or negative integer: just the header
        headerSize
      }
      2, 3 -> {
        // Byte string or text string: header + argValue bytes of content
        if (additionalInfo == 31) {
          // Indefinite length — scan for break byte (0xFF)
          measureIndefiniteStringOrBytes(data, offset + 1)
        } else {
          val totalLen = headerSize + argValue.toInt()
          if (offset + totalLen > data.size) -1 else totalLen
        }
      }
      4 -> {
        // Array: header + argValue items
        if (additionalInfo == 31) {
          measureIndefiniteContainer(data, offset + 1, isMap = false)
        } else {
          var pos = offset + headerSize
          for (i in 0 until argValue.toInt()) {
            val itemLen = measureCborItem(data, pos)
            if (itemLen < 0) return -1
            pos += itemLen
          }
          pos - offset
        }
      }
      5 -> {
        // Map: header + argValue key-value pairs (2 * argValue items)
        if (additionalInfo == 31) {
          measureIndefiniteContainer(data, offset + 1, isMap = true)
        } else {
          var pos = offset + headerSize
          for (i in 0 until argValue.toInt()) {
            // Key
            val keyLen = measureCborItem(data, pos)
            if (keyLen < 0) return -1
            pos += keyLen
            // Value
            val valLen = measureCborItem(data, pos)
            if (valLen < 0) return -1
            pos += valLen
          }
          pos - offset
        }
      }
      6 -> {
        // Tag: header + one enclosed item
        val innerLen = measureCborItem(data, offset + headerSize)
        if (innerLen < 0) -1 else headerSize + innerLen
      }
      7 -> {
        // Simple values, float16/32/64, break
        when (additionalInfo) {
          in 0..23 -> headerSize // simple value in 1 byte
          24 -> 2  // simple value in next byte
          25 -> 3  // float16
          26 -> 5  // float32
          27 -> 9  // float64
          31 -> 1  // break code (shouldn't appear as standalone item)
          else -> -1
        }
      }
      else -> -1
    }
  }

  /**
   * Read the CBOR argument value from additional info.
   * Returns (value, totalHeaderSize) where totalHeaderSize includes the initial byte.
   */
  private fun readArgument(data: ByteArray, offset: Int, additionalInfo: Int): Pair<Long, Int> {
    return when {
      additionalInfo < 24 -> Pair(additionalInfo.toLong(), 1)
      additionalInfo == 24 -> {
        if (offset + 2 > data.size) return Pair(-1, -1)
        Pair((data[offset + 1].toInt() and 0xFF).toLong(), 2)
      }
      additionalInfo == 25 -> {
        if (offset + 3 > data.size) return Pair(-1, -1)
        val v = ((data[offset + 1].toInt() and 0xFF).toLong() shl 8) or
          (data[offset + 2].toInt() and 0xFF).toLong()
        Pair(v, 3)
      }
      additionalInfo == 26 -> {
        if (offset + 5 > data.size) return Pair(-1, -1)
        val v = ((data[offset + 1].toInt() and 0xFF).toLong() shl 24) or
          ((data[offset + 2].toInt() and 0xFF).toLong() shl 16) or
          ((data[offset + 3].toInt() and 0xFF).toLong() shl 8) or
          (data[offset + 4].toInt() and 0xFF).toLong()
        Pair(v, 5)
      }
      additionalInfo == 27 -> {
        if (offset + 9 > data.size) return Pair(-1, -1)
        var v = 0L
        for (i in 1..8) {
          v = (v shl 8) or (data[offset + i].toInt() and 0xFF).toLong()
        }
        Pair(v, 9)
      }
      additionalInfo == 31 -> Pair(0, 1) // indefinite length marker
      else -> Pair(-1, -1)
    }
  }

  /**
   * Measure indefinite-length byte/text strings (scan chunks until break 0xFF).
   */
  private fun measureIndefiniteStringOrBytes(data: ByteArray, startPos: Int): Int {
    var pos = startPos
    while (pos < data.size) {
      if ((data[pos].toInt() and 0xFF) == 0xFF) {
        return (pos + 1) - (startPos - 1) // include initial byte
      }
      val chunkLen = measureCborItem(data, pos)
      if (chunkLen < 0) return -1
      pos += chunkLen
    }
    return -1
  }

  /**
   * Measure indefinite-length containers (array/map) until break 0xFF.
   */
  private fun measureIndefiniteContainer(data: ByteArray, startPos: Int, isMap: Boolean): Int {
    var pos = startPos
    while (pos < data.size) {
      if ((data[pos].toInt() and 0xFF) == 0xFF) {
        return (pos + 1) - (startPos - 1)
      }
      val itemLen = measureCborItem(data, pos)
      if (itemLen < 0) return -1
      pos += itemLen
      if (isMap) {
        // Also read the value
        val valLen = measureCborItem(data, pos)
        if (valLen < 0) return -1
        pos += valLen
      }
    }
    return -1
  }

  // ---------------------------------------------------------------------------
  // Manual CBOR value parser (for CBOR-to-JSON conversion fallback)
  // ---------------------------------------------------------------------------

  internal sealed class CborValue {
    data class UInt(val value: Long) : CborValue()
    data class NegInt(val value: Long) : CborValue()
    data class ByteStr(val value: ByteArray) : CborValue()
    data class TextStr(val value: String) : CborValue()
    data class Array(val items: List<CborValue>) : CborValue()
    data class Map(val entries: List<Pair<CborValue, CborValue>>) : CborValue()
    data class Bool(val value: Boolean) : CborValue()
    data object Null : CborValue()
    data class Float64(val value: Double) : CborValue()
    data class Tagged(val tag: Long, val inner: CborValue) : CborValue()
  }

  /**
   * Parse a CBOR value starting at [offset]. Returns the parsed value and the
   * new offset after the value.
   */
  internal fun parseCborValue(data: ByteArray, offset: Int): Pair<CborValue, Int> {
    if (offset >= data.size) throw IllegalArgumentException("Unexpected end of CBOR data at offset $offset")

    val initial = data[offset].toInt() and 0xFF
    val majorType = initial shr 5
    val additionalInfo = initial and 0x1F
    val (argValue, headerSize) = readArgument(data, offset, additionalInfo)

    return when (majorType) {
      0 -> Pair(CborValue.UInt(argValue), offset + headerSize)
      1 -> Pair(CborValue.NegInt(-1 - argValue), offset + headerSize)
      2 -> {
        // Byte string
        val start = offset + headerSize
        val end = start + argValue.toInt()
        Pair(CborValue.ByteStr(data.copyOfRange(start, end)), end)
      }
      3 -> {
        // Text string
        val start = offset + headerSize
        val end = start + argValue.toInt()
        Pair(CborValue.TextStr(String(data, start, argValue.toInt(), Charsets.UTF_8)), end)
      }
      4 -> {
        // Array
        var pos = offset + headerSize
        val items = mutableListOf<CborValue>()
        for (i in 0 until argValue.toInt()) {
          val (item, newPos) = parseCborValue(data, pos)
          items.add(item)
          pos = newPos
        }
        Pair(CborValue.Array(items), pos)
      }
      5 -> {
        // Map
        var pos = offset + headerSize
        val entries = mutableListOf<Pair<CborValue, CborValue>>()
        for (i in 0 until argValue.toInt()) {
          val (key, keyPos) = parseCborValue(data, pos)
          val (value, valPos) = parseCborValue(data, keyPos)
          entries.add(Pair(key, value))
          pos = valPos
        }
        Pair(CborValue.Map(entries), pos)
      }
      6 -> {
        // Tag
        val (inner, newPos) = parseCborValue(data, offset + headerSize)
        Pair(CborValue.Tagged(argValue, inner), newPos)
      }
      7 -> {
        when (additionalInfo) {
          20 -> Pair(CborValue.Bool(false), offset + 1)
          21 -> Pair(CborValue.Bool(true), offset + 1)
          22 -> Pair(CborValue.Null, offset + 1)
          25 -> {
            // float16 — convert to double
            val bits = ((data[offset + 1].toInt() and 0xFF) shl 8) or
              (data[offset + 2].toInt() and 0xFF)
            Pair(CborValue.Float64(float16ToDouble(bits)), offset + 3)
          }
          26 -> {
            // float32
            val bits = ((data[offset + 1].toInt() and 0xFF) shl 24) or
              ((data[offset + 2].toInt() and 0xFF) shl 16) or
              ((data[offset + 3].toInt() and 0xFF) shl 8) or
              (data[offset + 4].toInt() and 0xFF)
            Pair(CborValue.Float64(Float.fromBits(bits).toDouble()), offset + 5)
          }
          27 -> {
            // float64
            var bits = 0L
            for (i in 1..8) {
              bits = (bits shl 8) or (data[offset + i].toInt() and 0xFF).toLong()
            }
            Pair(CborValue.Float64(Double.fromBits(bits)), offset + 9)
          }
          else -> throw IllegalArgumentException("Unknown CBOR simple value: $additionalInfo")
        }
      }
      else -> throw IllegalArgumentException("Unknown CBOR major type: $majorType")
    }
  }

  /**
   * Convert a parsed CBOR value tree into a kotlinx.serialization [JsonElement].
   *
   * Handles AT Protocol's `$bytes` convention: CBOR byte strings (major type 2)
   * are encoded as `{"$bytes": "<base64>"}` in the JSON representation, matching
   * the AT Protocol convention. This means ciphertext and other binary data are
   * properly round-tripped through the JSON-based event parsers.
   */
  internal fun cborValueToJsonElement(value: CborValue): JsonElement {
    return when (value) {
      is CborValue.UInt -> JsonPrimitive(value.value)
      is CborValue.NegInt -> JsonPrimitive(value.value)
      is CborValue.TextStr -> JsonPrimitive(value.value)
      is CborValue.Bool -> JsonPrimitive(value.value)
      is CborValue.Null -> JsonNull
      is CborValue.Float64 -> JsonPrimitive(value.value)
      is CborValue.ByteStr -> {
        // AT Protocol convention: byte strings become {"$bytes": "base64..."}
        val base64 = android.util.Base64.encodeToString(value.value, android.util.Base64.NO_WRAP)
        buildJsonObject {
          put("\$bytes", JsonPrimitive(base64))
        }
      }
      is CborValue.Array -> {
        buildJsonArray {
          value.items.forEach { add(cborValueToJsonElement(it)) }
        }
      }
      is CborValue.Map -> {
        buildJsonObject {
          value.entries.forEach { (k, v) ->
            val keyStr = when (k) {
              is CborValue.TextStr -> k.value
              is CborValue.UInt -> k.value.toString()
              is CborValue.NegInt -> k.value.toString()
              else -> k.toString()
            }
            put(keyStr, cborValueToJsonElement(v))
          }
        }
      }
      is CborValue.Tagged -> {
        // Unwrap tags — just convert the inner value
        cborValueToJsonElement(value.inner)
      }
    }
  }

  private fun float16ToDouble(bits: Int): Double {
    val sign = (bits shr 15) and 1
    val exp = (bits shr 10) and 0x1F
    val mantissa = bits and 0x3FF
    val value = when {
      exp == 0 -> {
        // Subnormal
        val m = mantissa.toDouble() / 1024.0
        if (sign == 1) -m * Math.pow(2.0, -14.0) else m * Math.pow(2.0, -14.0)
      }
      exp == 31 -> {
        if (mantissa == 0) {
          if (sign == 1) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        } else {
          Double.NaN
        }
      }
      else -> {
        val m = 1.0 + mantissa.toDouble() / 1024.0
        val v = m * Math.pow(2.0, (exp - 15).toDouble())
        if (sign == 1) -v else v
      }
    }
    return value
  }
}
