package com.netonstream.privchat.sdk.dto

data class SyncStateEntry(
    val channelId: ULong,
    val channelType: Int,
    val localPts: ULong,
    val serverPts: ULong,
    val needsSync: Boolean,
    val lastSyncAt: Long?,
    /** False until a validated server observation. Zero alone is not evidence of sync. */
    val serverPtsKnown: Boolean = true,
    val unread: Int = 0,
)
