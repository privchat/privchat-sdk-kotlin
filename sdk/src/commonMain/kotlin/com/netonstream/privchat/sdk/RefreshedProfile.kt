package com.netonstream.privchat.sdk

import com.netonstream.privchat.sdk.dto.SearchedUserDto

// StoredUser can have a newer display name or cached avatar, but its default
// relationship flags cannot represent a conversation-scoped server decision.
internal fun SearchedUserDto.withLocalDisplay(local: SearchedUserDto?): SearchedUserDto {
    if (local == null || local.userId != userId) return this
    return copy(username = local.username, nickname = local.nickname, avatarUrl = local.avatarUrl)
}
