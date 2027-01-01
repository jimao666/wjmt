package com.suibian.sunfile

import com.suibian.sunfile.ui.editor.VirtualEditorState
import org.junit.Assert.*
import org.junit.Test

class VirtualMultiEditTest {
    @Test fun batchReplaceIsOneUndoStep() {
        val editor = VirtualEditorState("foo x foo\nfoo")
        assertEquals(3, editor.document.replaceAllOccurrences("foo", "bar"))
        assertEquals("bar x bar\nbar", editor.document.snapshotText())
        assertTrue(editor.undo())
        assertEquals("foo x foo\nfoo", editor.document.snapshotText())
        assertTrue(editor.redo())
        assertEquals("bar x bar\nbar", editor.document.snapshotText())
    }
    @Test fun caseSensitiveAndEmptyQueriesAreBounded() {
        val editor = VirtualEditorState("Foo foo")
        assertEquals(1, editor.document.replaceAllOccurrences("foo", "x", ignoreCase = false))
        assertEquals("Foo x", editor.document.snapshotText())
        assertEquals(0, editor.document.replaceAllOccurrences("", "bad"))
    }
}
