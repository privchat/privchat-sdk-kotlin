package com.netonstream.privchat.sdk

import com.netonstream.privchat.sdk.dto.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 解析服务器 URL 为 ServerEndpoint（使用 SDK 内置解析逻辑）
 * 支持 quic://, wss://, ws://, tcp://
 */
expect fun parseServerUrl(url: String): ServerEndpoint?

/**
 * Privchat SDK 客户端 - 符合 [SDK_API_CONTRACT](https://github.com/privchat/privchat-sdk/blob/main/docs/SDK_API_CONTRACT.md)
 *
 * expect/actual 由各平台实现，API 与 privchat-sdk-android / privchat-sdk-swift 保持一致。
 */
expect class PrivchatClient private constructor() {
    /** Transport for typed call control; uses existing FFI, without regenerating bindings. */
    internal suspend fun callRpc(route: String, body: String): Result<String>
    // ========== Client ==========
    suspend fun connect(): Result<Unit>
    suspend fun disconnect(): Result<Unit>
    suspend fun setNetworkHint(hint: NetworkHint): Result<Unit>
    /** Release the underlying SDK handle. Call when this client is no longer needed (e.g. after disconnect on failure). */
    fun close()
    fun isConnected(): Boolean
    fun connectionState(): ConnectionState
    fun currentUserId(): ULong?
    suspend fun shutdown(): Result<Unit>
    suspend fun nextEvent(timeoutMs: ULong = 1000u): Result<SdkEventEnvelope?>
    suspend fun recentEvents(limit: ULong = 100u): Result<List<SdkEventEnvelope>>
    fun observeEvents(timeoutMs: ULong = 1000u): Flow<SdkEventEnvelope>
    fun enterBackground(): Result<Unit>
    fun enterForeground(): Result<Unit>

    // ========== Timezone (TIMEZONE_SPEC) ==========
    // 纯本地计算，不触网：UTC 毫秒在数据层永不偏移，时区只影响格式化输出。
    /** 设置显示时区（IANA ID，如 "Asia/Ho_Chi_Minh"）。非法 ID 报错且保留原配置。 */
    fun setDisplayTimezone(zoneId: String): Result<Unit>
    /** 获取当前显示时区 IANA ID。 */
    fun getDisplayTimezone(): Result<String>
    /** 重置显示时区为设备系统默认。 */
    fun resetDisplayTimezone(): Result<Unit>
    /** 消息气泡时间 "HH:mm"，按实例配置时区。millis <= 0 返回空串。 */
    fun formatMessageTime(millis: Long): Result<String>
    /** 会话列表时间（今天 HH:mm / 昨天 / 周X / MM-dd），按实例配置时区，"现在" 取当前 UTC。 */
    fun formatConversationTime(millis: Long): Result<String>
    /** 消息时间分隔符（今天/昨天/MM月dd日/yyyy年MM月dd日 + HH:mm），按实例配置时区。 */
    fun formatSeparatorTime(millis: Long): Result<String>
    /** UTC 毫秒 → 指定 IANA 时区的本地日期时间分量（原子能力，不依赖实例配置时区）。 */
    fun epochMillisToLocalDateTime(millis: Long, zoneId: String): Result<LocalDateTimeParts>
    /** 设备系统时区的 IANA ID（原子能力）。 */
    fun systemDefaultTimezoneId(): Result<String>

    // ========== Auth ==========
    suspend fun register(username: String, password: String, deviceId: String): Result<AuthResult>
    suspend fun login(username: String, password: String, deviceId: String): Result<AuthResult>
    suspend fun authenticate(userId: ULong, token: String, deviceId: String): Result<Unit>
    /**
     * 调 privchat-server `account/auth/refresh` RPC 续期 access token。
     * 业务层 catch 10002 错误时调用：拿到新 access token 后再调 [authenticate] 应用。
     * 业务层负责 refresh_token 的存储（从 [AuthResult.refreshToken] 捕获），
     * SDK 不负责持久化 refresh_token——这样 SDK 适配第一方 / 第三方业务两种 login 流程。
     * 详见 TOKEN_REFRESH_SPEC v1.0 §5。
     */
    suspend fun refreshAccessToken(refreshToken: String, deviceId: String): Result<RefreshAccessTokenResult>
    suspend fun updateProfile(displayName: String?, avatarUrl: String? = null, bio: String? = null): Result<Unit>
    /**
     * AVATAR_CACHE_SPEC §8: 头像上传前客户端预处理（Rust image 管道，与消息缩略图同库）。
     * decode（白名单 jpeg/png/webp，gif/损坏格式直接失败，不消耗上传流量）→
     * 按裁剪矩形裁正方形 → 缩到 720x720 → 白底合成 → 编码 JPEG 写临时文件。
     * 返回处理后文件路径；App 选图 + 裁剪后先过它再走上传管道。
     *
     * [cropX] / [cropY] / [cropSize] 要么全给要么全不给；全不给 = 中心裁剪（兼容
     * 没有裁剪界面的调用方）。**归一化到 0..1**，相对 EXIF 方向校正之后的图像：
     * x/y 相对宽高，size 相对短边。见 AVATAR_CACHE_SPEC §8.1。
     *
     * 归一化而不是像素，是为了让 UI 不必知道源图尺寸——那又会逼 UI 自己读 EXIF
     * 判断宽高是否交换，而方向这件事应该只在 Rust 里处理一次。
     */
    suspend fun prepareAvatarImage(
        path: String,
        cropX: Float? = null,
        cropY: Float? = null,
        cropSize: Float? = null,
    ): Result<String>
    /**
     * 底层唯一头像 re-cache 能力（CLIENT_GLOBAL_STATE §4 全局统一）：把 [userId] 的头像从
     * [avatarUrl] 下载到本地并强制落库（avatar_local_path 是展示主字段，avatarUrl 只是下载源）。
     * **任意头像来源**（当前用户/好友/群成员/会话 peer/资料页刷新）都走这一个入口。
     * 下载失败返回 failure，不污染旧缓存。
     */
    suspend fun recacheUserAvatar(userId: ULong, avatarUrl: String): Result<com.netonstream.privchat.sdk.dto.AvatarCacheResult>
    /** [recacheUserAvatar] 的便捷封装 = recache 当前登录用户头像。 */
    suspend fun recacheSelfAvatar(avatarUrl: String): Result<com.netonstream.privchat.sdk.dto.AvatarCacheResult>
    /**
     * 上报本设备的推送状态。
     *
     * @param vendor 推送通道（apns/fcm/hms/xiaomi/…）。服务端能按 platform 猜出
     *   apns/fcm，但装了厂商通道的 Android 包必须显式说明。null = 让服务端猜。
     * @param locale 设备语言（BCP-47）。iOS 的通知由系统展示，App 没机会本地化，
     *   服务端要靠它决定用哪种语言拼文案。null = 服务端按简体中文兜底。
     * @param pushSound 这台设备的远程通知是否带提示音。`sound` 字段在 APNs payload 里，
     *   App 拦不住自己的远程通知，所以关掉声音也必须让服务端知道。null = 不修改。
     */
    suspend fun updateDevicePushState(
        deviceId: String,
        apnsArmed: Boolean,
        pushToken: String?,
        vendor: String? = null,
        locale: String? = null,
        pushSound: Boolean? = null,
    ): Result<Unit>
    /**
     * 读取账号级推送偏好（是否显示消息预览 / 全局免打扰）。
     *
     * 这两项必须由服务端保存并执行：iOS 的通知由系统直接展示，"不显示预览"
     * 只能在推送发出前做掉，客户端拿到时已经晚了。
     */
    suspend fun getPushPreference(): Result<com.netonstream.privchat.sdk.dto.PushPreference>

    /** 更新账号级推送偏好。只传要改的那个字段，另一个留 null。 */
    suspend fun updatePushPreference(
        showPreview: Boolean? = null,
        globalMute: Boolean? = null,
    ): Result<com.netonstream.privchat.sdk.dto.PushPreference>

    suspend fun restoreLocalSession(): Result<Boolean>

    /**
     * 退出登录：通知服务端 → 清本地凭证 → 断连，**三步顺序等待**。
     *
     * 第一步是网络调用。调用方如果在等它，就是在等服务端可达性；这条链真机上卡死过。
     * 需要「本地已经登出」这个保证而又不能等网络的调用方，用
     * [clearLocalSessionState] + [notifyServerSignedOut] 各自安排。
     */
    suspend fun logout(): Result<Unit>

    /**
     * 只清本地会话凭证并断连，**不碰网络**。
     *
     * 存在的理由是 [logout] 把「通知服务端」排在了清本地前面：那一步被取消或超时，
     * 本地清理**根本不会执行**，账号在盘上仍是「当前账号」。要求「下一段会话开始前，
     * 上一段的本地状态一定已经清干净」的调用方必须等这个，而不是等 [logout]。
     *
     * ⚠️ 它清的不只是本账号的会话，还有共享的「当前 uid」指针（Rust
     * `clear_current_session` 里的 `clear_current_uid`，无条件执行）。所以它绝不能在
     * 别的账号已经激活之后才跑完——那会把「当前账号是谁」抹掉。调用方负责让它
     * 与下一段会话的建立互斥。
     */
    suspend fun clearLocalSessionState(): Result<Unit>

    /**
     * 告诉服务端本账号已登出。尽力而为，可以慢，失败无所谓。
     *
     * 必须在 [clearLocalSessionState] **之前**发出：这条 RPC 要带凭证，凭证清掉就发不出去了。
     */
    suspend fun notifyServerSignedOut(): Result<Unit>

    /**
     * 摘掉当前会话，但**保留**它的本地会话快照。
     *
     * 「添加账号」用这个：新身份要重新握手，不能让 connect 再拿上一个账号已过期的
     * access token 去自动恢复；而那个账号并没有要求退出，它的快照必须留着，否则
     * 切回去时只剩 no_local_session，用户被迫重新输密码。
     */
    suspend fun detachCurrentSession(): Result<Unit>
    /**
     * 查询上一次 ForcedLogout 终局记录。成功 Connect 后会被清空。
     * 用途：冷启动时如果返回非 null，说明旧 token 已被服务端拒掉；UI 应直接跳登录页，
     * 不要继续按旧凭据触发自动重连。
     */
    suspend fun lastTerminalReason(): Result<TerminalReason?>

    // ========== Messaging ==========
    fun generateLocalMessageId(): Result<ULong>
    suspend fun sendText(channelId: ULong, channelType: Int, text: String): Result<ULong>
    suspend fun sendText(channelId: ULong, channelType: Int, text: String, options: SendMessageOptions): Result<ULong>
    suspend fun sendTextWithLocalId(channelId: ULong, channelType: Int, text: String, localMessageId: ULong): Result<ULong>
    suspend fun sendLink(channelId: ULong, channelType: Int, payload: LinkMessagePayload, options: SendMessageOptions = SendMessageOptions()): Result<ULong>
    suspend fun sendLocation(channelId: ULong, channelType: Int, payload: LocationMessagePayload, options: SendMessageOptions = SendMessageOptions()): Result<ULong>
    suspend fun sendContactCard(channelId: ULong, channelType: Int, payload: ContactCardMessagePayload, options: SendMessageOptions = SendMessageOptions()): Result<ULong>
    suspend fun sendSticker(channelId: ULong, channelType: Int, payload: StickerMessagePayload): Result<ULong>
    /**
     * 发红包消息（PrivChat 标准 IM 能力，RP-ferry）。content 只带引用+展示快照；
     * 资金动作须先走 platform `/app/red-packet/send`（money-first），SDK 不碰资金。
     */
    suspend fun sendRedPacket(channelId: ULong, channelType: Int, content: RedPacketContent, options: SendMessageOptions = SendMessageOptions()): Result<ULong>
    /** 发转账消息（标准 IM 能力）。资金动作须先走 platform `/app/money-transfer/send`。 */
    suspend fun sendMoneyTransfer(channelId: ULong, channelType: Int, content: MoneyTransferContent, options: SendMessageOptions = SendMessageOptions()): Result<ULong>
    suspend fun sendMedia(channelId: ULong, filePath: String, options: SendMessageOptions?, displayFileName: String? = null, caption: String? = null): Result<Pair<ULong, AttachmentInfo>>
    suspend fun retryMessage(messageId: ULong): Result<Unit>
    suspend fun markReadToPts(channelId: ULong, readPts: ULong): Result<ULong>
    suspend fun markAsRead(channelId: ULong, messageId: ULong): Result<Unit>
    suspend fun markFullyReadAt(channelId: ULong, messageId: ULong): Result<Unit>
    suspend fun revokeMessage(messageId: ULong): Result<Unit>
    /** 本地删除消息：删 DB + 清附件目录，不触达服务端。返回 true 表示实际删除，false 表示消息不存在。 */
    suspend fun deleteMessageLocal(messageId: ULong): Result<Boolean>
    /**
     * 转发消息到目标频道。SDK 内部克隆源消息字段 + 复制附件文件到新消息目录，
     * 然后走正常出站队列发送。调用方负责过滤不可转发的消息类型（如 VOICE）。
     * 返回新消息的本地 messageId。
     */
    suspend fun editMessage(messageId: ULong, newContent: String): Result<Unit>
    suspend fun addReaction(messageId: ULong, emoji: String): Result<Unit>
    suspend fun removeReaction(messageId: ULong, emoji: String): Result<Unit>
    suspend fun reactions(channelId: ULong, messageId: ULong): Result<List<ReactionChip>>
    suspend fun reactionsBatch(channelId: ULong, messageIds: List<ULong>): Result<Map<ULong, List<ReactionChip>>>
    suspend fun searchMessages(query: String, channelId: String?): Result<List<MessageEntry>>

    /**
     * 云端历史搜索（服务端 message/history/search，MESSAGE_HISTORY spec §4）。
     * channelId 非空 = 只搜该会话；空 = 全局（我参与的全部会话）。
     * 命中为 snippet 投影，不落本地库；点击命中走 [getMessagesAround]。
     * 服务端限频 300ms/user——调用方必须 debounce 300–500ms 并忽略过期结果。
     */
    suspend fun searchMessageHistory(
        query: String,
        channelId: ULong? = null,
        cursor: String? = null,
        limit: UInt? = null,
    ): Result<SearchHistoryPage>

    /**
     * jump-to-message 上下文（服务端 message/history/around，spec §5）。
     * SDK 内部已把 before/anchor/after 完整消息回填本地库；UI 应从本地库
     * 渲染并定位/高亮 anchor。anchor 不可见（不存在/撤回/删除/无权限）时
     * 返回 not_found 错误。
     */
    suspend fun getMessagesAround(
        channelId: ULong,
        channelType: Int,
        messageId: ULong,
        beforeLimit: UInt? = null,
        afterLimit: UInt? = null,
    ): Result<MessagesAroundPage>

    /**
     * 以 anchor 为轴按显示排序读**本地**上下文窗口（spec §5 渲染原语）。
     * 典型链路：[getMessagesAround]（服务端回填）→ 本方法（本地重查）→
     * UI 渲染 + 定位/高亮 anchor。anchor 本地不存在返回空列表。
     */
    suspend fun getLocalMessagesAround(
        channelId: ULong,
        channelType: Int,
        anchorMessageId: ULong,
        beforeLimit: UInt = 25u,
        afterLimit: UInt = 25u,
    ): Result<List<MessageEntry>>

    /**
     * 本地优先首读（绕开网络 actor，不发网络）。
     *
     * [openConversation] / [getMessagesByType] 的本地读都排在 SDK 网络 actor 的命令队列里，
     * 而首屏预取扫补（[startFirstScreenHydration]）会在同一个 actor 循环里逐个内联拉历史。
     * 扫补正打网络时点开一个会话，哪怕消息早已在本地库，那次本地读也要排在扫补的网络 RPC
     * 后面——表现为「往下滑点进去的会话要等一会儿才出历史」。本方法走独立存储 actor（只做本地
     * IO），不受此阻塞。
     *
     * 用法：点开会话先用它瞬渲染，再调 [openConversation] 追增量（push-tap 正确性不变）。
     * 排序/投影与 [openConversation] 的本地重读同源，不会跳动；本地无缓存返回空列表。
     */
    suspend fun getLocalTimeline(
        channelId: ULong,
        channelType: Int,
        limit: UInt = 50u,
    ): Result<List<MessageEntry>>

    /**
     * 上滑加载更早历史（SDK-HISTORY-5，MESSAGE_HISTORY spec §2.5/§2.5.1）。
     * **架构（Telegram 式）**：聊天页读本地库为渲染真源；本地翻到最早时由 SDK 用
     * `message/history/get` 只补缺口并回填本地（带真实 pts），再从本地重查返回。
     * **gap 水位（has_more_before）由 SDK 持久化**，跨会话/重启有效——已到顶的会话不再空打
     * 网络。服务端按会话成员鉴权、**不按入群时间截断**，成员可翻全部历史。
     * [beforeServerMessageId]=当前已显示最早一条的 server_message_id（翻页游标）。
     */
    suspend fun fetchOlderHistory(
        channelId: ULong,
        channelType: Int,
        beforeServerMessageId: ULong,
        limit: UInt,
    ): Result<MessageHistoryPage>

    /**
     * 打开会话（SDK-HISTORY-7）：本地为渲染真源，本地为空时补一次**最新**窗口。
     *
     * 打开会话此前是纯本地读（[getMessagesByType]），本地没有就永远显示「暂无聊天内容」。
     * 上滑翻页（[fetchOlderHistory]）救不了它——翻页需要一个已存在的锚点往前翻，
     * 一条都没有时连起点都没有。
     *
     * 返回空列表 = 这个会话**确实**一条消息都没有，不是加载失败。UI 不得用占位/问候
     * 消息填充——那是伪造历史。
     */
    suspend fun openConversation(
        channelId: ULong,
        channelType: Int,
        limit: UInt,
    ): Result<MessageHistoryPage>

    /**
     * 给**所有未隐藏会话**补首屏（SDK-HISTORY-7 §15.9）。
     *
     * [openConversation] 只在用户点进某个会话时才补，于是换设备/重装后的会话列表是
     * 「点一个补一个，不点就一直空着」——离线时那些没点过的会话什么都没有。
     * 换设备本来就该把该看的先备齐。
     *
     * **必须在 SYNC_READY 之后再起。** 本方法立刻返回，扫补跑在 SDK 自己的 runtime 上；
     * 返回 false = 已经有一轮在跑，本次不重复起。
     * 已补过的会话零网络跳过，所以每次启动调一次是廉价且幂等的。
     * [maxChannels] 传 0 表示不限。
     */
    fun startFirstScreenHydration(
        limit: UInt,
        maxChannels: UInt,
    ): Boolean

    // ========== Storage ==========
    /** Current-account local bytes. Requires a selected user with local bootstrap completed; no network. */
    suspend fun kvGetLocal(key: String): Result<ByteArray?>
    /** Writes to the same current-account SDK KV store after local bootstrap; no network. */
    suspend fun kvPutLocal(key: String, value: ByteArray): Result<Unit>
    suspend fun getMessages(channelId: ULong, limit: UInt, beforeSeq: ULong?): Result<List<MessageEntry>>
    suspend fun getMessagesByType(channelId: ULong, channelType: Int, limit: UInt, beforeSeq: ULong?): Result<List<MessageEntry>>
    suspend fun getMessageById(messageId: ULong): Result<MessageEntry?>
    suspend fun paginateBack(channelId: ULong, beforeSeq: ULong, limit: UInt): Result<List<MessageEntry>>
    suspend fun paginateForward(channelId: ULong, afterSeq: ULong, limit: UInt): Result<List<MessageEntry>>
    suspend fun listLocalAccounts(): Result<List<LocalAccountInfo>>
    suspend fun setCurrentUid(uid: String): Result<Unit>

    /**
     * 原子切换本地账号：停旧会话（inbound / transport / 订阅 / 缓存 / sync 协调器）
     * 并装载新账号，全部在一次 SDK 调用内完成。
     *
     * 不要再用 setCurrentUid + shutdown + 重新登录来切换：那几步之间旧会话仍在跑
     * 而 uid 已指向新账号，旧账号的事件会被当成新账号的状态（2026-07-28 真机实测
     * 表现为重连热循环 + 消息发不出去）。
     */
    /** 记录某本地账号的展示名，供切换账号列表渲染（跨账号读不到对方资料库）。 */
    suspend fun setLocalAccountDisplayName(
        uid: String,
        displayName: String?,
        username: String?,
        loginMode: String? = null,
        loginIdentifier: String? = null,
    ): Result<Unit>

    /** 确保消息缩略图已在本地（没有才下载）。UI 滚动到该气泡时调用。 */
    suspend fun ensureMessageThumbnail(messageId: ULong): Result<Unit>

    suspend fun switchLocalAccount(uid: String): Result<Unit>
    suspend fun getChannels(limit: UInt, offset: UInt): Result<List<ChannelListEntry>>
    suspend fun getChannelById(channelId: ULong): Result<ChannelListEntry?>
    suspend fun getFriends(limit: UInt?, offset: UInt?): Result<List<FriendEntry>>
    suspend fun getGroups(limit: UInt?, offset: UInt?): Result<List<GroupEntry>>
    suspend fun getGroupMembers(groupId: ULong, limit: UInt?, offset: UInt?): Result<List<GroupMemberEntry>>

    /**
     * 主动从 server 增量同步群成员到本地（group/member/list RPC → upsert 本地
     * group_member 表，含 server 返回的 nickname）。
     *
     * **增量**：走 `entity/sync_entities`（`entity_type=group_member`，`scope=群id`），
     * 按版本水位只取变更，退群成员由服务端以 tombstone 下发。首次登录已经全量
     * 同步过，之后没有理由每次进成员页再拉一遍整份花名册。
     *
     * 用途：[getGroupMembers] 只读本地，新群 / 久未刷新的群本地缺成员 nickname
     * 时会 fallback 成 userId。进群成员页 / 群设置页时先调本方法刷一次，再
     * [getGroupMembers] 读本地即拿到正确昵称。按需触发，不在启动时全量刷。
     */
    suspend fun syncGroupMembers(groupId: ULong): Result<Unit>

    // ========== Sync ==========
    /** Single SDK-owned entry point for bootstrap or resume synchronization. */
    suspend fun ensureSynced(): Result<Unit>
    /** Current typed snapshot owned by the Rust SyncCoordinator. */
    suspend fun syncState(): Result<SyncState>
    /** Declarative polling-backed view; Rust remains the authoritative state owner. */
    val syncStateFlow: StateFlow<SyncState>

    /**
     * Core 会话快照（见 [SessionSnapshot]）。
     *
     * 连接横幅、出站闸门这类「是否真的就绪」的判断必须读它，不能读
     * [connectionState]——后者把 CONNECTED/LOGGED_IN/AUTHENTICATED 折叠成 Connected，
     * 而且不带账号身份，无法防串号。
     */
    val sessionSnapshotFlow: StateFlow<SessionSnapshot>
    /** Compatibility API. New code should call [ensureSynced]. */
    suspend fun runBootstrapSync(): Result<Unit>
    fun runBootstrapSyncInBackground()
    suspend fun isBootstrapCompleted(): Result<Boolean>
    suspend fun syncEntities(type: String, scope: String?): Result<UInt>
    suspend fun syncChannel(channelId: ULong, channelType: UByte): Result<SyncStateEntry>
    suspend fun syncAllChannels(): Result<List<SyncStateEntry>>
    /** Local storage only. Preserves order, including duplicate keys. */
    suspend fun readLocalChannels(keys: List<Pair<ULong, Int>>, messageLimit: Int = 0): Result<List<LocalChannelRead>>

    suspend fun getChannelSyncState(channelId: ULong, channelType: UByte): Result<SyncStateEntry>
    suspend fun getChannelCurrentPts(channelId: ULong, channelType: UByte): Result<ULong>
    suspend fun needsSync(channelId: ULong, channelType: UByte): Result<Boolean>
    suspend fun startSupervisedSync(observer: SyncObserver): Result<Unit>
    suspend fun stopSupervisedSync(): Result<Unit>

    // ========== Read/Delivered Status ==========
    /** 查询对端已读水位（冷启动用）。返回 null 表示无记录，不透传 0。 */
    suspend fun getPeerReadPts(channelId: ULong, channelType: Int): Result<ULong?>

    // ========== Channels ==========
    suspend fun markChannelRead(channelId: ULong, channelType: Int): Result<Unit>
    suspend fun pinChannel(channelId: ULong, pin: Boolean): Result<Boolean>
    suspend fun hideChannel(channelId: ULong): Result<Boolean>
    /** 本地隐藏 channel（不触达服务端）。收到新消息时会自动取消隐藏。 */
    suspend fun setChannelHiddenLocal(channelId: ULong, hidden: Boolean): Result<Unit>
    /** 本地删除 channel：隐藏 + 清空所有消息与附件。不触达服务端。返回 true 表示实际删除到行。 */
    suspend fun deleteChannelLocal(channelId: ULong): Result<Boolean>
    suspend fun muteChannel(channelId: ULong, muted: Boolean): Result<Boolean>
    suspend fun channelUnreadStats(channelId: ULong): Result<UnreadStats>
    suspend fun ownLastRead(channelId: ULong): Result<LastReadPosition>
    suspend fun setChannelNotificationMode(channelId: ULong, mode: NotificationMode): Result<Unit>
    suspend fun getOrCreateDirectChannel(peerUserId: ULong): Result<GetOrCreateDirectChannelResult>

    // ========== Friends & Groups ==========
    suspend fun searchUsers(query: String): Result<List<UserEntry>>
    /**
     * local-first 用户资料。[context] 是**类型化的来源上下文**
     * (PROFILE_VISIBILITY_SPEC §2.5):会话里传 [ProfileAccessContext.Conversation],
     * 群成员列表传 [ProfileAccessContext.Group],确认是好友才用 [ProfileAccessContext.Friend]。
     *
     * 默认 [ProfileAccessContext.Unknown] = **不发远程详情请求**:本地有记录就返回本地,
     * 没有则返回参数错误。旧实现在缺上下文时一律声称 friend 来源,生产每天被服务端拒
     * 17.8 万次且客户端无退避地重试。公开字段(昵称/头像)由 user 实体增量同步维护。
     */
    suspend fun getUserProfileLocalFirst(
        userId: ULong,
        context: ProfileAccessContext = ProfileAccessContext.Unknown,
    ): Result<SearchedUserDto>

    /**
     * 强制回源并**等待远端结果**，落库后返回新资料。
     *
     * 与 [getUserProfileLocalFirst] 的区别是整个语义都不同，不是同一个函数加开关：
     * 那个是「本地优先」——本地命中就立刻返回旧值，远程刷新丢到后台 fire-and-forget，
     * 调用方拿到的**始终是旧值**。列表渲染要的正是这个（快、不打服务器）。
     *
     * 但 AVATAR_CACHE_SPEC §2 要求查看资料页做强制远端校准，而「校准」的意思是这一次
     * 调用要把新资料交到调用方手上。用 local-first 去实现它，只能做到「请求发出去了」，
     * 页面上还是旧名字旧头像——请求发生不等于页面更新。
     *
     * 没有合法来源（[ProfileAccessContext.Unknown]）时返回参数错误，不伪造来源。
     */
    suspend fun refreshUserProfile(
        userId: ULong,
        context: ProfileAccessContext,
    ): Result<SearchedUserDto>
    suspend fun listUsersByIds(userIds: List<ULong>): Result<List<UserEntry>>

    /**
     * 资料被外部事件(实体增量同步 / 资料变更推送)更新后调用:清掉该用户的刷新节流,
     * 使下一次 [getUserProfileLocalFirst] 能立刻回源。没有这个入口,TTL 会让
     * 「自己刚改完头像」的刷新读回旧本地记录。
     */
    suspend fun invalidateProfileCache(userId: ULong)
    /** 关注 Bot：server 写 follow 表 + 通知 application 写 binding。详见 SERVICE_ACCOUNT_FOLLOW_SPEC §3.1。 */
    suspend fun followBot(botUserId: ULong): Result<BotFollowOutcome>
    /** 取消关注 Bot：server 切 status=0，**不**删 channel / 历史。详见 spec §3.2。 */
    suspend fun unfollowBot(botUserId: ULong): Result<BotUnfollowOutcome>
    /**
     * 发送好友申请。
     *
     * @param source 来源类型字符串：`search` / `group` / `card_share` / `friend` / `conversation` 之一。
     *               null 时服务端只接受 qrcode / phone 等替代路径；通常 UI 必须给出。
     * @param sourceId 与 [source] 对应的 ID 字符串：search→搜索会话 ID，conversation→channel_id，
     *                 group→群 ID，card_share→分享 ID，friend→好友 user_id。
     *
     * 服务端按 (source, sourceId) 做权限校验，详见 spec/05-feature/RELATION_BUILDING_SPEC。
     */
    suspend fun sendFriendRequest(
        toUserId: ULong,
        remark: String?,
        source: String?,
        sourceId: String?,
    ): Result<ULong>
    suspend fun acceptFriendRequest(fromUserId: ULong): Result<ULong>
    suspend fun rejectFriendRequest(fromUserId: ULong): Result<Boolean>
    /**
     * F-sync.2: 撤回我发出的、尚未被处理的好友申请。
     *
     * Server 把对应 friendships row 改成 status=4 (Recalled)，row 保留以参与
     * entity sync 多端分发；本地 friend 表更新走 sync_entities("friend")。
     * 重新申请：再次调 [sendFriendRequest] 即可（server ON CONFLICT 把
     * status 改回 0=pending）。
     */
    suspend fun recallFriendRequest(targetUserId: ULong): Result<Boolean>
    suspend fun deleteFriend(userId: ULong): Result<Boolean>
    /** 拉黑：加入黑名单。服务端据此停止下发对方消息。 */
    suspend fun addToBlacklist(userId: ULong): Result<Boolean>
    /** 解除拉黑：移出黑名单。 */
    suspend fun removeFromBlacklist(userId: ULong): Result<Boolean>
    suspend fun updateUserAlias(userId: ULong, alias: String?): Result<Unit>
    suspend fun listFriendPendingRequests(): Result<List<FriendPendingEntry>>

    /**
     * F-sync.3: 从本地 friendships 投影读好友申请（非 accepted 行）。
     *
     * 这是 [listFriendPendingRequests] 的本地化版本——不走 RPC，直接读 SDK 通过
     * `entity/sync_entities("friend")` 同步到本地的 friend 表。
     *
     * @param outgoing true=我发出的（Sent tab）；false=我收到的（Received tab）。
     * @param statuses 按 status 过滤；空列表 = 所有非-accepted 态（0/3/4/5）。
     */
    suspend fun listFriendRequests(
        outgoing: Boolean,
        statuses: List<Short> = emptyList(),
        limit: Long = 200,
        offset: Long = 0,
    ): Result<List<FriendRequestEntry>>
    suspend fun createGroup(name: String, memberIds: List<ULong>): Result<GroupCreateResult>
    suspend fun inviteToGroup(groupId: ULong, userIds: List<ULong>): Result<Boolean>
    suspend fun removeGroupMember(groupId: ULong, userId: ULong): Result<Boolean>
    suspend fun leaveGroup(groupId: ULong): Result<Boolean>
    suspend fun joinGroupByQrcode(qrcode: String): Result<GroupQrCodeJoinResult>

    // ========== Group settings / mute / pin (P0-4 / P0-5 / P1) ==========
    //
    // 群设置（allow_search / join_policy / member_can_invite / allow_member_add_friend /
    // all_muted 等）以服务端 DB 为真源；置顶/禁言权限由服务端校验（群主/管理员）。

    /** 读群设置（任意群成员可调，服务端鉴权）。 */
    suspend fun groupGetSettings(groupId: ULong): Result<GroupSettingsView>

    /** 更新群设置（仅群主，服务端鉴权）。仅设置了的可选字段会被更新。 */
    suspend fun groupUpdateSettings(input: GroupSettingsUpdateInput): Result<Boolean>
    suspend fun groupUpdateProfile(groupId: ULong, name: String? = null, description: String? = null): Result<Boolean>

    /** 单人禁言（群主/管理员）。durationSeconds=null/0 表示永久，>0 表示秒数。返回禁言截止毫秒。 */
    suspend fun groupMuteMember(
        groupId: ULong,
        userId: ULong,
        durationSeconds: ULong?,
    ): Result<ULong>

    /** 解除单人禁言（群主/管理员）。 */
    suspend fun groupUnmuteMember(groupId: ULong, userId: ULong): Result<Boolean>

    /** 全员禁言开关（群主/管理员）。 */
    suspend fun groupMuteAll(groupId: ULong, enabled: Boolean): Result<GroupMuteAllView>

    /** 设置成员角色（仅群主;role = "admin" | "member"）。 */
    suspend fun groupSetMemberRole(groupId: ULong, userId: ULong, role: String): Result<Boolean>

    /** 转让群主（仅群主;原群主降为普通成员）。 */
    suspend fun groupTransferOwner(groupId: ULong, targetUserId: ULong): Result<Boolean>

    /** 群入群申请审批列表（P6-3；仅群主/管理员，服务端鉴权）。typed FFI。 */
    suspend fun listGroupApprovals(groupId: ULong): Result<GroupApprovalListView>

    /**
     * 处理群入群申请（P6-3；approve/reject，仅群主/管理员）。
     * [requestId] 是 [GroupApprovalItemView.requestId]（server UUID）。approve 成功后申请人入群。
     *
     * 实现走通用 rpcCall 透传 UUID request_id——现有 typed FFI `groupApprovalHandleRemote` 入参是
     * u64 与 server UUID 不匹配（见 GROUP_APPROVAL_FFI_UUID_CLEANUP）；该缺陷修复后本方法签名不变、内部切回 typed。
     */
    suspend fun handleGroupApproval(
        requestId: String,
        approve: Boolean,
        reason: String? = null,
    ): Result<Boolean>

    /** 群消息置顶 / 取消置顶（群主/管理员；pinned=false 取消）。channelId 为消息所在频道。 */
    suspend fun groupPinMessage(
        groupId: ULong,
        channelId: ULong,
        messageId: ULong,
        pinned: Boolean,
    ): Result<GroupPinMessageView>

    /** 群置顶消息列表（群成员可读，按置顶时间倒序）。 */
    suspend fun groupPinnedMessages(groupId: ULong): Result<List<GroupPinnedMessageView>>

    // ========== 群已读明细（READ_STATUS_SPEC §6.5）==========
    //
    // 气泡上的"已读"是聚合水位投影，不需要这两个接口；只有用户主动展开
    // 名单时才查服务端。两个接口都**只有发送者本人**能调用，且只在消息发出后
    // N 天内可查（服务端配置，默认 7 天），过期返回错误而不是空名单。

    /** 某条群消息的已读人数统计。 */
    suspend fun messageReadStats(
        serverMessageId: ULong,
        channelId: ULong,
    ): Result<MessageReadStatsView>

    /**
     * 某条群消息的已读名单，按 user_id 键集分页。
     *
     * [afterUserId] 传上一页返回的 `nextAfterUserId`，首页传 0；不要换成 offset，
     * 名单在翻页途中会增长，offset 会把同一个人返回两次。
     */
    suspend fun messageReadList(
        serverMessageId: ULong,
        channelId: ULong,
        afterUserId: ULong = 0uL,
        limit: UInt? = null,
    ): Result<MessageReadListView>

    // ========== QR Code v1.4 (QR_CODE_SPEC v1.4) ==========
    //
    // 个人名片 / 群二维码：qr_key 永久挂在主表上，UI 通过 get 读、refresh 旋转、
    // resolve 把对方 qr_key 翻成最小用户卡片，join 用群 qr_key 申请加群。
    // URL 形态 `https://<host>/privchat:protocol/<entity>/<action>/<qr_key>`
    // 由 server 一次拼好返回；SDK 不在 client 侧拼 URL。

    /** 读自己的永久 qr_key + 已拼好的 scan URL。 */
    suspend fun userQrcodeGet(): Result<UserQrCodeGetView>

    /** 旋转自己的 qr_key（应对骚扰）。旧 qr_key 立即作废。 */
    suspend fun userQrcodeRefresh(): Result<UserQrCodeRefreshView>

    /** 用对端的 qr_key 拉最小用户卡片（不返回 qr_key 本身）。 */
    suspend fun userQrcodeResolve(qrKey: String): Result<UserQrCodeResolveView>

    /** 读群当前二维码 + URL。任意 group member 可调（server 鉴权）。 */
    suspend fun groupQrcodeGet(groupId: ULong): Result<GroupQrCodeGetView>

    /** 旋转群二维码。Owner/Admin only（server 鉴权）。 */
    suspend fun groupQrcodeRefresh(groupId: ULong): Result<GroupQrCodeRefreshView>

    /** 用群 qr_key 申请加群。response.status = "joined" / "pending"
     *  （按群 `join_need_approval` 决定）。`message` 可附申请理由。 */
    suspend fun groupQrcodeJoin(qrKey: String, message: String? = null): Result<GroupQrCodeJoinResult>

    /**
     * Local QR matrix encoder. Pure CPU; **does not touch the network or
     * the SDK client state**, so it works offline (e.g. rendering "我的二维码"
     * the user已经持有的 URL时 — server already returned the URL on the last
     * online call, we just need to draw it).
     *
     * Returns a `size×size` cell matrix (`0=light, 1=dark`) — quiet zone
     * NOT included; UI layer should add 4-module padding around it.
     *
     * Error-correction level fixed at M (~15%) — sensible default for
     * permanent name-card / group URLs that get printed / re-shared.
     */
    suspend fun qrEncodeMatrix(text: String): Result<QrMatrixView>

    // ========== Presence & Typing ==========
    fun getPresence(userId: ULong): PresenceEntry?
    fun batchGetPresence(userIds: List<ULong>): List<PresenceEntry>
    suspend fun fetchPresence(userIds: List<ULong>): Result<List<PresenceEntry>>
    suspend fun sendTyping(channelId: ULong): Result<Unit>
    suspend fun stopTyping(channelId: ULong): Result<Unit>

    // ========== Channel Event Subscription ==========
    /** [channelType] 是 wire 编号([ChannelType.wireUByte]:1=Direct / 2=Group / 3=Room);Room 订阅须带 [token](票据)。 */
    suspend fun subscribeChannel(channelId: ULong, channelType: UByte, token: String? = null): Result<Unit>
    suspend fun unsubscribeChannel(channelId: ULong, channelType: UByte): Result<Unit>

    // ========== Channel Transfer (client→app RPC) ==========
    /**
     * Channel Transfer client→app RPC. Sends a wire `TransferRequest` (biz_type=19)
     * on the given channel and awaits the matching `TransferResponse`. `body` is
     * route-defined opaque bytes; `timeoutMs = 0` falls back to the SDK default.
     * See `02-server/CHANNEL_TRANSFER_SPEC.md` v2.0 and
     * `07-application/BOT_INTERACTION_SPEC.md` (e.g. route `bot/menu/get`).
     */
    suspend fun transfer(
        channelId: ULong,
        route: String,
        body: ByteArray,
        timeoutMs: ULong = 0u,
    ): Result<TransferReply>

    // ========== File ==========
    /** [displayFileName]：消息里显示的文件名。缓存文件叫什么与用户无关。 */
    suspend fun sendAttachmentFromPath(channelId: ULong, path: String, options: SendMessageOptions?, progress: ProgressObserver?, displayFileName: String? = null, caption: String? = null): Result<Pair<ULong, AttachmentInfo>>
    suspend fun sendAttachmentBytes(channelId: ULong, filename: String, mimeType: String, data: ByteArray, options: SendMessageOptions?, progress: ProgressObserver?): Result<Pair<ULong, AttachmentInfo>>

    // ========== Media Store ==========
    fun getAttachmentTargetDir(uid: ULong, messageId: Long, createdAtMs: Long): String
    fun resolveAttachmentPath(uid: ULong, messageId: Long, createdAtMs: Long, filename: String?): String?

    // ========== Voice ==========
    suspend fun sendVoiceFromPath(channelId: ULong, path: String, durationMs: Long, options: SendMessageOptions?, progress: ProgressObserver?): Result<Pair<ULong, AttachmentInfo>>
    /**
     * 下载附件到缓存并返回本地路径。
     *
     * [fileName]/[mimeType] 传源消息的值：缓存文件名要保住扩展名，否则再把它当普通附件发出去时，
     * 类型会从图片/视频退化成「文件」。
     */
    /**
     * 下载一份附件到本地缓存，并说清楚它是什么。
     *
     * 🔴 文件名由 SDK 决定，不是调用方：`original_filename` / `mime_type` / `file_type`
     * 只存在于 `file/get_url` 的响应里，调用方在下载之前拿不到，只能猜——猜不出就是
     * `.bin`，于是别的客户端发来的图片会被当成「文件」重发出去。
     */
    suspend fun downloadAttachmentDetailed(fileId: String, fileUrl: String, progress: ProgressObserver?, fileName: String? = null, mimeType: String? = null): Result<DownloadedAttachment>

    /**
     * [downloadAttachmentDetailed] 的兼容包装：**逐字返回同一个** [DownloadedAttachment.localPath]。
     *
     * 🔴 这里不做任何再加工。落盘位置只有一个真源；包装函数一旦「顺手」改名或重拼路径，
     * 就又出现了第二套规则。
     */
    suspend fun downloadAttachmentToCache(fileId: String, fileUrl: String, progress: ProgressObserver?, fileName: String? = null, mimeType: String? = null): Result<String>

    /**
     * 附件正文的传输计数（诊断用）。
     *
     * 🔴 「秒传省了带宽」只能靠它证明：服务端也按内容哈希复用物理路径，
     * 「两条记录指向同一个 file_url」并不代表客户端没上传。
     */
    suspend fun attachmentTransferStats(): Result<AttachmentTransferStats>
    suspend fun downloadAttachmentToPath(fileUrl: String, outputPath: String, progress: ProgressObserver?): Result<Unit>
    suspend fun updateMediaDownloaded(messageId: ULong, downloaded: Boolean): Result<Unit>
    /**
     * Start a streaming download for an attachment-encrypted (v1) message by `fileId`.
     * The core SDK resolves the signed URL + cek via `file/get_url` and decrypts the blob
     * on completion. Prefer this for any message carrying a `file_id`; the URL form above
     * is retained only for legacy plaintext attachments.
     */
    suspend fun startMessageMediaDownloadByFileId(messageId: ULong, fileId: ULong, mime: String, filenameHint: String?, createdAtMs: Long): Result<Unit>
    suspend fun pauseMessageMediaDownload(messageId: ULong): Result<Unit>
    suspend fun resumeMessageMediaDownload(messageId: ULong): Result<Unit>
    /** Abort in-flight download. Keeps the `.part` file so a later start() can resume. */
    suspend fun cancelMessageMediaDownload(messageId: ULong): Result<Unit>
    suspend fun getMediaDownloadState(messageId: ULong): Result<MediaDownloadState>


    /** Plan 2: reply to [SdkEventPayload] of type `media_job_requested`. */
    fun submitMediaJobResult(jobId: String, result: MediaJobResult): Result<Unit>

    // ========== 隐私设置(PROFILE_VISIBILITY P2:「添加我的方式」) ==========

    /** 读取自己的隐私设置(server account/privacy/get;typed FFI getPrivacySettings)。 */
    suspend fun privacyGet(): Result<PrivacySettingsView>

    /** 更新自己的隐私设置(部分字段;null=不修改)。 */
    suspend fun privacyUpdate(patch: PrivacySettingsPatch): Result<Boolean>

    /**
     * 查看用户详情裁决(PROFILE_VISIBILITY §2.5):按已验证来源取服务端算好的
     * can_add_friend/deny_reason(+view-grant)。UI 只据此显示/隐藏「添加好友」,
     * 不得自行推断。
     */
    suspend fun userDetailVerdict(
        targetUserId: ULong,
        source: String,
        sourceId: String,
    ): Result<UserDetailVerdictView>

    companion object {
        fun create(config: PrivchatConfig): Result<PrivchatClient>
    }
}

/** 个人隐私设置(PROFILE_VISIBILITY §2.5「添加我的方式」;server 权威)。 */
data class PrivacySettingsView(
    val allowAddByGroup: Boolean,
    val allowAddByCard: Boolean,
    val allowSearchByUsername: Boolean,
    val allowSearchByPhone: Boolean,
    val allowSearchByQrcode: Boolean,
    val allowReceiveMessageFromNonFriend: Boolean,
    val allowViewByNonFriend: Boolean,
)

/** 隐私设置增量更新;null 字段不动。 */
data class PrivacySettingsPatch(
    val allowAddByGroup: Boolean? = null,
    val allowAddByCard: Boolean? = null,
    val allowSearchByUsername: Boolean? = null,
    val allowSearchByPhone: Boolean? = null,
    val allowSearchByQrcode: Boolean? = null,
    val allowReceiveMessageFromNonFriend: Boolean? = null,
    val allowViewByNonFriend: Boolean? = null,
)

/** detail 时刻的加好友裁决快照(PROFILE_VISIBILITY §2.5)。 */
data class UserDetailVerdictView(
    val isFriend: Boolean,
    val canAddFriend: Boolean,
    /** group_policy / personal_privacy / blacklist / already_friend;null=可加 */
    val denyReason: String?,
    /** 查看凭证(10 分钟;可作 friend/apply 的 grant_id) */
    val grantId: String?,
    /** 投影后的 username(无权时空串) */
    val username: String,
    val nickname: String?,
)
