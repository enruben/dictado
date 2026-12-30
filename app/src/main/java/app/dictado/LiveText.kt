package app.dictado

/**
 * Keeps the dictated text in the field while the user speaks.
 *
 * Final (committed) words stay where they are. The provisional words after them are rewritten in place each time
 * the recognizer changes its mind. Only the part that differs is deleted and typed again, so a growing sentence is
 * mostly appended, which matters for editors such as terminals that see each change as keystrokes.
 */
class LiveText(private val editor: Editor) {

    interface Editor {
        /** The text right before the cursor (one character is enough), or null if the editor cannot say. */
        fun textBeforeCursor(): CharSequence?

        /** Deletes [delete] characters before the cursor, then types [insert] there. False if it could not. */
        fun replace(delete: Int, insert: String): Boolean
    }

    /** Provisional text now in the field, right before the cursor (with its leading space, if any). */
    private var live = ""
    private var wroteAny = false
    private var partials = true

    /** Applies one batch of recognizer output: newly committed words, then the current provisional words. */
    fun update(committed: String, partial: String) {
        val shown = if (partials) partial.removeSuffix("...").removeSuffix("…").trimEnd() else ""
        val sep = if (live.isNotEmpty()) (if (live.startsWith(" ")) " " else "") else separator()
        val body = listOf(committed, shown).filter { it.isNotEmpty() }.joinToString(" ")
        val desired = if (body.isEmpty()) "" else sep + body
        if (desired != live) {
            val keep = desired.commonPrefixWith(live).length
            if (!editor.replace(live.length - keep, desired.substring(keep))) {
                // The editor cannot rewrite text: from now on only final words go in.
                partials = false
                live = ""
                if (committed.isNotEmpty() && editor.replace(0, separator() + committed)) wroteAny = true
                return
            }
        }
        live = if (committed.isNotEmpty()) desired.removePrefix(sep + committed) else desired
        if (committed.isNotEmpty()) wroteAny = true
    }

    private fun separator(): String {
        val before = editor.textBeforeCursor()
        val space = if (before != null) before.isNotEmpty() && !before.last().isWhitespace() else wroteAny
        return if (space) " " else ""
    }
}
