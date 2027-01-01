package com.suibian.sunfile

import com.suibian.sunfile.data.TextPatch
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class TextPatchRegressionTest {
    @Test fun coarseFallbackOnlyReplacesTheUnalignedRegion() {
        fun version(prefix: String) = "keep\r\n" + (1..1300).joinToString("") { "$prefix$it\n" } + "end"
        val original = version("a")
        val revised = version("b")
        val patch = TextPatch.between(original, revised)
        assertEquals(6, patch.changes.single().start)
        assertEquals(2, patch.changes.single().line)
        assertEquals(original, patch.merge(emptySet()))
        assertEquals(revised, patch.merge(setOf(0)))
    }

    @Test fun exactAndIndependentPartialApplication() {
        val random = Random(410)
        val pieces = listOf("", "a", "b\n", "甲\r\n", "🙂\n", "\n")
        repeat(1000) {
            val before = (0 until random.nextInt(15)).joinToString("") { pieces.random(random) }
            val after = (0 until random.nextInt(15)).joinToString("") { pieces.random(random) }
            val patch = TextPatch.between(before, after)
            assertEquals(before, patch.merge(emptySet()))
            assertEquals(after, patch.merge(patch.changes.indices.toSet()))
            patch.changes.forEachIndexed { i, change ->
                assertEquals(before.substring(0, change.start) + change.inserted +
                    before.substring(change.start + change.removed.length), patch.merge(setOf(i)))
            }
        }
    }
}
