package blue.catbird.util

import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * ATProto TID (Timestamp Identifier) generator.
 *
 * 13-character base32-sortable string encoded with alphabet `234567abcdefghijklmnopqrstuvwxyz`.
 * Layout:
 * - 1 bit: 0
 * - 53 bits: microseconds since UNIX epoch
 * - 10 bits: clock identifier / sequence
 */
object Tid {
    private const val ALPHABET = "234567abcdefghijklmnopqrstuvwxyz"
    private val lastMicros = AtomicLong(0)
    private val clockId = Random.nextInt(1024).toLong()

    fun next(instant: Instant = Instant.now()): String {
        var micros = instant.epochSecond * 1_000_000L + (instant.nano / 1_000L)
        while (true) {
            val prev = lastMicros.get()
            val nextMicros = if (micros <= prev) prev + 1 else micros
            if (lastMicros.compareAndSet(prev, nextMicros)) {
                micros = nextMicros
                break
            }
        }

        val value = (micros shl 10) or (clockId and 0x3FFL)
        return format(value)
    }

    private fun format(value: Long): String {
        val chars = CharArray(13)
        var temp = value
        for (i in 12 downTo 0) {
            chars[i] = ALPHABET[(temp and 0x1FL).toInt()]
            temp = temp ushr 5
        }
        return String(chars)
    }

    fun timestampMicros(rkey: String): Long? {
        if (rkey.length != 13) return null
        var value = 0L
        for (ch in rkey) {
            val idx = ALPHABET.indexOf(ch)
            if (idx < 0) return null
            value = (value shl 5) or idx.toLong()
        }
        return value ushr 10
    }
}
