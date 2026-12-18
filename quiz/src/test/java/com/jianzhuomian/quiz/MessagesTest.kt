package com.jianzhuomian.quiz

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MessagesTest {
    @Before
    fun setUp() = Messages.resetForTest(RuntimeEnvironment.getApplication())

    private fun msg(id: Long, text: String = "hi", photo: Boolean = false) =
        JSONObject().put("id", id).put("from", "妈妈").put("text", text).put("photo", photo).put("at", 1000L)

    @Test
    fun receiveSeeAndAck() {
        assertTrue(Messages.receive(JSONArray().put(msg(1)).put(msg(2, photo = true))) { byteArrayOf(1, 2, 3) })
        assertEquals(listOf(1L, 2L), Messages.unseen().map { it.id })
        assertEquals(listOf(2L, 1L), Messages.all().map { it.id }) // 新的在前
        assertNotNull(Messages.photo(Messages.all()[0]))
        assertNull(Messages.photo(Messages.all()[1]))
        // 服务器重发同一条：不重复
        assertFalse(Messages.receive(JSONArray().put(msg(1))) { null })
        Messages.markSeen(1)
        Messages.markSeen(1)
        assertEquals(listOf(2L), Messages.unseen().map { it.id })
        assertEquals(listOf(1L), Messages.pendingAcks())
        Messages.acked(listOf(1L))
        assertEquals(emptyList<Long>(), Messages.pendingAcks())
    }

    @Test
    fun photoDownloadFailureRetriesLater() {
        assertFalse(Messages.receive(JSONArray().put(msg(5, photo = true))) { null })
        assertTrue(Messages.all().isEmpty())
        assertTrue(Messages.receive(JSONArray().put(msg(5, photo = true))) { byteArrayOf(9) })
        assertEquals(1, Messages.all().size)
    }

    @Test
    fun keepsOnlyRecent() {
        val arr = JSONArray()
        for (i in 1..(Messages.KEEP + 5)) arr.put(msg(i.toLong(), photo = true))
        Messages.receive(arr) { byteArrayOf(1) }
        val all = Messages.all()
        assertEquals(Messages.KEEP, all.size)
        assertEquals((Messages.KEEP + 5).toLong(), all.first().id)
        assertFalse(Messages.receive(JSONArray().put(msg(99, text = " "))) { null }) // 空留言不收
    }

    @Test
    fun wording() {
        assertEquals("妈妈的留言", Messages.Msg(1, "妈妈", "x", false, 0).title)
        assertEquals("家人的留言", Messages.Msg(1, "", "x", false, 0).title)
        assertEquals("3 分钟前", Messages.ago(1000, 1000 + 200))
        assertEquals("2 天前", Messages.ago(0, 2 * 86400 + 5))
        assertTrue(MessageActivity.textSize("短") > MessageActivity.textSize("长".repeat(120)))
    }
}
