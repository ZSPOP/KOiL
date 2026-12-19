package com.llpop.koil

import com.llpop.koil.data.update.UpdatePersistAction
import com.llpop.koil.data.update.UpdateTarget
import com.llpop.koil.data.update.advancesLastCheckAt
import com.llpop.koil.data.update.resolvePersistAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three-state basis of "how a check result is persisted" (Write / Clear / Keep).
 *
 * The measured failure in 1.1.15: within the 1–3 minutes when V1.1.16's Gitee release existed but its apk asset was still uploading,
 * a check ran and stored (V1.1.16, empty direct link); tapping update fell back to the browser, and the 45-minute throttle blocked a re-check,
 * so the user saw "an update is available, but tapping only ever opens the browser". Tapping now re-checks on the spot, but an empty direct link still must not be persisted —
 * that would make a user who already has a working link tap for nothing, in a round that could have been filled by the next check.
 *
 * The three branches must be asserted independently: testing Write alone is not testing this change's core (Keep vs Clear lives entirely in the other two).
 */
class UpdatePersistActionTest {

    private val url = "https://gitee.com/ZSPOP/KOiL/releases/download/V1.1.16/KOiL-V1.1.16-vc233-release.apk"

    @Test
    fun `a working direct link and a genuinely newer version is written and the throttle advances`() {
        val action = resolvePersistAction("V1.1.16", url, true)

        assertEquals(UpdatePersistAction.Write(UpdateTarget("V1.1.16", url)), action)
        assertTrue(action.advancesLastCheckAt)
    }

    @Test
    fun `an empty direct link keeps the last working link and does not advance the throttle`() {
        // keep: do not clear the working link already in the library, so the banner and dot do not vanish just for hitting the window
        val blank = resolvePersistAction("V1.1.16", "", true)
        assertEquals(UpdatePersistAction.Keep, blank)

        val spaces = resolvePersistAction("V1.1.16", "   ", true)
        assertEquals(UpdatePersistAction.Keep, spaces)

        // do not advance: otherwise the next cold start, which should re-check and fill the link, is skipped by the 45-minute window
        assertFalse(blank.advancesLastCheckAt)
        assertFalse(spaces.advancesLastCheckAt)
    }

    @Test
    fun `not newer than this build is cleared and the throttle advances`() {
        // clear even when the direct link works: the library keeps no entry pointing at a lower version
        val action = resolvePersistAction("V1.1.15", url, false)

        assertEquals(UpdatePersistAction.Clear, action)
        assertTrue(action.advancesLastCheckAt)

        // pin "Clear outranks Keep": when not-updating and an empty direct link hold together it must clear, never fall into the keep branch.
        // These two lines are the only assertion of branch priority — swapping !newer and isBlank in the when keeps the cases above green,
        // but a non-updating release hitting a "source package only" mirror window would keep the old value forever and lastCheckAt would never advance.
        assertEquals(UpdatePersistAction.Clear, resolvePersistAction("V1.1.15", "", false))
        assertTrue(resolvePersistAction("V1.1.15", "", false).advancesLastCheckAt)
    }
}
