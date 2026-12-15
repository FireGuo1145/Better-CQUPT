package cn.edu.cqupt.better.data

import org.json.JSONObject

internal sealed interface Conversation {
    val id: String
    val name: String
    val lastMessage: String
    val lastTime: Long

    val key: String get() = if (this is Group) "group:$id" else "peer:$id"
}

internal data class Peer(
    override val id: String, override val name: String, val studentNo: String,
    val temporary: Boolean, override val lastMessage: String = "", override val lastTime: Long = 0,
) : Conversation {
    val system get() = id == "1"
}

internal data class Group(
    override val id: String, override val name: String, val role: String, val owner: String,
    val count: Int, val muted: Boolean, val canLeave: Boolean, val lastSender: String,
    override val lastMessage: String, override val lastTime: Long, val allGroup: Boolean = false,
) : Conversation {
    val manager get() = role == "owner" || role == "admin"
    val canSend get() = !muted || manager
}

internal data class Member(val id: String, val name: String, val role: String, val studentNo: String, val unifyId: String)
internal data class FriendRequest(
    val id: String, val userId: String, val name: String, val studentNo: String, val note: String, val status: String,
)

internal data class Contacts(
    val peers: List<Peer> = emptyList(), val incoming: List<FriendRequest> = emptyList(),
    val outgoing: List<FriendRequest> = emptyList(),
)

internal data class Message(
    val id: Long, val sender: String, val name: String, val role: String, val content: String,
    val time: Long,
) {
    fun canDelete(accountId: String, group: Group, now: Long) =
        group.role == "owner" || (group.role == "admin" && role != "owner") ||
            (sender == accountId && now - time <= 120_000L)
}

internal data class ChatPage(val conversation: Conversation, val messages: List<Message>)

internal fun Conversation.preview(local: Message?): Pair<Long, String> {
    val recent = local?.takeIf { it.time >= lastTime }
    val name = if (this is Group) recent?.name ?: lastSender else ""
    val summary = recent?.content ?: lastMessage
    return (recent?.time ?: lastTime) to if (name.isBlank()) summary else "$name：$summary"
}

private fun JSONObject.peer(temp: Boolean) = Peer(
    getString("userId"), text("username"), text("studentNo"), temp, text("lastMessage"), optLong("lastMessageAt"),
)

private fun JSONObject.request(prefix: String) = FriendRequest(
    getString("id"), text("${prefix}UserId"), text("${prefix}Username"), text("${prefix}StudentNo"),
    text("note"), text("status"),
)

private fun JSONObject.group() = Group(
    getString("id"), text("name"), text("myRole"), text("ownerUsername").ifBlank { text("ownerUnifyId") },
    optInt("memberCount"), optBoolean("allMuted"), optBoolean("canLeave") && !optBoolean("isAllGroup"),
    text("lastSender"), text("lastMessage"), optLong("lastMessageAt"), optBoolean("isAllGroup"),
)

internal fun JSONObject.message() = Message(
    getLong("id"), getString("fromUserId"), text("fromUsername"),
    if (optBoolean("isOwner")) "owner" else text("fromRole"), getString("content"), getLong("createdAt"),
)

internal suspend fun CampusApi.freePeers(token: String, slot: FreeSlot): List<Peer> =
    cloud("free-peers", token, query = mapOf(
        "week" to slot.week.toString(), "day" to slot.day.toString(), "period" to slot.period.toString(),
        "date" to slot.dateMs.campusDate(),
    )).objects("peers").map { it.peer(!it.optBoolean("isFriend")) }

internal suspend fun CampusApi.contacts(token: String): Contacts {
    val res = cloud("friends", token)
    return Contacts(
        res.objects("friends").map { it.peer(false) } + res.objects("tempChats").map { it.peer(true) },
        res.objects("incoming").map { it.request("from") }, res.objects("outgoing").map { it.request("to") },
    )
}

internal suspend fun CampusApi.groups(token: String): List<Group> = cloud("groups", token).objects("groups").map { it.group() }

internal suspend fun CampusApi.invite(token: String, note: String = "", query: String = "", userId: String = "") {
    require(note.characters() <= 60 && (userId.isNotEmpty() || query.matches(Regex("[0-9]{7}|[0-9]{10}"))))
    cloud("friends/request", token, jsonOf("note" to note, "query" to query, "toUserId" to userId))
}

internal suspend fun CampusApi.chat(token: String, thread: Conversation, cursor: Long): ChatPage {
    val after = mapOf("afterId" to cursor.toString())
    val page = when (thread) {
        is Peer -> cloud("messages", token, query = after + ("peerId" to thread.id))
        is Group -> cloud("groups/${thread.id}/messages", token, query = after)
    }
    val current = when (thread) {
        is Peer -> thread.copy(temporary = !page.optBoolean("isFriend", !thread.temporary) && !thread.system)
        is Group -> page.optJSONObject("group")?.group() ?: thread
    }
    // An absent field must not be mistaken for a fully retracted group history.
    return ChatPage(current, page.getJSONArray("messages").objects().map { it.message() })
}

internal suspend fun CampusApi.send(token: String, thread: Conversation, content: String): Message {
    require(content.isNotBlank() && content.characters() <= 200)
    val body = jsonOf("content" to content)
    val response = when (thread) {
        is Peer -> cloud("messages", token, body.put("toUserId", thread.id))
        is Group -> cloud("groups/${thread.id}/messages", token, body)
    }
    return response.getJSONObject("message").message()
}

internal suspend fun CampusApi.members(token: String, id: String): Pair<Group, List<Member>> {
    val response = cloud("groups/$id/members", token)
    return response.getJSONObject("group").group() to response.objects("members").map {
        Member(it.getString("userId"), it.text("username"), it.text("role"), it.text("studentNo"), it.text("unifyId"))
    }
}

internal suspend fun CampusApi.mute(token: String, id: String, muted: Boolean) =
    cloud("groups/$id/mute", token, jsonOf("allMuted" to muted)).getJSONObject("group").group()
