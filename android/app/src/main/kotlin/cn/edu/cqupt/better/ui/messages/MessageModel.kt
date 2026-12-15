package cn.edu.cqupt.better.ui.messages

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.cqupt.better.data.Account
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.data.ChatHistory
import cn.edu.cqupt.better.data.Contacts
import cn.edu.cqupt.better.data.Conversation
import cn.edu.cqupt.better.data.FriendRequest
import cn.edu.cqupt.better.data.Group
import cn.edu.cqupt.better.data.History
import cn.edu.cqupt.better.data.Member
import cn.edu.cqupt.better.data.Message
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.chat
import cn.edu.cqupt.better.data.contacts
import cn.edu.cqupt.better.data.groups
import cn.edu.cqupt.better.data.invite
import cn.edu.cqupt.better.data.jsonOf
import cn.edu.cqupt.better.data.members
import cn.edu.cqupt.better.data.mute
import cn.edu.cqupt.better.data.send
import cn.edu.cqupt.better.data.userMessage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class MailPage { Inbox, Requests, Chat, GroupInfo, Members }

internal class MessageModel(context: Context, private val api: CampusApi, val account: Account) : ViewModel() {
    private val cache = ChatHistory(context, "${api.origin}:${account.userId}")
    private val token get() = account.token
    var contacts by mutableStateOf(Contacts())
        private set
    var groups by mutableStateOf(emptyList<Group>())
        private set
    var previews by mutableStateOf(emptyMap<String, Message>())
        private set
    var page by mutableStateOf(MailPage.Inbox)
        private set
    var thread by mutableStateOf<Conversation?>(null)
        private set
    var history by mutableStateOf(History())
        private set
    var members by mutableStateOf(emptyList<Member>())
        private set
    var loading by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var pollError by mutableStateOf<String?>(null)
        private set
    var actionError by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var generation by mutableIntStateOf(0)
        private set
    var menu by mutableStateOf(false)
    var draft by mutableStateOf("")
    var query by mutableStateOf("")
    var ready by mutableStateOf(false)
        private set
    var cacheError by mutableStateOf<String?>(null)
        private set
    private var restored = false

    fun navigate(target: MailPage) {
        page = target
        menu = false
        notice = null
        actionError = null
        pollError = null
        if (target == MailPage.Inbox) resetThread(null)
    }

    private fun resetThread(conversation: Conversation?) {
        query = ""
        thread = conversation
        draft = ""
        members = emptyList()
        history = History()
        restored = false
        ready = false
        cacheError = null
    }

    fun open(conversation: Conversation) {
        resetThread(conversation)
        navigate(MailPage.Chat)
    }

    fun back() {
        if (busy) return
        navigate(when (page) {
            MailPage.Members -> MailPage.GroupInfo
            MailPage.GroupInfo -> MailPage.Chat
            else -> MailPage.Inbox
        })
    }

    fun refresh() { generation++ }

    /** The UI cancels this loop when paused, navigating away, or writing a change. */
    suspend fun observe() {
        var cycle = 0
        while (true) {
            loading = cycle == 0
            try {
                when (page) {
                    MailPage.Inbox, MailPage.Requests -> {
                        if (page == MailPage.Inbox && cycle == 0) {
                            try {
                                previews = cache.latest()
                                cacheError = null
                            }
                            catch (e: Exception) {
                                currentCoroutineContext().ensureActive()
                                cacheError = "无法读取本机消息摘要，正在使用在线消息"
                            }
                        }
                        val friends = runCatching { api.contacts(token) }.onSuccess { contacts = it }
                        if (page == MailPage.Inbox) groups = api.groups(token)
                        friends.getOrThrow()
                    }
                    MailPage.Chat -> pull(thread ?: return, reconcile = cycle % 10 == 0)
                    MailPage.GroupInfo, MailPage.Members -> {
                        val id = thread?.id ?: return
                        val (group, users) = api.members(token, id)
                        if (thread?.id != id || busy) return
                        thread = group
                        members = users
                    }
                }
                pollError = null
            } catch (e: Exception) {
                pollError = e.userMessage()
            } finally {
                loading = false
            }
            if (page == MailPage.Members || page == MailPage.GroupInfo) return
            cycle++
            delay(if (page == MailPage.Chat) 3_500 else 5_000)
        }
    }

    private suspend fun pull(current: Conversation, reconcile: Boolean) {
        fun active() = current.key == thread?.key && page == MailPage.Chat && !busy
        if (!restored) {
            try {
                val saved = cache.read(current.key)
                if (!active()) return
                history = saved
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (!active()) return
                cacheError = "无法读取本机历史，当前仅显示在线消息"
            }
            restored = true
        }
        val limit = if (current is Group) 100 else 500
        val refreshLatest = current is Group && history.afterId > 0 && reconcile
        do {
            val previous = history.afterId
            val result = api.chat(token, current, previous)
            if (!active()) return
            thread = result.conversation
            val removed = if (current is Group && previous == 0L) {
                history.retracted(result.messages, System.currentTimeMillis())
            } else emptySet()
            merge(current, result.messages, fetched = true, removed = removed)
        } while (result.messages.size == limit && history.afterId > previous)
        if (refreshLatest) {
            val latest = api.chat(token, current, 0)
            if (!active()) return
            thread = latest.conversation
            merge(current, latest.messages, fetched = false,
                removed = history.retracted(latest.messages, System.currentTimeMillis()))
        }
        if (active()) ready = true
    }

    private suspend fun merge(
        current: Conversation, messages: List<Message>, fetched: Boolean, removed: Set<Long> = emptySet(),
    ) {
        if (messages.isEmpty() && removed.isEmpty()) return
        val kept = if (removed.isEmpty()) history else history.copy(rows = history.rows.filterNot { it.id in removed })
        val updated = kept.merge(messages, fetched)
        if (updated == history) return
        history = updated
        if (cacheError != null) return
        try {
            cache.save(current.key, messages, updated.afterId.takeIf { fetched }, removed)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            cacheError = "消息已同步，但本机历史保存失败"
        }
    }

    private fun act(done: () -> Unit = {}, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        actionError = null
        notice = null
        viewModelScope.launch {
            try {
                block()
                done()
                refresh()
            } catch (e: Exception) {
                actionError = e.userMessage()
            } finally { busy = false }
        }
    }

    fun add(query: String, note: String, user: String = "", done: () -> Unit) = act(done) {
        api.invite(token, note.trim(), query, user)
        notice = "好友申请已发送，等待对方同意"
    }

    fun respond(request: FriendRequest, accept: Boolean) = act {
        api.cloud("friends/requests/${request.id}/respond", token, jsonOf("accept" to accept))
        contacts = contacts.copy(incoming = contacts.incoming - request)
        notice = if (accept) "已添加好友" else "已拒绝申请"
    }

    fun block(id: String, done: () -> Unit) = act(done) {
        api.cloud("blocks", token, jsonOf("userId" to id))
        if (thread != null) navigate(MailPage.Inbox)
        notice = "已屏蔽该用户"
    }

    fun remove(peer: Peer, done: () -> Unit) = act(done) {
        api.cloud("friends/${peer.id}", token, method = "DELETE")
        navigate(MailPage.Inbox)
        notice = "已删除好友，历史消息保留在本机"
    }

    fun send() {
        val current = thread ?: return
        val text = draft.trim()
        if (text.isEmpty() || !ready) return
        act {
            val message = api.send(token, current, text)
            draft = ""
            merge(current, listOf(message), fetched = false)
        }
    }

    fun delete(group: Group, message: Message, done: () -> Unit) = act(done) {
        if (!message.canDelete(account.userId, group, System.currentTimeMillis())) {
            actionError = "这条消息已超过可删除时间"
            return@act
        }
        api.cloud("groups/${group.id}/messages/${message.id}", token, method = "DELETE")
        merge(group, emptyList(), fetched = false, removed = setOf(message.id))
    }

    fun mute(group: Group, muted: Boolean) = act {
        thread = api.mute(token, group.id, muted)
    }

    fun setAdmin(group: Group, member: Member, done: () -> Unit) = act(done) {
        api.cloud("groups/${group.id}/admins", token, jsonOf("userId" to member.id, "isAdmin" to (member.role != "admin")))
    }

    fun leave(group: Group, done: () -> Unit) = act(done) {
        api.cloud("groups/${group.id}/leave", token, jsonOf())
        navigate(MailPage.Inbox)
        notice = "已退出群聊"
    }

    override fun onCleared() { cache.close() }
}
