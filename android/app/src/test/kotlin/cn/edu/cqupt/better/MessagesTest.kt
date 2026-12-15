package cn.edu.cqupt.better

import cn.edu.cqupt.better.data.Group
import cn.edu.cqupt.better.data.History
import cn.edu.cqupt.better.data.Message
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.characters
import cn.edu.cqupt.better.data.message
import cn.edu.cqupt.better.data.preview
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagesTest {
    private val sent = Message(9_007_199_254_740_999, "me", "同学", "member", "测试", 1_800_000_000_000)
    private val incoming = sent.copy(id = sent.id - 1, sender = "peer")

    @Test fun sentMessagesDoNotAdvanceCursorOverUnseenReplies() {
        val fetched = History(afterId = sent.id - 2)
        val pending = fetched.merge(listOf(sent), fetched = false)
        assertEquals(fetched.afterId, pending.afterId)
        val updated = pending.merge(listOf(incoming, sent, incoming), fetched = true)
        assertEquals(listOf(incoming, sent), updated.rows)
        assertEquals(sent.id, updated.afterId)
        assertEquals(updated, updated.merge(listOf(incoming), fetched = true))
    }

    @Test fun parsesLongIdsAndCountsCodePoints() {
        val row = JSONObject("""{"id":9007199254740999, "fromUserId":"me", "fromUsername":"同学",
            "fromRole":"member", "content":"测试", "createdAt":1800000000000}""")
        assertEquals(sent, row.message())
        assertEquals(200, "🍐".repeat(200).characters())
    }

    @Test fun waitsForPeerUntilReplyOrRetentionExpires() {
        val one = History(listOf(sent))
        assertTrue(one.waitingForReply("me", sent.time))
        assertFalse(one.waitingForReply("me", sent.time + 7L * 86_400_000))
        assertFalse(one.merge(listOf(incoming), true).waitingForReply("me", sent.time))
    }

    @Test fun respectsTemporaryMuteAndDeletionRules() {
        val group = Group("g", "群", "member", "", 8, true, false, "", "", 0)
        val admin = group.copy(role = "admin")
        val owner = group.copy(role = "owner")
        val now = sent.time + 120_001
        assertFalse(group.canSend)
        assertTrue(admin.canSend)
        assertTrue(sent.canDelete("me", group, now - 1))
        assertTrue(sent.canDelete("me", group, sent.time - 1_000))
        assertFalse(sent.canDelete("me", group, now))
        assertFalse(incoming.canDelete("me", group, sent.time))
        assertTrue(incoming.canDelete("me", admin, now))
        assertFalse(incoming.copy(role = "owner").canDelete("me", admin, now))
        assertTrue(incoming.copy(role = "owner").canDelete("me", owner, now))
    }

    @Test fun reconcilesRecentDeletionsWithoutErasingOlderMessages() {
        val old = incoming.copy(id = 1, time = incoming.time - 8L * 86_400_000)
        val rows = (2L..103L).map { incoming.copy(id = it) }
        val history = History(listOf(old) + rows, 103)
        val full = rows.filter { it.id >= 3 && it.id != 92L }
        assertEquals(100, full.size)
        assertEquals(setOf(92L), history.retracted(full, sent.time))
        assertEquals(setOf(92L, 2L, 3L), history.retracted(full.drop(1), sent.time))
        assertEquals((2L..103L).toSet(), history.retracted(emptyList(), sent.time))
        val pending = History().merge(listOf(sent), fetched = false)
        assertEquals(0, pending.afterId)
        assertEquals(setOf(sent.id), pending.retracted(emptyList(), sent.time))
    }

    @Test fun newerLocalPreviewSurvivesServerRetentionAndOnlineChangesWin() {
        val peer = Peer("user", "用户名", "", false)
        assertEquals(sent.time to sent.content, peer.preview(sent))
        val group = Group("g", "群", "member", "", 1, false, false, "新成员", "新消息", sent.time + 1)
        assertEquals((sent.time + 1) to "新成员：新消息", group.preview(sent))
        assertEquals(sent.time to "同学：测试", group.copy(lastTime = 0).preview(sent))
    }
}
