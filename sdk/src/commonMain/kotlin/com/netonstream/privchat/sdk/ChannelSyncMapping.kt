package com.netonstream.privchat.sdk

import com.netonstream.privchat.sdk.dto.SyncStateEntry
import uniffi.privchat_sdk_ffi.ChannelSyncState

internal fun ChannelSyncState.toSyncEntry() = SyncStateEntry(
    channelId = channelId,
    channelType = channelType,
    localPts = localPts,
    serverPts = serverPts ?: 0uL,
    serverPtsKnown = serverPts != null,
    needsSync = needsSync,
    unread = unread,
    lastSyncAt = null,
)
