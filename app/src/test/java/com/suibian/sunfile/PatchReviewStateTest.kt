package com.suibian.sunfile

import com.suibian.sunfile.ui.PatchReviewState

/** Standalone checks for the state and callback contract used by the AI preview dialog. */
object PatchReviewStateTest {
    @JvmStatic fun main(args: Array<String>) {
        startsUnselectedAndAppliesOnlyExplicitlyChosenChanges()
        toggleAllAndIndividualToggleKeepSelectionConsistent()
        invalidSelectionIsRejectedAndCancelDoesNotMutateSource()
        unchangedInputReportsEmptyStateAndCannotApply()
        diffFailureIsShownAndCannotApply()
        appliedTextKeepsUntouchedOriginalRegionExactly()
        println("PatchReviewStateTest: 6 checks passed")
    }

    private fun startsUnselectedAndAppliesOnlyExplicitlyChosenChanges() {
        val before = "first\nkeep\nlast\n"
        val after = "FIRST\nkeep\nLAST\n"
        val review = PatchReviewState.create(before, after)
        check(review.changes.size == 2)
        check(!review.canApply && review.appliedText() == null)
        review.toggle(0)
        check(review.selectedIndices == setOf(0))
        check(review.canApply)
        check(review.appliedText() == "FIRST\nkeep\nlast\n")
        review.toggle(1)
        check(review.appliedText() == after)
    }

    private fun toggleAllAndIndividualToggleKeepSelectionConsistent() {
        val review = PatchReviewState.create("a\nb\nc\n", "A\nb\nC\n")
        review.toggleAll()
        check(review.selectedIndices == setOf(0, 1))
        check(review.appliedText() == "A\nb\nC\n")
        review.toggle(0)
        check(review.selectedIndices == setOf(1))
        check(review.appliedText() == "a\nb\nC\n")
        review.toggleAll()
        check(review.selectedIndices == setOf(0, 1))
        review.toggleAll()
        check(review.selectedIndices.isEmpty())
        check(!review.canApply && review.appliedText() == null)
    }

    private fun invalidSelectionIsRejectedAndCancelDoesNotMutateSource() {
        val original = "original\ntext\n"
        val review = PatchReviewState.create(original, "changed\ntext\n")
        check(review.patch?.original == original)
        check(runCatching { review.toggle(review.changes.size) }.isFailure)
        check(review.patch?.merge(emptySet()) == original)
        check(!review.canApply)
    }

    private fun unchangedInputReportsEmptyStateAndCannotApply() {
        val review = PatchReviewState.create("same\n", "same\n")
        check(review.changes.isEmpty())
        check(review.emptyMessage == "内容一致")
        check(!review.canApply && review.appliedText() == null)
    }

    private fun diffFailureIsShownAndCannotApply() {
        val oversized = "x".repeat(2_000_001)
        val review = PatchReviewState.create(oversized, oversized)
        check(review.patch == null)
        check(review.errorMessage != null)
        check(review.emptyMessage?.contains("200 万字符") == true)
        check(!review.canApply && review.appliedText() == null)
    }

    private fun appliedTextKeepsUntouchedOriginalRegionExactly() {
        val before = "prefix\r\nchosen old\r\nsuffix without newline"
        val after = "prefix\r\nchosen new\r\nsuffix without newline"
        val review = PatchReviewState.create(before, after)
        review.toggleAll()
        check(review.appliedText() == "prefix\r\nchosen new\r\nsuffix without newline")
    }
}
