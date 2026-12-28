package com.netonstream.privchat.sdk

import kotlin.test.Test
import kotlin.test.assertFailsWith

class LocalChannelReadTest {
    @Test
    fun cursorAndTimelineBudgets() {
        val keys = List(64) { (it + 1).toULong() to 2 }
        validateLocalChannelPage(keys, 0)
        validateLocalChannelPage(keys.take(16), 40)
        validateLocalChannelPage(listOf(ULong.MAX_VALUE to 1), 1)
        for ((page, limit) in listOf(
            emptyList<Pair<ULong, Int>>() to 0,
            (keys + keys) to 0, keys.take(17) to 40,
            keys.take(1) to 41, keys to -1,
            listOf(0uL to 1) to 0, listOf(1uL to -1) to 0, listOf(1uL to 256) to 0,
        )) assertFailsWith<IllegalArgumentException> { validateLocalChannelPage(page, limit) }
    }
}
