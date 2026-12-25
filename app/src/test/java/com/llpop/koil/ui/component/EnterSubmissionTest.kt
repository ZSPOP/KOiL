package com.llpop.koil.ui.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "IME delivered Enter as content" predicate, shared by the whitespace / decimal / digits transformations.
 *
 * The old test (`cleaned.isEmpty() && inserted.isNotBlank()`) meant different things in each transformation: in the
 * whitespace field the two halves were mutually exclusive, so Enter never jumped; in the numeric fields one illegal
 * character satisfied both, so pasting `a` jumped a field. These cases pin the predicate itself, which is now the same
 * for all three.
 */
class EnterSubmissionTest {

    @Test
    fun `a single space counts as Enter`() {
        // Chinese IMEs submit Enter as one space character
        assertTrue(isEnterSubmission(" "))
    }

    @Test
    fun `a single newline counts as Enter`() {
        // Latin IMEs submit Enter as a newline
        assertTrue(isEnterSubmission("\n"))
    }

    @Test
    fun `a single illegal character does not count as Enter`() {
        // A letter in an amount field is stripped, but it must not move the focus to the next field
        assertFalse(isEnterSubmission("a"))
    }

    @Test
    fun `a pasted blank chunk does not count as Enter`() {
        assertFalse(isEnterSubmission("   "))
    }

    @Test
    fun `a multi character paste containing a newline does not count as Enter`() {
        assertFalse(isEnterSubmission("12\n34"))
    }

    @Test
    fun `ordinary typing does not count as Enter`() {
        assertFalse(isEnterSubmission("7"))
        assertFalse(isEnterSubmission(""))
    }
}
