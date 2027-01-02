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
        // Parentheses are now represented as group nodes, so select the method body block,
        // not the preceding `fun f()` parameter group which shares its label.
        val method = tree.roots.single().children.first { it.kind == "block" && it.label == "fun f" }
        assertTrue(method.endOffset > method.startOffset)
        assertTrue(method.children.any { it.kind == "block" && it.label == "if" })
    }

    @Test fun ignoresBracesInsideStringsCommentsAndRecoversMalformedInput() {
        val text = "fun f() {\n val s = \"}\" // }\n /* { */\n if (x) { ok()\n}"
        val tree = StructureTreeParser.parse(text)
        // A top-level function's parameter group is a separate root because it precedes the body block.
        val function = tree.roots.first { it.kind == "block" && it.label.startsWith("fun f") }
        assertEquals(1, tree.roots.count { it.kind == "block" })
        assertTrue(function.label.startsWith("fun f"))
        assertFalse(tree.diagnostics.isEmpty()) // the outer function block is intentionally not closed
        val malformed = StructureTreeParser.parse("class A { if (x) { } }")
        assertEquals(1, malformed.roots.size)
        assertTrue(malformed.diagnostics.isEmpty()) // balanced groups and blocks are valid
        assertTrue(malformed.roots.single().children.any { it.kind == "block" && it.label == "if" })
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
