package com.sivmusic.android.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenTogetherBoundsTest {

    // ---------------------------------------------------------------------
    // Inbound message size guard
    // ---------------------------------------------------------------------

    @Test
    fun inboundMessagesWithinLimitAreAllowed() {
        assertTrue(isInboundMessageAllowed(""))
        assertTrue(isInboundMessageAllowed("""{"type":"pong"}"""))
        assertTrue(isInboundMessageAllowed("a".repeat(ListenTogetherClient.MAX_MESSAGE_CHARS)))
    }

    @Test
    fun inboundMessagesOverLimitAreRejected() {
        assertFalse(isInboundMessageAllowed("a".repeat(ListenTogetherClient.MAX_MESSAGE_CHARS + 1)))
        assertFalse(isInboundMessageAllowed("a".repeat(ListenTogetherClient.MAX_MESSAGE_CHARS * 2)))
        assertEquals(512 * 1024, ListenTogetherClient.MAX_MESSAGE_CHARS)
    }

    // ---------------------------------------------------------------------
    // Join requests: dedupe by userId, cap at MAX_ROOM_LIST
    // ---------------------------------------------------------------------

    @Test
    fun joinRequestsDedupeByUserIdKeepingLatestPosition() {
        var list = emptyList<Pair<String, String>>()
        list = appendJoinRequest(list, "u1", "Alice")
        list = appendJoinRequest(list, "u2", "Bob")
        list = appendJoinRequest(list, "u1", "Alice2")
        assertEquals(listOf("u2" to "Bob", "u1" to "Alice2"), list)
    }

    @Test
    fun joinRequestsCapAtFiftyDroppingOldest() {
        var list = emptyList<Pair<String, String>>()
        for (i in 0 until 60) list = appendJoinRequest(list, "u$i", "User$i")
        assertEquals(MAX_ROOM_LIST, list.size)
        assertEquals("u10" to "User10", list.first())
        assertEquals("u59" to "User59", list.last())
    }

    // ---------------------------------------------------------------------
    // Suggestions: unique by id, cap at MAX_ROOM_LIST
    // ---------------------------------------------------------------------

    private fun suggestion(id: String): RoomSuggestion = RoomSuggestion(
        id = id,
        fromUserId = "u1",
        fromUsername = "Alice",
        track = RoomTrack(id = "v$id", title = "T", artist = "A"),
    )

    @Test
    fun suggestionsReplaceSameIdAndKeepOrder() {
        var list = emptyList<RoomSuggestion>()
        list = appendSuggestion(list, suggestion("s1"))
        list = appendSuggestion(list, suggestion("s2"))
        val replacement = suggestion("s1").copy(fromUsername = "Bob")
        list = appendSuggestion(list, replacement)
        assertEquals(listOf("s2", "s1"), list.map { it.id })
        assertEquals("Bob", list.last().fromUsername)
    }

    @Test
    fun suggestionsCapAtFiftyDroppingOldest() {
        var list = emptyList<RoomSuggestion>()
        for (i in 0 until 60) list = appendSuggestion(list, suggestion("s$i"))
        assertEquals(MAX_ROOM_LIST, list.size)
        assertEquals("s10", list.first().id)
        assertEquals("s59", list.last().id)
    }

    // ---------------------------------------------------------------------
    // Room users: dedupe by userId, cap at MAX_ROOM_USERS
    // ---------------------------------------------------------------------

    private fun user(id: String, connected: Boolean = true): RoomUser =
        RoomUser(userId = id, username = "User$id", isHost = false, isConnected = connected)

    @Test
    fun roomUsersDedupeByUserId() {
        var list = emptyList<RoomUser>()
        list = appendRoomUser(list, user("u1"))
        list = appendRoomUser(list, user("u2"))
        list = appendRoomUser(list, user("u1", connected = false))
        assertEquals(listOf("u2", "u1"), list.map { it.userId })
        assertFalse(list.last().isConnected)
    }

    @Test
    fun roomUsersCapAtHundredDroppingOldest() {
        var list = emptyList<RoomUser>()
        for (i in 0 until 120) list = appendRoomUser(list, user("u$i"))
        assertEquals(MAX_ROOM_USERS, list.size)
        assertEquals("u20", list.first().userId)
        assertEquals("u119", list.last().userId)
    }
}
