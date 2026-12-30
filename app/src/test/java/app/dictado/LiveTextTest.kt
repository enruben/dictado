package app.dictado

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveTextTest {

    /** A text field with a cursor, recording each change like keystrokes would. */
    private class FakeField(text: String = "", var knowsText: Boolean = true) : LiveText.Editor {
        val sb = StringBuilder(text)
        var cursor = text.length
        var deleted = 0
        var typed = 0

        override fun textBeforeCursor(): CharSequence? = if (knowsText) sb.substring(0, cursor) else null

        override fun replace(delete: Int, insert: String): Boolean {
            sb.delete(cursor - delete, cursor); cursor -= delete
            sb.insert(cursor, insert); cursor += insert.length
            deleted += delete; typed += insert.length
            return true
        }

        override fun toString() = sb.toString()
    }

    @Test fun partialsAreRewrittenThenCommitted() {
        val f = FakeField()
        val t = LiveText(f)
        t.update("", "Hola")
        t.update("", "Hola que")
        t.update("", "Hola, qué tal")
        assertEquals("Hola, qué tal", f.toString())
        t.update("Hola, ¿qué tal?", "")
        assertEquals("Hola, ¿qué tal?", f.toString())
        t.update("", "Bien")
        assertEquals("Hola, ¿qué tal? Bien", f.toString())
        t.update("Bien.", "")
        assertEquals("Hola, ¿qué tal? Bien.", f.toString())
    }

    @Test fun growingSentenceIsOnlyAppended() {
        val f = FakeField()
        val t = LiveText(f)
        t.update("", "uno")
        t.update("", "uno dos")
        t.update("", "uno dos tres")
        assertEquals(0, f.deleted)
        assertEquals("uno dos tres".length, f.typed)
    }

    @Test fun commitWithFollowingPartialKeepsBoth() {
        val f = FakeField()
        val t = LiveText(f)
        t.update("", "Primera frase segunda")
        t.update("Primera frase.", "Segunda")
        assertEquals("Primera frase. Segunda", f.toString())
        t.update("Segunda parte.", "")
        assertEquals("Primera frase. Segunda parte.", f.toString())
    }

    @Test fun addsSpaceAfterExistingText() {
        val f = FakeField("Nota:")
        val t = LiveText(f)
        t.update("", "comprar pan")
        assertEquals("Nota: comprar pan", f.toString())
        t.update("Comprar pan.", "")
        assertEquals("Nota: Comprar pan.", f.toString())
    }

    @Test fun terminalWithoutSurroundingTextSpacesLaterSentences() {
        val f = FakeField(knowsText = false)
        val t = LiveText(f)
        t.update("git status", "")
        t.update("", "y log")
        assertEquals("git status y log", f.toString())
    }

    @Test fun pauseEllipsisIsNotTyped() {
        val f = FakeField()
        val t = LiveText(f)
        t.update("", "Estoy pensando...")
        assertEquals("Estoy pensando", f.toString())
        t.update("", "Estoy pensando en algo")
        assertEquals("Estoy pensando en algo", f.toString())
    }

    @Test fun finishRemovesLeftoverPartial() {
        val f = FakeField("A")
        val t = LiveText(f)
        t.update("", "ruido")
        t.update("", "")
        assertEquals("A", f.toString())
    }

    @Test fun editorThatCannotRewriteGetsOnlyFinalWords() {
        val f = object : LiveText.Editor {
            val sb = StringBuilder()
            override fun textBeforeCursor() = sb.toString()
            override fun replace(delete: Int, insert: String): Boolean {
                if (delete > 0) return false
                sb.append(insert); return true
            }
        }
        val t = LiveText(f)
        t.update("", "hola")
        t.update("", "hola mundo")   // needs no delete: appended
        t.update("", "Hola mundo")   // needs a delete: refused, partials off
        t.update("Hola mundo.", "")
        assertEquals("hola mundo Hola mundo.", f.sb.toString())
    }
}
