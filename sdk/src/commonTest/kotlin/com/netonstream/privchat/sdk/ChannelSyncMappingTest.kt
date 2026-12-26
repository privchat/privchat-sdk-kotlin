package com.netonstream.privchat.sdk

import kotlin.test.*
import uniffi.privchat_sdk_ffi.ChannelSyncState

class ChannelSyncMappingTest {
    @Test fun unreadAndProgressAreIndependent() {
        val high = ULong.MAX_VALUE
        val synced = ChannelSyncState(9uL, 1, 4, high, high, false).toSyncEntry()
        assertEquals(high, synced.localPts)
        assertEquals(high, synced.serverPts)
        assertEquals(4, synced.unread)
        assertFalse(synced.needsSync)
        val gap = ChannelSyncState(9uL, 1, 0, high - 1uL, high, true).toSyncEntry()
        assertTrue(gap.needsSync)
        assertEquals(high - 1uL, gap.localPts)
        assertEquals(high, gap.serverPts)
    }

    @Test fun unknownHeadIsNotAnEmptyChannel() {
        val unknown = ChannelSyncState(1uL, 1, 0, 0uL, null, true).toSyncEntry()
        val empty = ChannelSyncState(1uL, 1, 0, 0uL, 0uL, false).toSyncEntry()
        assertFalse(unknown.serverPtsKnown)
        assertTrue(unknown.needsSync)
        assertTrue(empty.serverPtsKnown)
        assertFalse(empty.needsSync)
    }
}
