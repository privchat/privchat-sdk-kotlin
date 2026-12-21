package com.netonstream.privchat.sdk

import com.netonstream.privchat.sdk.dto.SearchedUserDto
import kotlin.test.Test
import kotlin.test.assertEquals

class RefreshedProfileTest {
    private val remote = SearchedUserDto(42u, "ada", "Ada", null, 0, 0u, true, false, true)

    @Test fun localDisplayCannotOverrideRemoteRelationship() {
        val cached = remote.copy(nickname = "newer", avatarUrl = "file://avatar",
            isFriend = false, canSendMessage = true, isFollow = false)
        assertEquals(remote.copy(nickname = cached.nickname, avatarUrl = cached.avatarUrl),
            remote.withLocalDisplay(cached))
    }

    @Test fun missingOrUnrelatedDisplayUsesRemote() {
        assertEquals(remote, remote.withLocalDisplay(null))
        assertEquals(remote, remote.withLocalDisplay(remote.copy(userId = 7u, nickname = "other")))
    }
}
