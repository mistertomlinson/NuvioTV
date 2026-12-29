package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingOriginalsRecoveryTest {
    private fun action(
        home: Boolean = false,
        due: Boolean = true,
        running: Boolean = false,
        ready: Boolean = false,
        pendingSeasonal: Boolean = false,
        runningSeasonal: Boolean = false,
        readySeasonal: Boolean = false,
        last: Long? = null,
        now: Long = 180_000L
    ) = streamingOriginalsRecoveryAction(
        home, due, running, ready,
        pendingSeasonal, runningSeasonal, readySeasonal,
        now, last
    )

    @Test
    fun `active Home never performs additional recovery work`() {
        assertEquals(StreamingOriginalsRecoveryAction.NONE, action(home = true))
        assertEquals(
            StreamingOriginalsRecoveryAction.NONE,
            action(home = true, pendingSeasonal = true, readySeasonal = true)
        )
    }

    @Test
    fun `completed refresh is not repeated`() {
        assertEquals(StreamingOriginalsRecoveryAction.NONE, action(due = false))
    }

    @Test
    fun `running or ready stages are not duplicated`() {
        assertEquals(StreamingOriginalsRecoveryAction.NONE, action(running = true))
        assertEquals(StreamingOriginalsRecoveryAction.NONE, action(ready = true))
        assertEquals(
            StreamingOriginalsRecoveryAction.NONE,
            action(runningSeasonal = true, pendingSeasonal = true)
        )
    }

    @Test
    fun `outstanding refresh can retry without another checkpoint`() {
        assertEquals(
            StreamingOriginalsRecoveryAction.START_STREAMING_ORIGINALS,
            action()
        )
    }

    @Test
    fun `completed Seasonal stage cannot indefinitely block Streaming Originals`() {
        assertEquals(
            StreamingOriginalsRecoveryAction.APPLY_SEASONAL,
            action(pendingSeasonal = true, readySeasonal = true)
        )
        assertEquals(
            StreamingOriginalsRecoveryAction.START_STREAMING_ORIGINALS,
            action()
        )
    }

    @Test
    fun `failed Seasonal stage can be retried without overlapping refreshes`() {
        assertEquals(
            StreamingOriginalsRecoveryAction.RETRY_SEASONAL,
            action(pendingSeasonal = true)
        )
    }

    @Test
    fun `recovery attempts are rate limited`() {
        assertEquals(
            StreamingOriginalsRecoveryAction.NONE,
            action(last = 1L)
        )
        assertEquals(
            StreamingOriginalsRecoveryAction.START_STREAMING_ORIGINALS,
            action(last = 0L)
        )
    }
}
