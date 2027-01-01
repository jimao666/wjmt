package com.suibian.sunfile

import com.suibian.sunfile.ui.editor.MultiCursorSet
import com.suibian.sunfile.ui.editor.VirtualDocument
import com.suibian.sunfile.ui.editor.VirtualDocument
import com.suibian.sunfile.ui.editor.VirtualEditorState
import org.junit.Assert.*
import org.junit.Test

class MultiCursorTest {
    @Test fun normalizedPositionsAreSortedUniqueAndClamped() {
        assertEquals(listOf(0, 2, 9, 10), MultiCursorSet(listOf(9, 2, 2, -4, 30)).normalized(10).offsets)
    }

    @Test fun typingReplacesEachSelectedWordAsOneUndoStep() {
        val editor = VirtualEditorState("one two one")
        editor.multiCursorOffsets = listOf(0, 8)
        editor.multiCursorLength = 3
        assertEquals(2, editor.replaceMultiCursor("red"))
        assertEquals("red two red", editor.document.snapshotText())
        assertTrue(editor.undo())
        assertEquals("one two one", editor.document.snapshotText())
        assertFalse(editor.undo())
    }

    @Test fun laterTypingUsesMovedCursorsAndUndoRestoresThem() {
        val editor = VirtualEditorState("foo x foo")
        editor.multiCursorOffsets = listOf(0, 6)
        editor.multiCursorLength = 3
        assertEquals(2, editor.replaceMultiCursor("long"))
        assertEquals("long x long", editor.document.snapshotText())
        assertEquals(listOf(4, 11), editor.multiCursorOffsets)
        assertEquals(2, editor.replaceMultiCursor("!"))
        assertEquals("long! x long!", editor.document.snapshotText())
        assertTrue(editor.undo())
        assertEquals("long x long", editor.document.snapshotText())
        assertEquals(listOf(4, 11), editor.multiCursorOffsets)
        assertTrue(editor.undo())
        assertEquals("foo x foo", editor.document.snapshotText())
        assertEquals(listOf(0, 6), editor.multiCursorOffsets)
        assertTrue(editor.redo())
        assertEquals("long x long", editor.document.snapshotText())
        assertEquals(listOf(4, 11), editor.multiCursorOffsets)
    }

    @Test fun backspaceAndDeleteApplyAtEveryCursorAndUndo() {
        val back = VirtualEditorState("one two one")
        back.multiCursorOffsets = listOf(3, 11)
        assertEquals(2, back.deleteMultiCursor(backward = true))
        assertEquals("on two on", back.document.snapshotText())
        assertEquals(listOf(2, 9), back.multiCursorOffsets)
        assertTrue(back.undo())
        assertEquals("one two one", back.document.snapshotText())
        assertEquals(listOf(3, 11), back.multiCursorOffsets)
        assertTrue(back.redo())
        assertEquals("on two on", back.document.snapshotText())

        val forward = VirtualEditorState("one two one")
        forward.multiCursorOffsets = listOf(0, 8)
        assertEquals(2, forward.deleteMultiCursor(backward = false))
        assertEquals("ne two ne", forward.document.snapshotText())
    }

    @Test fun ordinaryPrimaryCursorEditDisarmsStaleSecondaryCursors() {
        val editor = VirtualEditorState("abc abc")
        editor.multiCursorOffsets = listOf(0, 4)
        editor.multiCursorLength = 3
        assertTrue(editor.insertAtCaret("X"))
        assertEquals("Xabc abc", editor.document.snapshotText())
        assertTrue(editor.multiCursorOffsets.isEmpty())
        assertEquals(0L, editor.multiCursorLength)
        assertTrue(editor.undo())
        assertEquals("abc abc", editor.document.snapshotText())
    }

    @Test fun ordinaryDeleteDisarmsMultiCursorAndKeepsUnicodeWhole() {
        val editor = VirtualEditorState("A😀B")
        editor.setSelection(3, 3)
        editor.multiCursorOffsets = listOf(3)
        assertTrue(editor.backspace())
        assertEquals("AB", editor.document.snapshotText())
        assertTrue(editor.multiCursorOffsets.isEmpty())
        assertTrue(editor.undo())
        assertEquals("A😀B", editor.document.snapshotText())
    }

    @Test fun overlappingCursorsAreSkippedWithoutCorruption() {
        val doc = VirtualDocument("abcdef")
        assertEquals(1, MultiCursorSet(listOf(1, 2)).replace(doc, 3, "x"))
        assertEquals("axef", doc.snapshotText())
        assertTrue(doc.undo())
        assertEquals("abcdef", doc.snapshotText())
    }

    @Test fun caseSensitiveAndEmptyBatchAreSafe() {
        val editor = VirtualEditorState("Foo foo")
        editor.multiCursorOffsets = listOf(0, 4)
        editor.multiCursorLength = 3
        assertEquals(2, editor.replaceMultiCursor("x"))
        assertEquals("x x", editor.document.snapshotText())
        assertEquals(0, VirtualDocument("").replaceAllOccurrences("", "bad"))
    }
}
