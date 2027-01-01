package com.suibian.sunfile

import com.suibian.sunfile.ui.editor.VirtualDocument
import com.suibian.sunfile.ui.editor.VirtualEditorState
import org.junit.Assert.*
import org.junit.Test

class VirtualMultiEditTest {
    @Test fun batchReplaceIsOneUndoStep() {
        val editor = VirtualEditorState("foo x foo\nfoo")
        assertEquals(3, VirtualDocument("foo x foo\nfoo").replaceAllOccurrences("foo", "bar"))
        assertEquals("bar x bar\nbar", editor.document.snapshotText())
        assertTrue(editor.undo())
        assertEquals("foo x foo\nfoo", editor.document.snapshotText())
        assertTrue(editor.redo())
        assertEquals("bar x bar\nbar", editor.document.snapshotText())
    }
    @Test fun caseSensitiveAndEmptyQueriesAreBounded() {
        val editor = VirtualEditorState("Foo foo")
        assertEquals(1, VirtualDocument("Foo foo").replaceAllOccurrences("foo", "x", ignoreCase = false))
        assertEquals("Foo x", editor.document.snapshotText())
        assertEquals(0, VirtualDocument("Foo foo").replaceAllOccurrences("", "bad"))
    }
}
