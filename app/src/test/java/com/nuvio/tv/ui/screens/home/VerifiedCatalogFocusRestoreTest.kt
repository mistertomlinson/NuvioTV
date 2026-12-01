package com.nuvio.tv.ui.screens.home

import org.junit.Assert.*
import org.junit.Test

class VerifiedCatalogFocusRestoreTest {

    private fun pendingRestore() =
        PendingRowFocusHolder().apply {
            key = "new-releases"
            index = 1
            suppressBringIntoView = true
            nonce = 7
            savedRestoreNonce = 7
        }

    @Test
    fun wrongRowCannotConfirmSavedRestore() {
        val restore = pendingRestore()

        restore.recordConfirmedFocus("my-list", 0)

        assertFalse(restore.matchesConfirmedCatalogRestore(7))
        assertTrue(restore.verifiedCatalogRestorePending)

        restore.recordConfirmedFocus("new-releases", 1)

        assertTrue(restore.matchesConfirmedCatalogRestore(7))
    }

    @Test
    fun newHandoffCannotUseOldPhysicalFocusConfirmation() {
        val restore = pendingRestore()

        restore.recordConfirmedFocus("new-releases", 1)
        assertTrue(restore.matchesConfirmedCatalogRestore(7))

        restore.clearConfirmedFocus()

        assertFalse(restore.matchesConfirmedCatalogRestore(7))
        assertTrue(restore.verifiedCatalogRestorePending)

        restore.recordConfirmedFocus("new-releases", 1)
        assertTrue(restore.matchesConfirmedCatalogRestore(7))
    }

    @Test
    fun wrongIndexCannotConfirmSavedRestore() {
        val restore = pendingRestore()

        restore.recordConfirmedFocus("new-releases", 0)

        assertFalse(restore.matchesConfirmedCatalogRestore(7))
    }

    @Test
    fun supersededRestoreCannotClearNewRequest() {
        val restore = pendingRestore()

        restore.nonce = 8
        restore.key = "another-row"
        restore.index = 2
        restore.savedRestoreNonce = 8

        assertFalse(restore.finishVerifiedCatalogRestore(7))
        assertEquals("another-row", restore.key)
        assertEquals(8, restore.nonce)
    }

    @Test
    fun completingRestoreReleasesSuppression() {
        val restore = pendingRestore()

        restore.recordConfirmedFocus("new-releases", 1)

        assertTrue(restore.matchesConfirmedCatalogRestore(7))
        assertTrue(restore.finishVerifiedCatalogRestore(7))
        assertNull(restore.key)
        assertNull(restore.index)
        assertFalse(restore.suppressBringIntoView)
    }

    @Test
    fun continueWatchingKeepsExistingRestoreBehavior() {
        val restore = pendingRestore()
        restore.key = "continue_watching"

        assertTrue(restore.savedRestorePending)
        assertFalse(restore.verifiedCatalogRestorePending)
        assertFalse(restore.finishVerifiedCatalogRestore(7))
    }
}
