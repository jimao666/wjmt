package com.suibian.sunfile

import com.suibian.sunfile.ui.editor.StructureTreeParser
import org.junit.Assert.*
import org.junit.Test

class StructureTreeTest {
    @Test fun createsNestedNamedNodesAndRanges() {
        val text = "class A {\n fun f() {\n  if (x) { y() }\n }\n}"
        val tree = StructureTreeParser.parse(text)
        assertEquals(1, tree.roots.size)
        assertEquals("class A", tree.roots.single().label)
        val method = tree.roots.single().children.first { it.label == "fun f" }
        assertTrue(method.endOffset > method.startOffset)
        assertTrue(method.children.any { it.label == "if" })
    }

    @Test fun ignoresBracesInsideStringsCommentsAndRecoversMalformedInput() {
        val text = "fun f() {\n val s = \"}\" // }\n /* { */\n if (x) { ok()\n}"
        val tree = StructureTreeParser.parse(text)
        assertEquals(1, tree.roots.size)
        assertTrue(tree.roots.single().label.startsWith("fun f"))
        assertFalse(tree.diagnostics.isEmpty()) // the `if` block is intentionally not closed
        val malformed = StructureTreeParser.parse("class A { if (x) { } }")
        assertEquals(1, malformed.roots.size)
        val broken = StructureTreeParser.parse("{ { }")
        assertFalse(broken.roots.isEmpty())
        assertTrue(broken.diagnostics.any { it.startsWith("未闭合") })
    }

    @Test fun truncatesHugeInputAndCapsNodes() {
        val tree = StructureTreeParser.parse("(".repeat(StructureTreeParser.MAX_CHARS + 1))
        assertTrue(tree.truncated)
        assertTrue(tree.diagnostics.isNotEmpty())
    }
}
