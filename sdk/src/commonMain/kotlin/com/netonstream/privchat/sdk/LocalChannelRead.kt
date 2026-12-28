package com.netonstream.privchat.sdk

import com.netonstream.privchat.sdk.dto.MessageEntry
import com.netonstream.privchat.sdk.dto.SyncStateEntry

data class LocalChannelRead(val state: SyncStateEntry, val messages: List<MessageEntry>)

internal fun validateLocalChannelPage(keys: List<Pair<ULong, Int>>, messageLimit: Int) {
    require(keys.size in 1..64 && messageLimit in 0..40 && keys.size * messageLimit <= 640)
    require(keys.all { (id, type) -> id != 0uL && type in 0..255 })
}
