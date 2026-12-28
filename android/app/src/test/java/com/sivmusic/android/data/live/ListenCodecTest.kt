package com.sivmusic.android.data.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenCodecTest {

    // ---------------------------------------------------------------------
    // A) ListenCodec client encoders
    // ---------------------------------------------------------------------

    @Test
    fun clientSimpleEncodersMatchExactWireLiterals() {
        assertEquals("{\"type\":\"leave_room\"}", ListenCodec.leaveRoom())
        assertEquals("{\"type\":\"request_sync\"}", ListenCodec.requestSync())
        assertEquals("{\"type\":\"ping\"}", ListenCodec.ping())
    }

    @Test
    fun createAndJoinRoomEncoders() {
        val created = JSONObject(ListenCodec.createRoom("Alice"))
        assertEquals("create_room", created.getString("type"))
        assertEquals("Alice", created.getString("username"))
        assertEquals(2, created.length())

        val joined = JSONObject(ListenCodec.joinRoom(" abcd ", "Bob"))
        assertEquals("join_room", joined.getString("type"))
        assertEquals("ABCD", joined.getString("room_code"))
        assertEquals("Bob", joined.getString("username"))
        assertEquals(3, joined.length())
    }

    @Test
    fun reconnectAndUserEncoders() {
        val reconnect = JSONObject(ListenCodec.reconnect("tok"))
        assertEquals("reconnect", reconnect.getString("type"))
        assertEquals("tok", reconnect.getString("session_token"))
        assertEquals(2, reconnect.length())

        val approve = JSONObject(ListenCodec.approveJoin("u1"))
        assertEquals("approve_join", approve.getString("type"))
        assertEquals("u1", approve.getString("user_id"))
        assertEquals(2, approve.length())

        val reject = JSONObject(ListenCodec.rejectJoin("u1"))
        assertEquals("reject_join", reject.getString("type"))
        assertEquals("u1", reject.getString("user_id"))
        assertEquals(2, reject.length())

        val kick = JSONObject(ListenCodec.kickUser("u1"))
        assertEquals("kick_user", kick.getString("type"))
        assertEquals("u1", kick.getString("user_id"))
        assertEquals(2, kick.length())

        val transfer = JSONObject(ListenCodec.transferHost("u1"))
        assertEquals("transfer_host", transfer.getString("type"))
        assertEquals("u1", transfer.getString("user_id"))
        assertEquals(2, transfer.length())
    }

    @Test
    fun guestControlAndSuggestionEncoders() {
        val approve = JSONObject(ListenCodec.approveSuggestion("s1"))
        assertEquals("approve_suggestion", approve.getString("type"))
        assertEquals("s1", approve.getString("id"))
        assertEquals(2, approve.length())

        val reject = JSONObject(ListenCodec.rejectSuggestion("s1"))
        assertEquals("reject_suggestion", reject.getString("type"))
        assertEquals("s1", reject.getString("id"))
        assertEquals(2, reject.length())

        val on = JSONObject(ListenCodec.setGuestControl(true))
        assertEquals("set_guest_control", on.getString("type"))
        assertTrue(on.getBoolean("on"))
        assertEquals(2, on.length())

        val off = JSONObject(ListenCodec.setGuestControl(false))
        assertEquals("set_guest_control", off.getString("type"))
        assertFalse(off.getBoolean("on"))
        assertEquals(2, off.length())
    }

    @Test
    fun playbackEncoderFullAndMinimal() {
        val t1 = RoomTrack("v1", "Title", "Artist", "thumb", 200000L, "u1")
        val t2 = RoomTrack("v2", "Second", "Artist2", null, 180000L, null)
        val full = ListenPlayback(
            kind = "play",
            positionMs = 1500L,
            serverTimeMs = 1650L,
            track = t1,
            queue = listOf(t1, t2),
            playing = true,
            volume = 0.8,
            shuffle = true,
            repeat = "all",
        )
        val o = JSONObject(ListenCodec.playback(full))
        assertEquals("playback", o.getString("type"))
        assertEquals("play", o.getString("kind"))
        assertEquals(1500L, o.getLong("position_ms"))
        assertEquals(1650L, o.getLong("server_time_ms"))
        assertTrue(o.getBoolean("playing"))
        assertEquals(0.8, o.getDouble("volume"), 1e-9)
        assertTrue(o.getBoolean("shuffle"))
        assertEquals("all", o.getString("repeat"))

        val track = o.getJSONObject("track")
        assertEquals("v1", track.getString("id"))
        assertEquals("Title", track.getString("title"))
        assertEquals("Artist", track.getString("artist"))
        assertEquals("thumb", track.getString("thumbnail"))
        assertEquals(200000L, track.getLong("duration_ms"))
        assertEquals("u1", track.getString("queued_by"))

        val queue = o.getJSONArray("queue")
        assertEquals(2, queue.length())
        assertEquals("v1", queue.getJSONObject(0).getString("id"))
        assertEquals("v2", queue.getJSONObject(1).getString("id"))
        assertEquals("Second", queue.getJSONObject(1).getString("title"))

        val minimal = JSONObject(ListenCodec.playback(ListenPlayback(kind = "pause")))
        assertEquals("playback", minimal.getString("type"))
        assertEquals("pause", minimal.getString("kind"))
        assertEquals(0L, minimal.getLong("position_ms"))
        assertEquals(0L, minimal.getLong("server_time_ms"))
        assertFalse(minimal.getBoolean("playing"))
        assertEquals(0.0, minimal.getDouble("volume"), 0.0)
        assertFalse(minimal.has("track"))
        assertFalse(minimal.has("queue"))
        assertFalse(minimal.has("shuffle"))
        assertFalse(minimal.has("repeat"))
        assertEquals(6, minimal.length())

        val explicit = JSONObject(
            ListenCodec.playback(ListenPlayback(kind = "play", shuffle = false, repeat = "off")),
        )
        assertTrue(explicit.has("shuffle"))
        assertTrue(explicit.has("repeat"))
        assertFalse(explicit.getBoolean("shuffle"))
        assertEquals("off", explicit.getString("repeat"))
    }

    @Test
    fun suggestEncoderHandlesNullFields() {
        val bare = JSONObject(ListenCodec.suggest(RoomTrack("v1", "T", "A", null, 0L, null)))
        assertEquals("suggest", bare.getString("type"))
        assertEquals(2, bare.length())
        val bareTrack = bare.getJSONObject("track")
        assertEquals("v1", bareTrack.getString("id"))
        assertTrue(bareTrack.has("thumbnail"))
        assertTrue(bareTrack.isNull("thumbnail"))
        assertFalse(bareTrack.has("queued_by"))
        assertEquals(0L, bareTrack.getLong("duration_ms"))

        val filled = JSONObject(
            ListenCodec.suggest(RoomTrack("v2", "T", "A", "t", 1000L, "u")),
        )
        val filledTrack = filled.getJSONObject("track")
        assertEquals("t", filledTrack.getString("thumbnail"))
        assertEquals("u", filledTrack.getString("queued_by"))
        assertEquals(1000L, filledTrack.getLong("duration_ms"))
    }

    // ---------------------------------------------------------------------
    // B) ListenCodec.decodeServer
    // ---------------------------------------------------------------------

    @Test
    fun decodeRoomCreated() {
        val withState = ListenCodec.decodeServer(
            """{"type":"room_created","room_code":"ABCD","user_id":"u1","session_token":"tok","state":{"room_code":"ABCD","host_id":"u1","is_playing":true,"volume":0.5,"repeat":"all"}}""",
        )
        assertEquals(
            ServerEvent.RoomCreated(
                "ABCD",
                "u1",
                "tok",
                RoomState(roomCode = "ABCD", hostId = "u1", isPlaying = true, volume = 0.5, repeat = "all"),
            ),
            withState,
        )

        val missingState = ListenCodec.decodeServer(
            """{"type":"room_created","room_code":"ABCD","user_id":"u1","session_token":"tok"}""",
        )
        assertEquals(ServerEvent.RoomCreated("ABCD", "u1", "tok", RoomState()), missingState)
    }

    @Test
    fun decodeJoinEvents() {
        assertEquals(
            ServerEvent.JoinRequest("u2", "Bob"),
            ListenCodec.decodeServer("""{"type":"join_request","user_id":"u2","username":"Bob"}"""),
        )

        assertEquals(
            ServerEvent.JoinRejected("Room is full"),
            ListenCodec.decodeServer("""{"type":"join_rejected","reason":"Room is full"}"""),
        )
    }

    @Test
    fun decodeJoinApproved() {
        val withState = ListenCodec.decodeServer(
            """{"type":"join_approved","user_id":"u1","session_token":"tok","state":{"room_code":"WXYZ","users":[{"user_id":"u1","username":"Alice","is_host":true,"is_connected":true}]}}""",
        )
        assertEquals(
            ServerEvent.JoinApproved(
                "u1",
                "tok",
                RoomState(roomCode = "WXYZ", users = listOf(RoomUser("u1", "Alice", true, true))),
            ),
            withState,
        )

        val missingState = ListenCodec.decodeServer(
            """{"type":"join_approved","user_id":"u1","session_token":"tok"}""",
        )
        assertEquals(ServerEvent.JoinApproved("u1", "tok", RoomState()), missingState)
    }

    @Test
    fun decodeReconnected() {
        assertEquals(
            ServerEvent.Reconnected("u1", true, RoomState(roomCode = "ABCD")),
            ListenCodec.decodeServer(
                """{"type":"reconnected","user_id":"u1","is_host":true,"state":{"room_code":"ABCD"}}""",
            ),
        )
        assertEquals(
            ServerEvent.Reconnected("u1", false, RoomState(roomCode = "ABCD")),
            ListenCodec.decodeServer(
                """{"type":"reconnected","user_id":"u1","state":{"room_code":"ABCD"}}""",
            ),
        )
        assertEquals(
            ServerEvent.Reconnected("u1", true, RoomState()),
            ListenCodec.decodeServer("""{"type":"reconnected","user_id":"u1","is_host":true}"""),
        )
    }

    @Test
    fun decodeUserPresenceEvents() {
        assertEquals(
            ServerEvent.UserJoined(RoomUser("u1", "Alice", true, true)),
            ListenCodec.decodeServer(
                """{"type":"user_joined","user":{"user_id":"u1","username":"Alice","is_host":true,"is_connected":true}}""",
            ),
        )
        assertNull(ListenCodec.decodeServer("""{"type":"user_joined"}"""))
        assertEquals(
            ServerEvent.UserJoined(RoomUser("u1", "Alice", false, true)),
            ListenCodec.decodeServer(
                """{"type":"user_joined","user":{"user_id":"u1","username":"Alice"}}""",
            ),
        )

        assertEquals(
            ServerEvent.UserLeft("u1"),
            ListenCodec.decodeServer("""{"type":"user_left","user_id":"u1"}"""),
        )
        assertEquals(
            ServerEvent.UserDisconnected("u1"),
            ListenCodec.decodeServer("""{"type":"user_disconnected","user_id":"u1"}"""),
        )
        assertEquals(
            ServerEvent.UserReconnected("u1"),
            ListenCodec.decodeServer("""{"type":"user_reconnected","user_id":"u1"}"""),
        )
    }

    @Test
    fun decodeHostChanged() {
        assertEquals(
            ServerEvent.HostChanged("u2"),
            ListenCodec.decodeServer("""{"type":"host_changed","host_id":"u2"}"""),
        )
    }

    @Test
    fun decodeSyncPlayback() {
        val ev = ListenCodec.decodeServer(
            """{"type":"sync_playback","kind":"play","position_ms":1500,"server_time_ms":1650,"track":{"id":"v1","title":"T","artist":"A","thumbnail":"th","duration_ms":200000,"queued_by":"u1"},"queue":[{"id":"v2","title":"T2","artist":"A2"}],"playing":true,"volume":0.8,"shuffle":true,"repeat":"all"}""",
        )
        assertEquals(
            ServerEvent.SyncPlayback(
                ListenPlayback(
                    kind = "play",
                    positionMs = 1500L,
                    serverTimeMs = 1650L,
                    track = RoomTrack("v1", "T", "A", "th", 200000L, "u1"),
                    queue = listOf(RoomTrack("v2", "T2", "A2")),
                    playing = true,
                    volume = 0.8,
                    shuffle = true,
                    repeat = "all",
                ),
            ),
            ev,
        )
        assertNull(ListenCodec.decodeServer("""{"type":"sync_playback"}"""))
        assertNull(ListenCodec.decodeServer("""{"type":"sync_playback","kind":""}"""))
    }

    @Test
    fun decodeSyncState() {
        assertEquals(
            ServerEvent.SyncState(
                RoomState(
                    roomCode = "ABCD",
                    isPlaying = true,
                    positionMs = 42000L,
                    volume = 0.5,
                    queue = listOf(RoomTrack("v1", "", "")),
                    guestControl = true,
                    shuffle = true,
                    repeat = "one",
                ),
            ),
            ListenCodec.decodeServer(
                """{"type":"sync_state","state":{"room_code":"ABCD","is_playing":true,"position_ms":42000,"volume":0.5,"queue":[{"id":"v1"}],"guest_control":true,"shuffle":true,"repeat":"one"}}""",
            ),
        )
        assertEquals(
            ServerEvent.SyncState(RoomState()),
            ListenCodec.decodeServer("""{"type":"sync_state"}"""),
        )
    }

    @Test
    fun decodeSuggestionEvents() {
        assertEquals(
            ServerEvent.SuggestionReceived(
                RoomSuggestion("s1", "u1", "Alice", RoomTrack("v1", "T", "A", null, 0L, null)),
            ),
            ListenCodec.decodeServer(
                """{"type":"suggestion_received","suggestion":{"id":"s1","from_user_id":"u1","from_username":"Alice","track":{"id":"v1","title":"T","artist":"A"}}}""",
            ),
        )
        assertNull(ListenCodec.decodeServer("""{"type":"suggestion_received"}"""))
        assertNull(
            ListenCodec.decodeServer("""{"type":"suggestion_received","suggestion":{"id":"s1"}}"""),
        )
        assertNull(
            ListenCodec.decodeServer(
                """{"type":"suggestion_received","suggestion":{"id":"s1","track":{"title":"T"}}}""",
            ),
        )

        assertEquals(
            ServerEvent.SuggestionApproved("s1"),
            ListenCodec.decodeServer("""{"type":"suggestion_approved","id":"s1"}"""),
        )
        assertEquals(
            ServerEvent.SuggestionRejected("s1", "Not allowed"),
            ListenCodec.decodeServer("""{"type":"suggestion_rejected","id":"s1","reason":"Not allowed"}"""),
        )
    }

    @Test
    fun decodeKickedErrorPongAndGuestControl() {
        assertEquals(
            ServerEvent.Kicked("Inappropriate"),
            ListenCodec.decodeServer("""{"type":"kicked","reason":"Inappropriate"}"""),
        )
        assertEquals(
            ServerEvent.ServerError("rate_limited", "Slow down"),
            ListenCodec.decodeServer("""{"type":"error","code":"rate_limited","message":"Slow down"}"""),
        )

        val pong = ListenCodec.decodeServer("""{"type":"pong"}""")
        assertSame(ServerEvent.Pong, pong)
        assertEquals(ServerEvent.Pong, pong)

        assertEquals(
            ServerEvent.GuestControl(true),
            ListenCodec.decodeServer("""{"type":"guest_control","on":true}"""),
        )
        assertEquals(
            ServerEvent.GuestControl(false),
            ListenCodec.decodeServer("""{"type":"guest_control","on":false}"""),
        )
        assertEquals(
            ServerEvent.GuestControl(false),
            ListenCodec.decodeServer("""{"type":"guest_control"}"""),
        )
    }

    @Test
    fun decodeMalformedReturnsNull() {
        val bad = listOf(
            "",
            "   ",
            "not json",
            "[]",
            "{}",
            """{"type":"bogus"}""",
            """{"type":""}""",
            """{"type":"sync_playback","kind":""}""",
        )
        for (raw in bad) {
            assertNull("expected null for [$raw]", ListenCodec.decodeServer(raw))
        }
    }

    // ---------------------------------------------------------------------
    // C) Models
    // ---------------------------------------------------------------------

    @Test
    fun roomTrackCodec() {
        val track = RoomTrack("v1", "Title", "Artist", "thumb", 123456L, "u1")
        val json = track.toJson()
        assertTrue(json.has("thumbnail"))
        assertTrue(json.has("queued_by"))
        assertEquals(track, RoomTrack.fromJson(json))
        assertEquals(track, RoomTrack.fromJson(JSONObject(json.toString())))

        assertNull(RoomTrack.fromJson(JSONObject()))
        assertNull(RoomTrack.fromJson(JSONObject("""{"id":""}""")))
        assertEquals(
            RoomTrack("v1", "", "", null, 0L, null),
            RoomTrack.fromJson(JSONObject("""{"id":"v1"}""")),
        )
        assertEquals(
            RoomTrack("v1", "", "", null, 0L, null),
            RoomTrack.fromJson(JSONObject("""{"id":"v1","thumbnail":null,"queued_by":null}""")),
        )
        assertEquals(
            RoomTrack("v1", "", "", null, 0L, null),
            RoomTrack.fromJson(JSONObject("""{"id":"v1","thumbnail":"","queued_by":""}""")),
        )
    }

    @Test
    fun roomUserCodec() {
        val host = RoomUser("u1", "Alice", true, true)
        val hostJson = host.toJson()
        assertEquals("u1", hostJson.getString("user_id"))
        assertEquals("Alice", hostJson.getString("username"))
        assertTrue(hostJson.getBoolean("is_host"))
        assertTrue(hostJson.getBoolean("is_connected"))
        assertEquals(host, RoomUser.fromJson(hostJson))
        assertEquals(host, RoomUser.fromJson(JSONObject(hostJson.toString())))

        val guest = RoomUser("u2", "Bob", false, false)
        assertEquals(guest, RoomUser.fromJson(guest.toJson()))

        assertEquals(
            RoomUser("u1", "Alice", false, true),
            RoomUser.fromJson(JSONObject("""{"user_id":"u1","username":"Alice"}""")),
        )
        assertEquals(RoomUser("", "", false, true), RoomUser.fromJson(JSONObject()))
    }

    @Test
    fun roomStateDefaults() {
        assertEquals(RoomState(), RoomState.fromJson(null))
        assertEquals(RoomState(), RoomState.fromJson(JSONObject()))

        val blankRepeat = RoomState.fromJson(JSONObject("""{"repeat":""}"""))
        assertEquals("off", blankRepeat.repeat)
        assertEquals(RoomState(), blankRepeat)
        assertEquals("off", RoomState.fromJson(JSONObject("""{"repeat":null}""")).repeat)

        val zeroVolume = RoomState.fromJson(JSONObject("""{"volume":0}"""))
        assertEquals(0.0, zeroVolume.volume, 0.0)
        assertEquals(RoomState(volume = 0.0), zeroVolume)
    }

    @Test
    fun roomStateFullRoundTrip() {
        val host = RoomUser("u1", "Alice", true, true)
        val guest = RoomUser("u2", "Bob", false, false)
        val current = RoomTrack("v1", "Title", "Artist", "thumb", 200000L, "u1")
        val q1 = RoomTrack("v2", "Two", "Artist2", null, 180000L, null)
        val q2 = RoomTrack("v3", "Three", "Artist3", "t3", 190000L, "u2")
        val raw = JSONObject().apply {
            put("room_code", "ABCD")
            put("host_id", "u1")
            put("users", JSONArray().put(host.toJson()).put(guest.toJson()))
            put("current_track", current.toJson())
            put("is_playing", true)
            put("position_ms", 42000L)
            put("last_update_ms", 1700000000000L)
            put("volume", 0.65)
            put("queue", JSONArray().put(q1.toJson()).put(q2.toJson()))
            put("guest_control", true)
            put("shuffle", true)
            put("repeat", "all")
        }
        val state = RoomState.fromJson(raw)
        val expected = RoomState(
            roomCode = "ABCD",
            hostId = "u1",
            users = listOf(host, guest),
            currentTrack = current,
            isPlaying = true,
            positionMs = 42000L,
            lastUpdateMs = 1700000000000L,
            volume = 0.65,
            queue = listOf(q1, q2),
            guestControl = true,
            shuffle = true,
            repeat = "all",
        )
        assertEquals(expected, state)
        assertEquals(0.65, state.volume, 0.0)
    }

    @Test
    fun roomStateSkipsInvalidEntries() {
        val raw = JSONObject().apply {
            put(
                "users",
                JSONArray()
                    .put(JSONObject.NULL)
                    .put(123)
                    .put("bob")
                    .put(JSONObject("""{"user_id":"u1","username":"Alice","is_host":true,"is_connected":true}""")),
            )
            put(
                "queue",
                JSONArray()
                    .put(JSONObject.NULL)
                    .put(42)
                    .put("q")
                    .put(JSONObject("""{"title":"no id"}"""))
                    .put(JSONObject("""{"id":"v1","title":"T","artist":"A"}""")),
            )
            put("current_track", JSONObject("""{"title":"no id"}"""))
        }
        val state = RoomState.fromJson(raw)
        assertEquals(listOf(RoomUser("u1", "Alice", true, true)), state.users)
        assertEquals(listOf(RoomTrack("v1", "T", "A")), state.queue)
        assertNull(state.currentTrack)

        assertNull(
            RoomState.fromJson(JSONObject("""{"current_track":{"title":"no id"}}""")).currentTrack,
        )
        assertNull(RoomState.fromJson(JSONObject("""{"current_track":"nope"}""")).currentTrack)
        assertNull(RoomState.fromJson(JSONObject("""{"current_track":7}""")).currentTrack)
        assertNull(RoomState.fromJson(JSONObject("""{"current_track":[]}""")).currentTrack)
    }

    @Test
    fun listenPlaybackParsesMissingAndMinimalInput() {
        assertNull(ListenPlayback.fromJson(null))
        assertNull(ListenPlayback.fromJson(JSONObject()))
        assertNull(ListenPlayback.fromJson(JSONObject("""{"kind":""}""")))

        val minimal = ListenPlayback.fromJson(JSONObject("""{"kind":"play"}"""))
        assertEquals(
            ListenPlayback(
                kind = "play",
                positionMs = 0L,
                serverTimeMs = 0L,
                track = null,
                queue = null,
                playing = false,
                volume = 0.0,
                shuffle = null,
                repeat = null,
            ),
            minimal,
        )
        assertNotNull(minimal)
        assertEquals(0.0, minimal!!.volume, 0.0)

        val explicitNulls = ListenPlayback.fromJson(
            JSONObject("""{"kind":"play","shuffle":null,"repeat":null}"""),
        )
        assertEquals(ListenPlayback(kind = "play"), explicitNulls)
        assertNull(explicitNulls!!.shuffle)
        assertNull(explicitNulls.repeat)
    }

    @Test
    fun listenPlaybackRoundTrips() {
        val t1 = RoomTrack("v1", "Title", "Artist", "thumb", 200000L, "u1")
        val t2 = RoomTrack("v2", "Two", "Artist2", null, 180000L, null)
        val full = ListenPlayback(
            kind = "play",
            positionMs = 1500L,
            serverTimeMs = 1650L,
            track = t1,
            queue = listOf(t1, t2),
            playing = true,
            volume = 0.8,
            shuffle = true,
            repeat = "all",
        )
        val decoded = ListenPlayback.fromJson(full.toJson())
        assertEquals(full, decoded)
        assertEquals(full, ListenPlayback.fromJson(JSONObject(full.toJson().toString())))

        val withEmptyQueue = ListenPlayback(kind = "play", queue = emptyList())
        val decodedEmptyQueue = ListenPlayback.fromJson(withEmptyQueue.toJson())
        assertEquals(withEmptyQueue, decodedEmptyQueue)
        assertNotNull(decodedEmptyQueue)
        assertEquals(emptyList<RoomTrack>(), decodedEmptyQueue!!.queue)

        val withoutQueue = ListenPlayback(kind = "play", queue = null)
        val decodedWithoutQueue = ListenPlayback.fromJson(withoutQueue.toJson())
        assertEquals(withoutQueue, decodedWithoutQueue)
        assertNotNull(decodedWithoutQueue)
        assertNull(decodedWithoutQueue!!.queue)

        val explicitFalseOff = ListenPlayback(kind = "play", shuffle = false, repeat = "off")
        val decodedFalseOff = ListenPlayback.fromJson(explicitFalseOff.toJson())
        assertEquals(explicitFalseOff, decodedFalseOff)
        assertNotNull(decodedFalseOff)
        assertEquals(false, decodedFalseOff!!.shuffle)
        assertEquals("off", decodedFalseOff.repeat)
    }

    @Test
    fun listenPlaybackSkipsInvalidEntries() {
        val p = ListenPlayback.fromJson(
            JSONObject(
                """{"kind":"play","queue":[null,42,"q",{"title":"no id"},{"id":"v1","title":"T","artist":"A"},{"id":""},{"id":"v2"}]}""",
            ),
        )
        assertNotNull(p)
        assertEquals(listOf(RoomTrack("v1", "T", "A"), RoomTrack("v2", "", "")), p!!.queue)

        val invalidTrack = ListenPlayback.fromJson(
            JSONObject("""{"kind":"play","track":{"title":"no id"}}"""),
        )
        assertNotNull(invalidTrack)
        assertNull(invalidTrack!!.track)

        val nonObjectTrack = ListenPlayback.fromJson(
            JSONObject("""{"kind":"play","track":"nope","queue":"nope"}"""),
        )
        assertNotNull(nonObjectTrack)
        assertNull(nonObjectTrack!!.track)
        assertNull(nonObjectTrack.queue)

        val noVolume = ListenPlayback.fromJson(JSONObject("""{"kind":"play"}"""))
        assertNotNull(noVolume)
        assertEquals(0.0, noVolume!!.volume, 0.0)
    }

    @Test
    fun livePositionMsExtrapolatesOnlyWhenPlayingFromValidTimestamp() {
        assertEquals(
            7000L,
            RoomState(isPlaying = true, positionMs = 5000L, lastUpdateMs = 1000L).livePositionMs(3000L),
        )
        assertEquals(
            5000L,
            RoomState(isPlaying = false, positionMs = 5000L, lastUpdateMs = 1000L).livePositionMs(3000L),
        )
        assertEquals(
            5000L,
            RoomState(isPlaying = true, positionMs = 5000L, lastUpdateMs = 1000L).livePositionMs(500L),
        )
        assertEquals(
            5000L,
            RoomState(isPlaying = true, positionMs = 5000L, lastUpdateMs = 1000L).livePositionMs(1000L),
        )
        assertEquals(
            5000L,
            RoomState(isPlaying = true, positionMs = 5000L, lastUpdateMs = 0L).livePositionMs(3000L),
        )
        assertEquals(
            0L,
            RoomState(isPlaying = false, positionMs = -100L, lastUpdateMs = 0L).livePositionMs(3000L),
        )
        assertEquals(
            0L,
            RoomState(isPlaying = true, positionMs = -100L, lastUpdateMs = 0L).livePositionMs(3000L),
        )
        assertEquals(
            5000L,
            RoomState(isPlaying = true, positionMs = 5000L, lastUpdateMs = -5L).livePositionMs(3000L),
        )
        assertEquals(
            0L,
            RoomState(isPlaying = true, positionMs = -100L, lastUpdateMs = -5L).livePositionMs(3000L),
        )
    }

    // ---------------------------------------------------------------------
    // D) ListenTogetherClient.normalizeUrl
    // ---------------------------------------------------------------------

    @Test
    fun normalizeUrlKeepsAndUpgradesSchemes() {
        assertEquals(
            "wss://sync.sivmusic.app/ws",
            ListenTogetherClient.normalizeUrl("wss://sync.sivmusic.app/ws"),
        )
        assertEquals("ws://localhost:8080", ListenTogetherClient.normalizeUrl("ws://localhost:8080"))
        assertEquals("WSS://Host/ws", ListenTogetherClient.normalizeUrl("WSS://Host/ws"))
        assertEquals("wss://example.com/ws", ListenTogetherClient.normalizeUrl("https://example.com/ws"))
        assertEquals("ws://localhost:8080", ListenTogetherClient.normalizeUrl("http://localhost:8080"))
        assertEquals("wss://example.com/ws", ListenTogetherClient.normalizeUrl("  https://example.com/ws  "))
        assertEquals("wss://EXAMPLE.COM", ListenTogetherClient.normalizeUrl("HTTPS://EXAMPLE.COM"))
        assertEquals(
            "wss://sync.sivmusic.app/ws",
            ListenTogetherClient.normalizeUrl("sync.sivmusic.app/ws"),
        )
        assertEquals("wss://example.com", ListenTogetherClient.normalizeUrl("example.com"))
        assertNull(ListenTogetherClient.normalizeUrl("ftp://host"))
    }

    @Test
    fun normalizeUrlRejectsInvalidInput() {
        val bad = listOf(
            "",
            "   ",
            "wss://",
            "wss:///ws",
            "ws://bad host",
            "https://",
            "http://",
            "https:///ws",
        )
        for (raw in bad) {
            assertNull("expected null for [$raw]", ListenTogetherClient.normalizeUrl(raw))
        }
    }

    // ---------------------------------------------------------------------
    // E) ListenInvite
    // ---------------------------------------------------------------------

    @Test
    fun listenInviteDefaultServer() {
        assertEquals("wss://sync.sivmusic.app/ws", ListenInvite.DEFAULT_SERVER)

        val defaults = listOf(
            "",
            "   ",
            ListenInvite.DEFAULT_SERVER,
            "https://sync.sivmusic.app/ws",
            "sync.sivmusic.app/ws",
            "WSS://SYNC.SIVMUSIC.APP/WS",
        )
        for (server in defaults) {
            assertTrue("expected default for [$server]", ListenInvite.isDefaultServer(server))
        }

        val others = listOf(
            "wss://listen.example.com/ws",
            "wss://sync.sivmusic.app/ws/extra",
            "wss://",
        )
        for (server in others) {
            assertFalse("expected non-default for [$server]", ListenInvite.isDefaultServer(server))
        }
    }

    @Test
    fun listenInviteMakesInvite() {
        assertEquals("ABCD", ListenInvite.makeInvite("", "abcd"))
        assertEquals("ABCD", ListenInvite.makeInvite("   ", " abcd "))
        assertEquals("ABCD", ListenInvite.makeInvite(ListenInvite.DEFAULT_SERVER, "abcd"))
        assertEquals("ABCD", ListenInvite.makeInvite("https://sync.sivmusic.app/ws", "abcd"))
        assertEquals(
            "ABCD@listen.example.com",
            ListenInvite.makeInvite("wss://listen.example.com/ws", "abcd"),
        )
        assertEquals(
            "ABCD@example.com/custom",
            ListenInvite.makeInvite("wss://example.com/custom", "abcd"),
        )
        assertEquals(
            "ABCD@localhost:8080",
            ListenInvite.makeInvite("ws://localhost:8080", "abcd"),
        )
        assertEquals("", ListenInvite.makeInvite("wss://example.com/ws", ""))
        assertEquals("", ListenInvite.makeInvite("wss://example.com/ws", "   "))
        assertEquals("", ListenInvite.makeInvite("", ""))
        assertEquals("ABCD", ListenInvite.makeInvite("wss://", "abcd"))
    }

    @Test
    fun listenInviteMakesLink() {
        assertEquals("https://sivmusic.app/listen/#ABCD", ListenInvite.makeLink("", "abcd"))
        assertEquals(
            "https://sivmusic.app/listen/#ABCD@example.com",
            ListenInvite.makeLink("wss://example.com/ws", "abcd"),
        )
        assertEquals(
            "https://sivmusic.app/listen/#ABCD@localhost:8080",
            ListenInvite.makeLink("ws://localhost:8080", "abcd"),
        )
        assertEquals(
            "https://sivmusic.app/listen/#ABCD@example.com%2Fcustom",
            ListenInvite.makeLink("wss://example.com/custom", "abcd"),
        )
        assertEquals("", ListenInvite.makeLink("wss://example.com/ws", ""))
        assertEquals("", ListenInvite.makeLink("", "   "))
    }

    @Test
    fun listenInviteParsesPlainInvites() {
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("abcd"))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("  AbCd  "))
        assertEquals(
            ParsedInvite("wss://example.com/ws", "ABCD"),
            ListenInvite.parse("abcd@example.com"),
        )
        assertEquals(
            ParsedInvite("wss://localhost:8080/ws", "ABCD"),
            ListenInvite.parse("abcd@localhost:8080"),
        )
        assertEquals(
            ParsedInvite("wss://example.com/ws", "CODE"),
            ListenInvite.parse("CODE@wss://example.com"),
        )
        assertEquals(
            ParsedInvite("wss://example.com/ws", "CODE"),
            ListenInvite.parse("CODE@wss://example.com/ws"),
        )
        assertEquals(
            ParsedInvite("wss://example.com/custom", "CODE"),
            ListenInvite.parse("CODE@example.com/custom"),
        )
        assertEquals(
            ParsedInvite("ws://localhost:8080/ws", "CODE"),
            ListenInvite.parse("CODE@ws://localhost:8080"),
        )
    }

    @Test
    fun listenInviteRejectsInvalidInvites() {
        val bad = listOf("", "   ", "@example.com", "CODE@", "CODE@wss://")
        for (raw in bad) {
            assertNull("expected null for [$raw]", ListenInvite.parse(raw))
        }
    }

    @Test
    fun listenInviteParsesLinks() {
        assertEquals(
            ParsedInvite(null, "ABCD"),
            ListenInvite.parse("https://sivmusic.app/listen/#ABCD"),
        )
        assertEquals(
            ParsedInvite("wss://example.com/ws", "ABCD"),
            ListenInvite.parse("https://sivmusic.app/listen/#ABCD@example.com"),
        )
        assertEquals(
            ParsedInvite("wss://example.com/ws", "ABCD"),
            ListenInvite.parse("https://sivmusic.app/listen/#ABCD%40example.com"),
        )
        assertEquals(
            ParsedInvite(null, "ABCD"),
            ListenInvite.parse("https://sivmusic.app/listen#ABCD"),
        )
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("sivmusic://listen/ABCD"))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("SIVMUSIC://LISTEN/abcd"))
        assertEquals(ParsedInvite(null, "ABCD"), ListenInvite.parse("sivmusic://listen/ABCD/"))
        assertEquals(
            ParsedInvite("wss://example.com/ws", "ABCD"),
            ListenInvite.parse("sivmusic://listen/ABCD@example.com"),
        )
    }

    @Test
    fun listenInviteRejectsInvalidLinks() {
        val bad = listOf(
            "https://evil.example/listen/#ABCD",
            "https://sivmusic.app/listen/",
            "https://sivmusic.app/listen/#",
            "sivmusic://listen/",
            "sivmusic://other/ABCD",
            "sivmusic://listen/ABCD/extra",
            "https://sivmusic.app/listen/#https://evil.com",
            "https://sivmusic.app/listen/#https%3A%2F%2Fevil.com",
            "sivmusic://listen/https://evil.com",
            "https://sivmusic.app/listen/#%ZZ",
        )
        for (raw in bad) {
            assertNull("expected null for [$raw]", ListenInvite.parse(raw))
        }
    }

    @Test
    fun listenInviteRoundTrips() {
        val cases: List<Triple<String, String?, String>> = listOf(
            Triple("", null, "ab12"),
            Triple("wss://listen.example.com/ws", "wss://listen.example.com/ws", "AB12"),
            Triple("https://listen.example.com/ws", "wss://listen.example.com/ws", "AB12"),
            Triple("wss://example.com/custom", "wss://example.com/custom", "AB12"),
            Triple("ws://localhost:8080", "wss://localhost:8080/ws", "AB12"),
        )
        for ((server, expectedServer, code) in cases) {
            val invite = ListenInvite.makeInvite(server, code)
            assertNotNull(invite)
            assertEquals(
                "invite round trip for [$server]",
                ParsedInvite(expectedServer, code.uppercase()),
                ListenInvite.parse(invite),
            )

            val link = ListenInvite.makeLink(server, code)
            assertTrue("link for [$server] starts with listen URL", link.startsWith("https://sivmusic.app/listen/#"))
            assertEquals(
                "link round trip for [$server]",
                ParsedInvite(expectedServer, code.uppercase()),
                ListenInvite.parse(link),
            )
        }
    }
}
