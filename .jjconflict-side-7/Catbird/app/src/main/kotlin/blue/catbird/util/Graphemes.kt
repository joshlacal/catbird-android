package blue.catbird.util

import java.text.BreakIterator

object Graphemes {
    fun count(s: String): Int {
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        var n = 0
        while (it.next() != BreakIterator.DONE) n++
        return n
    }
}
