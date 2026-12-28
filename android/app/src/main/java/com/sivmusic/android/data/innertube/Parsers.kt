package com.sivmusic.android.data.innertube

import com.sivmusic.android.data.model.AlbumPage
import com.sivmusic.android.data.model.ArtistPage
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.BrowseKind
import com.sivmusic.android.data.model.HistoryGroup
import com.sivmusic.android.data.model.HomeChip
import com.sivmusic.android.data.model.HomePage
import com.sivmusic.android.data.model.HomeSection
import com.sivmusic.android.data.model.LyricsLine
import com.sivmusic.android.data.model.LyricsResult
import com.sivmusic.android.data.model.MoodSection
import com.sivmusic.android.data.model.MoodTile
import com.sivmusic.android.data.model.NextResult
import com.sivmusic.android.data.model.PlaylistContinuation
import com.sivmusic.android.data.model.PlaylistPage
import com.sivmusic.android.data.model.QuerySuggestion
import com.sivmusic.android.data.model.ResolvedStream
import com.sivmusic.android.data.model.SearchResults
import com.sivmusic.android.data.model.SearchSuggestions
import com.sivmusic.android.data.model.Song
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ports of the desktop `crates/innertube/src/models` parsers. Every function tolerates missing
 * keys and JSON nulls: InnerTube responses are sparse and change shape between clients.
 */
object Parsers {

    private val TYPE_LABELS = setOf(
        "Song", "Video", "Album", "Single", "EP", "Playlist", "Artist", "Episode", "Podcast",
    )

    // ---- small text helpers ------------------------------------------------------------------

    fun textOf(v: Any?): String? = when (v) {
        is String -> v
        is JSONObject -> textOrRuns(v)
        else -> null
    }

    fun isDurationText(s: String?): Boolean {
        val t = s?.trim().orEmpty()
        return t.contains(':') && t.all { it.isDigit() || it == ':' }
    }

    fun isYearText(s: String?): Boolean = s != null && s.length == 4 && s.all { it.isDigit() }

    // ---- runs / flex columns -----------------------------------------------------------------

    private fun runs(node: JSONObject?, key: String): List<JSONObject>? =
        node?.obj(key)?.arr("runs")?.objects()

    fun flexRuns(node: JSONObject, index: Int): List<JSONObject>? =
        node.arr("flexColumns")?.optJSONObject(index)
            ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.arr("runs")?.objects()

    fun flexText(node: JSONObject, index: Int): String? =
        node.arr("flexColumns")?.optJSONObject(index)
            ?.obj("musicResponsiveListItemFlexColumnRenderer")?.obj("text")?.let { textOrRuns(it) }

    fun firstArtistId(runs: List<JSONObject>?): String? {
        runs ?: return null
        for (r in runs) {
            val id = r.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
            if (id != null && id.startsWith("UC")) return id
        }
        return null
    }

    private fun artistRunsFiltered(runs: List<JSONObject>?): List<JSONObject> {
        runs ?: return emptyList()
        return runs.filter { run ->
            val id = run.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
            id != null && id.startsWith("UC")
        }
    }

    fun albumFromRuns(runs: List<JSONObject>?): String? {
        runs ?: return null
        for (r in runs) {
            val id = r.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
            val text = r.str("text")?.trim()
            if (id != null && id.startsWith("MPRE") && !text.isNullOrEmpty()) return text
        }
        return null
    }

    private fun yearFromRuns(runs: List<JSONObject>?): String? {
        runs ?: return null
        if (runs.size <= 1) return null
        val last = runs.last()
        val text = last.str("text")?.trim()
        return if (last.opt("navigationEndpoint") == null && isYearText(text)) text else null
    }

    data class Subtitle(val artists: String, val album: String?, val duration: String?)

    private data class Group(val text: String, val artistLink: Boolean)

    private fun subtitleGroups(runs: List<JSONObject>): List<Group> {
        val groups = ArrayList<Group>(4)
        var text = StringBuilder()
        var link = false
        for (run in runs) {
            val t = run.str("text").orEmpty()
            if (t.trim() == "•") {
                groups += Group(text.toString().trim(), link)
                text = StringBuilder()
                link = false
            } else {
                text.append(t)
                if (firstArtistId(listOf(run)) != null) link = true
            }
        }
        groups += Group(text.toString().trim(), link)
        return groups
    }

    fun splitSubtitle(runs: List<JSONObject>?): Subtitle {
        if (runs == null) return Subtitle("", null, null)
        val groups = subtitleGroups(runs).toMutableList()
        if (groups.size > 1 && !groups[0].artistLink &&
            (groups[0].text in TYPE_LABELS ||
                groups.drop(1).any { it.artistLink } ||
                (groups.size == 2 && isDurationText(groups[1].text)))
        ) {
            groups.removeAt(0)
        }
        val texts = groups.map { it.text }
        val artists = texts.firstOrNull()?.takeIf { !isDurationText(it) }.orEmpty()
        val duration = texts.lastOrNull { isDurationText(it) }
        val album = texts.getOrNull(1)?.takeIf { it != duration }
        return Subtitle(artists, album, duration)
    }

    fun artistsFromRuns(runs: List<JSONObject>?): String = splitSubtitle(runs).artists

    fun durationFromRuns(runs: List<JSONObject>?): String? = splitSubtitle(runs).duration

    // ---- row classification ------------------------------------------------------------------

    private fun endpointVideoType(endpoint: JSONObject?): String? =
        (endpoint?.obj("watchEndpoint") ?: endpoint?.obj("watchPlaylistEndpoint"))
            ?.obj("watchEndpointMusicSupportedConfigs")?.obj("watchEndpointMusicConfig")?.str("musicVideoType")

    private fun rowVideoType(node: JSONObject): String? {
        val overlay = (node.obj("overlay") ?: node.obj("thumbnailOverlay"))
            ?.obj("musicItemThumbnailOverlayRenderer")?.obj("content")
            ?.obj("musicPlayButtonRenderer")?.obj("playNavigationEndpoint")
            ?.takeIf { endpointVideoType(it) != null }
        return endpointVideoType(overlay ?: node.obj("navigationEndpoint"))
    }

    fun isVideoRow(node: JSONObject): Boolean {
        val t = rowVideoType(node) ?: return false
        return t != "MUSIC_VIDEO_TYPE_ATV" && t != "MUSIC_VIDEO_TYPE_PRIVATELY_OWNED_TRACK"
    }

    fun isUploadRow(node: JSONObject): Boolean = rowVideoType(node) == "MUSIC_VIDEO_TYPE_PRIVATELY_OWNED_TRACK"

    fun isExplicit(node: JSONObject?): Boolean {
        node ?: return false
        for (key in listOf("badges", "subtitleBadges", "subtitleBadge")) {
            val b = node.opt(key) ?: continue
            if (findAllInAny(b, "iconType").any { it.str("iconType") == "MUSIC_EXPLICIT_BADGE" }) return true
        }
        return false
    }

    private fun findAllInAny(v: Any?, key: String): List<JSONObject> = when (v) {
        is JSONObject -> findAll(v, key) + if (v.str(key) != null) listOf(v) else emptyList()
        is JSONArray -> v.objects().flatMap { findAllInAny(it, key) }
        else -> emptyList()
    }

    private fun listItemVideoId(node: JSONObject): String? {
        node.obj("playlistItemData")?.str("videoId")?.let { return it }
        node.obj("navigationEndpoint")?.obj("watchEndpoint")?.str("videoId")?.let { return it }
        return node.obj("overlay")?.let { findFirstStr(it, "videoId") }
    }

    private fun albumId(node: JSONObject): String? =
        findAll(node, "browseId").firstNotNullOfOrNull { e ->
            e.str("browseId")?.takeIf { it.startsWith("MPRE") }
        }

    private fun fixedColumnText(node: JSONObject): String? {
        val cols = node.arr("fixedColumns") ?: return null
        for (c in cols.objects()) {
            val t = c.obj("musicResponsiveListItemFixedColumnRenderer")?.obj("text")?.let { textOrRuns(it) }
            if (isDurationText(t)) return t
        }
        return null
    }

    private fun clickableLink(node: JSONObject, index: Int): Boolean =
        flexRuns(node, index)?.any { it.opt("navigationEndpoint") != null } == true

    private fun playCount(node: JSONObject): String? {
        val raw = flexText(node, 2)?.trim() ?: return null
        if (clickableLink(node, 2) || raw.isEmpty() || !raw[0].isDigit() || raw.contains(':')) return null
        return raw.substringBeforeLast(' ', raw)
    }

    private fun albumColumn(node: JSONObject): String? {
        val t = flexText(node, 2)?.trim() ?: return null
        if (t.isEmpty() || isDurationText(t) || playCount(node) != null) return null
        return t
    }

    private fun episodeDuration(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val hourWords = setOf("h", "hr", "hrs", "hour", "hours", "std", "時間", "時", "小时", "小時", "시간")
        data class Part(val n: Int, val unit: String)
        val parts = ArrayList<Part>()
        var rest = raw.trimStart { !it.isDigit() }
        while (rest.isNotEmpty()) {
            val numEnd = rest.indexOfFirst { !it.isDigit() }.let { if (it < 0) rest.length else it }
            val num = rest.substring(0, numEnd).toIntOrNull() ?: return null
            val after = rest.substring(numEnd)
            val unitEnd = after.indexOfFirst { it.isDigit() }.let { if (it < 0) after.length else it }
            val unit = after.substring(0, unitEnd).trim().trimEnd('.').lowercase()
            parts += Part(num, unit)
            rest = after.substring(unitEnd)
        }
        fun isHour(u: String) = u in hourWords
        return when (parts.size) {
            1 -> if (isHour(parts[0].unit)) "${parts[0].n}:00:00" else "${parts[0].n}:00"
            2 -> if (isHour(parts[0].unit)) "${parts[0].n}:${parts[1].n.toString().padStart(2, '0')}:00"
                 else "${parts[0].n}:${parts[1].n.toString().padStart(2, '0')}"
            3 -> "${parts[0].n}:${parts[1].n.toString().padStart(2, '0')}:${parts[2].n.toString().padStart(2, '0')}"
            else -> null
        }
    }

    private fun parseEpisodeItem(node: JSONObject): Song? {
        val tap = node.obj("onTap") ?: node.obj("overlay") ?: return null
        val videoId = findFirstStr(tap, "videoId") ?: return null
        val title = textOf(node.opt("title")) ?: return null
        val duration = node.obj("playbackProgress")?.obj("musicPlaybackProgressRenderer")
            ?.obj("durationText")?.let { textOrRuns(it) }?.let { episodeDuration(it) }
        return Song(
            videoId = videoId,
            title = title,
            artists = textOf(node.opt("secondTitle")).orEmpty(),
            duration = duration,
            durationMs = Song.parseDuration(duration) * 1000L,
            thumbnail = lastThumbnail(node.obj("thumbnail") ?: node),
            isEpisode = true,
        )
    }

    // ---- song rows ---------------------------------------------------------------------------

    fun parseListItem(node: JSONObject): Song? {
        val videoId = listItemVideoId(node) ?: return null
        val title = flexText(node, 0).orEmpty()
        if (title.isEmpty()) return null
        val runs = flexRuns(node, 1)
        val sub = splitSubtitle(runs)
        val isVideo = isVideoRow(node)
        val duration = sub.duration ?: fixedColumnText(node) ?: flexText(node, 2)?.takeIf { isDurationText(it) }
        var album = sub.album?.takeIf { !isVideo }
        if (album == null) {
            val flexCount = node.arr("flexColumns")?.length() ?: 0
            for (i in 3 until flexCount) {
                album = flexRuns(node, i)?.let { albumFromRuns(it) }
                if (album != null) break
            }
        }
        if (album == null) album = albumColumn(node)
        val playCount = playCount(node)
        return Song(
            videoId = videoId,
            title = title,
            artists = sub.artists,
            artistId = firstArtistId(runs),
            album = album,
            albumId = albumId(node),
            duration = duration,
            durationMs = Song.parseDuration(duration) * 1000L,
            thumbnail = lastThumbnail(node),
            isVideo = isVideo,
            isUpload = isUploadRow(node),
            isEpisode = false,
            explicit = isExplicit(node),
            year = yearFromRuns(runs),
            playCount = playCount,
        )
    }

    private fun parsePanelVideo(node: JSONObject): Song? {
        val videoId = node.str("videoId") ?: return null
        val title = textOf(node.opt("title")) ?: return null
        val byline = (node.obj("longBylineText") ?: node.obj("shortBylineText"))?.arr("runs")?.objects()
        val sub = splitSubtitle(byline)
        val duration = textOf(node.opt("lengthText"))
        return Song(
            videoId = videoId,
            title = title,
            artists = sub.artists,
            artistId = firstArtistId(byline),
            album = albumFromRuns(byline),
            albumId = albumId(node),
            year = yearFromRuns(byline),
            duration = duration,
            durationMs = Song.parseDuration(duration) * 1000L,
            thumbnail = lastThumbnail(node),
            isVideo = isVideoRow(node),
            isUpload = isUploadRow(node),
            explicit = isExplicit(node),
        )
    }

    private fun panelRows(root: JSONObject): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        fun walk(v: Any?) {
            when (v) {
                is JSONObject -> {
                    val keys = v.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k == "counterpart") continue
                        val child = v.opt(k)
                        if (k == "playlistPanelVideoRenderer" && child is JSONObject) out += child
                        walk(child)
                    }
                }
                is JSONArray -> for (i in 0 until v.length()) walk(v.opt(i))
            }
        }
        walk(root)
        return out
    }

    // ---- browse targets ----------------------------------------------------------------------

    fun browseTarget(browseId: String): Pair<BrowseKind, String> {
        val id = browseId.removePrefix("MPLA")
        return when {
            id.startsWith("MPRE") || id.startsWith("VLMPRE") ||
                id.startsWith("FEmusic_library_privately_owned_release_detail") -> BrowseKind.ALBUM to id
            id.startsWith("UC") -> BrowseKind.ARTIST to id
            else -> BrowseKind.PLAYLIST to id
        }
    }

    private fun parseCardOrRow(node: JSONObject): BrowseItem? {
        node.obj("musicTwoRowItemRenderer")?.let { return parseTwoRowItem(it) }
        node.obj("musicResponsiveListItemRenderer")?.let { row ->
            parseListItem(row)?.let { return songToBrowse(it) }
            listItemToBrowseItem(row)?.let { return it }
        }
        node.obj("musicMultiRowListItemRenderer")?.let { row ->
            parseEpisodeItem(row)?.let { return songToBrowse(it) }
        }
        return null
    }

    private fun songToBrowse(song: Song): BrowseItem = BrowseItem(
        kind = BrowseKind.SONG,
        id = song.videoId,
        title = song.title,
        subtitle = song.artists.takeIf { it.isNotEmpty() },
        thumbnail = song.thumbnail,
        duration = song.duration,
        isVideo = song.isVideo,
        explicit = song.explicit,
    )

    fun parseTwoRowItem(node: JSONObject): BrowseItem? {
        val title = textOf(node.opt("title")) ?: return null
        val subtitle = textOf(node.opt("subtitle"))
        val thumbnail = lastThumbnail(node)
        val nav = node.obj("navigationEndpoint")
        nav?.obj("watchEndpoint")?.str("videoId")?.let { vid ->
            val runs = runs(node, "subtitle")
            val sub = splitSubtitle(runs)
            return BrowseItem(
                kind = BrowseKind.SONG,
                id = vid,
                title = title,
                subtitle = sub.artists.takeIf { it.isNotEmpty() } ?: subtitle,
                thumbnail = thumbnail,
                duration = sub.duration,
                isVideo = isVideoRow(node),
                explicit = isExplicit(node),
            )
        }
        nav?.obj("watchPlaylistEndpoint")?.str("playlistId")?.let { pid ->
            return BrowseItem(
                kind = BrowseKind.PLAYLIST,
                id = "VL$pid",
                title = title,
                subtitle = subtitle,
                thumbnail = thumbnail,
                explicit = isExplicit(node),
            )
        }
        val browseId = nav?.obj("browseEndpoint")?.str("browseId") ?: return null
        val (kind, id) = browseTarget(browseId)
        return BrowseItem(kind, id, title, subtitle, thumbnail, explicit = isExplicit(node))
    }

    fun listItemToBrowseItem(node: JSONObject): BrowseItem? {
        val title = flexText(node, 0) ?: return null
        val subtitle = flexText(node, 1)
        val thumbnail = lastThumbnail(node)
        val browseId = node.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
        if (browseId != null) {
            val (kind, id) = browseTarget(browseId)
            return BrowseItem(kind, id, title, subtitle, thumbnail, explicit = isExplicit(node))
        }
        val vid = listItemVideoId(node) ?: return null
        val runs = flexRuns(node, 1)
        return BrowseItem(
            kind = BrowseKind.SONG,
            id = vid,
            title = title,
            subtitle = artistsFromRuns(runs).takeIf { it.isNotEmpty() },
            thumbnail = thumbnail,
            duration = durationFromRuns(runs),
            isVideo = isVideoRow(node),
            explicit = isExplicit(node),
        )
    }

    private fun cardShelfMain(card: JSONObject): BrowseItem? {
        val title = textOf(card.opt("title")) ?: return null
        val thumbnail = lastThumbnail(card.obj("thumbnail"))
        val runs = runs(card, "subtitle")
        val subtitle = artistsFromRuns(runs)
        val nav = card.obj("title")?.arr("runs")?.objects()?.firstOrNull()?.obj("navigationEndpoint")
            ?: card.obj("onTap") ?: card.obj("navigationEndpoint")
        nav?.obj("watchEndpoint")?.str("videoId")?.let { vid ->
            return BrowseItem(
                kind = BrowseKind.SONG,
                id = vid,
                title = title,
                subtitle = subtitle.takeIf { it.isNotEmpty() } ?: textOf(card.opt("subtitle")),
                thumbnail = thumbnail,
                duration = durationFromRuns(runs),
                isVideo = isVideoRow(card),
                explicit = isExplicit(card),
            )
        }
        val bid = nav?.obj("browseEndpoint")?.str("browseId") ?: return null
        val (kind, id) = browseTarget(bid)
        return BrowseItem(kind, id, title, textOf(card.opt("subtitle")), thumbnail, explicit = isExplicit(card))
    }

    // ---- home / moods ------------------------------------------------------------------------

    fun parseHome(root: JSONObject): HomePage {
        val chips = findAll(root, "chipCloudChipRenderer").mapNotNull { c ->
            val title = textOf(c.opt("text")) ?: return@mapNotNull null
            val params = c.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("params")
                ?: return@mapNotNull null
            HomeChip(title, params)
        }
        val sections = ArrayList<HomeSection>()
        for (shelf in findAll(root, "musicCarouselShelfRenderer")) {
            val header = findAll(shelf, "musicCarouselShelfBasicHeaderRenderer").firstOrNull()
            val title = header?.let { textOf(it.opt("title")) }.orEmpty()
            val items = shelf.arr("contents")?.objects()?.mapNotNull { parseCardOrRow(it) }.orEmpty()
            if (items.isEmpty()) continue
            val more = header?.obj("moreContentButton")?.let { findAll(it, "browseEndpoint").firstOrNull() }
            sections += HomeSection(
                title = title,
                items = items,
                moreBrowseId = more?.str("browseId"),
                moreParams = more?.str("params"),
            )
        }
        return HomePage(chips, sections, continuationToken(root))
    }

    fun parseMoods(root: JSONObject): List<MoodSection> {
        val out = ArrayList<MoodSection>()
        for (grid in findAll(root, "gridRenderer")) {
            val headerNode = grid.optJSONObject("header") ?: continue
            val title = findAll(headerNode, "gridHeaderRenderer")
                .firstOrNull()?.let { textOf(it.opt("title")) } ?: continue
            val items = findAll(grid.optJSONObject("items") ?: JSONObject(), "musicNavigationButtonRenderer")
                .mapNotNull { b ->
                    val params = b.obj("clickCommand")?.let { findAll(it, "browseEndpoint").firstOrNull() }?.str("params")
                        ?: return@mapNotNull null
                    val argb = b.obj("solid")?.long("leftStripeColor") ?: return@mapNotNull null
                    val label = textOf(b.opt("buttonText")) ?: return@mapNotNull null
                    MoodTile(label, params, String.format("#%06x", argb and 0xFFFFFF))
                }
            if (items.isNotEmpty()) out += MoodSection(title, items)
        }
        return out
    }

    fun parseHistory(root: JSONObject): List<HistoryGroup> {
        val out = ArrayList<HistoryGroup>()
        for (shelf in findAll(root, "musicShelfRenderer")) {
            val title = textOf(shelf.opt("title")) ?: continue
            val items = findAllShallow(shelf.obj("contents"), "musicResponsiveListItemRenderer")
                .mapNotNull { parseListItem(it) }
            if (items.isNotEmpty()) out += HistoryGroup(title, items)
        }
        return out
    }

    fun parseLibrary(root: JSONObject): List<BrowseItem> {
        val cards = findAll(root, "musicTwoRowItemRenderer").mapNotNull { parseTwoRowItem(it) }
        if (cards.isNotEmpty()) return cards
        return findAll(root, "musicResponsiveListItemRenderer").mapNotNull { listItemToBrowseItem(it) }
    }

    // ---- playlist / album / artist -----------------------------------------------------------

    private fun playlistHeader(root: JSONObject): JSONObject? =
        findAll(root, "musicResponsiveHeaderRenderer").firstOrNull()
            ?: findAll(root, "musicDetailHeaderRenderer").firstOrNull()

    private fun headerDescription(root: JSONObject, header: JSONObject?): String? {
        header?.let { textOf(it.opt("description")) }?.let { return it }
        return findAll(root, "musicDescriptionShelfRenderer").firstOrNull()?.let { textOf(it.opt("description")) }
    }

    private fun playlistRows(root: JSONObject, show: String?): List<Song> {
        val tracks = findAllShallow(root, "musicResponsiveListItemRenderer").mapNotNull { parseListItem(it) }
        val episodes = findAllShallow(root, "musicMultiRowListItemRenderer").mapNotNull { row ->
            parseEpisodeItem(row)?.let { if (it.artists.isEmpty() && show != null) it.copy(artists = show) else it }
        }
        return tracks + episodes
    }

    private fun trackShelf(root: JSONObject): JSONObject? =
        findAll(root, "musicPlaylistShelfRenderer").firstOrNull() ?: findAll(root, "musicShelfRenderer").firstOrNull()

    fun parsePlaylist(root: JSONObject): PlaylistPage {
        val header = playlistHeader(root)
        val title = header?.let { textOf(it.opt("title")) }.orEmpty()
        val subtitle = header?.let { textOf(it.opt("secondSubtitle")) ?: textOf(it.opt("subtitle")) }
        val thumbnail = header?.let { lastThumbnail(it) }
        val cover = header?.obj("thumbnail")?.let { lastThumbnail(it) }
        val songs = playlistRows(root, title.ifEmpty { null }).map {
            if (it.thumbnail == null && cover != null) it.copy(thumbnail = cover) else it
        }
        val owned = findAll(root, "musicEditablePlaylistDetailHeaderRenderer").isNotEmpty()
        val collaborative = findAll(root, "facepile").any { f ->
            findAll(f, "tag").any { it.str("tag") == "PAplaylist_collaborate" } ||
                f.arr("tag")?.objects()?.any { it.str("tag") == "PAplaylist_collaborate" } == true
        }
        val continuation = continuationToken(trackShelf(root))
        return PlaylistPage(
            title = title,
            subtitle = subtitle,
            thumbnail = thumbnail,
            description = headerDescription(root, header),
            owned = owned,
            collaborative = collaborative,
            explicit = isExplicit(header),
            songs = songs,
            continuation = continuation,
            suggestionsToken = null,
        )
    }

    fun parsePlaylistContinuation(root: JSONObject): PlaylistContinuation =
        PlaylistContinuation(playlistRows(root, null), continuationToken(trackShelf(root)) ?: continuationToken(root))

    private fun parseCarousel(node: JSONObject): HomeSection? {
        val header = findAll(node, "musicCarouselShelfBasicHeaderRenderer").firstOrNull()
        val title = header?.let { textOf(it.opt("title")) }.orEmpty()
        val items = node.arr("contents")?.objects()?.mapNotNull { parseCardOrRow(it) }.orEmpty()
        if (items.isEmpty()) return null
        val more = header?.obj("moreContentButton")?.let { findAll(it, "browseEndpoint").firstOrNull() }
        return HomeSection(title, items, more?.str("browseId"), more?.str("params"))
    }

    fun parseAlbum(root: JSONObject): AlbumPage {
        val header = playlistHeader(root)
        val title = header?.let { textOf(it.opt("title")) }.orEmpty()
        val subtitle = header?.let { textOf(it.opt("subtitle")) }
        val year = subtitle?.split('•')?.lastOrNull()?.trim()?.takeIf { isYearText(it) }
        val strapline = header?.obj("straplineTextOne")
        val artist = strapline?.let { textOrRuns(it) }
        val straplineRuns = strapline?.arr("runs")?.objects()
        val artistId = firstArtistId(straplineRuns)
        val thumbnail = header?.obj("thumbnail")?.let { lastThumbnail(it) }
        val description = headerDescription(root, header)
        val songs = findAll(root, "musicResponsiveListItemRenderer").mapNotNull { parseListItem(it) }.map { s ->
            var out = s
            if (out.thumbnail == null && thumbnail != null) out = out.copy(thumbnail = thumbnail)
            if (out.artists.isEmpty()) {
                val a = artist
                if (!a.isNullOrEmpty()) out = out.copy(artists = a, artistId = out.artistId ?: artistId)
            }
            if (title.isNotEmpty()) out = out.copy(album = title)
            if (year != null) out = out.copy(year = out.year ?: year)
            out
        }
        var playlistId: String? = null
        for (row in findAll(root, "musicResponsiveListItemRenderer")) {
            val pid = findAll(row, "playlistId").firstNotNullOfOrNull { e ->
                e.str("playlistId")?.takeIf { it.startsWith("OLAK5uy_") }
            }
            if (pid != null) { playlistId = pid; break }
        }
        if (playlistId == null && header != null) {
            val toggle = findAll(header, "toggleButtonRenderer").firstOrNull { findFirstStr(it, "playlistId") != null }
            playlistId = toggle?.let { findFirstStr(it, "playlistId") }
        }
        val sections = findAll(root, "musicCarouselShelfRenderer").mapNotNull { parseCarousel(it) }
        return AlbumPage(
            title = title,
            artist = artist,
            artistId = artistId,
            thumbnail = thumbnail,
            year = year,
            description = description,
            playlistId = playlistId,
            inLibrary = false,
            explicit = isExplicit(header),
            songs = songs,
            sections = sections,
        )
    }

    fun parseArtist(root: JSONObject, browseId: String): ArtistPage {
        val header = findAll(root, "musicImmersiveHeaderRenderer").firstOrNull()
            ?: findAll(root, "musicHeaderRenderer").firstOrNull()
            ?: findAll(root, "musicVisualHeaderRenderer").firstOrNull()
        val name = header?.let { textOf(it.opt("title")) }.orEmpty()
        val description = header?.let { textOf(it.opt("description")) }
        val thumbnail = header?.obj("thumbnail")?.let { lastThumbnail(it) } ?: header?.let { lastThumbnail(it) }
        val avatar = header?.obj("foregroundThumbnail")?.let { lastThumbnail(it) }
        val sub = header?.let { findAll(it, "subscribeButtonRenderer").firstOrNull() }
        val channelId = sub?.str("channelId") ?: browseId
        val subscribed = sub?.bool("subscribed") ?: false
        val subscribers = sub?.let { textOrRuns(it.opt("longSubscriberCountText")) ?: textOrRuns(it.opt("subscriberCountText")) }
        val monthly = header?.let { textOrRuns(it.opt("monthlyListenerCount")) }
        var topSongs = emptyList<Song>()
        var topSongsId: String? = null
        val sections = ArrayList<HomeSection>()
        val contents = findAll(root, "sectionListRenderer").firstOrNull { it.arr("contents") != null }?.arr("contents")?.objects()
        if (contents != null) {
            for (node in contents) {
                val shelf = node.obj("musicShelfRenderer")
                if (shelf != null) {
                    if (topSongs.isEmpty()) {
                        topSongs = findAll(shelf, "musicResponsiveListItemRenderer").mapNotNull { parseListItem(it) }
                        val bottom = shelf.obj("bottomEndpoint") ?: shelf
                        topSongsId = findAll(bottom, "browseId").firstNotNullOfOrNull { e ->
                            e.str("browseId")?.takeIf { it.startsWith("VL") }
                        }
                    }
                } else {
                    node.obj("musicCarouselShelfRenderer")?.let { c -> parseCarousel(c)?.let { sections += it } }
                }
            }
        }
        val radio = header?.let { h -> findAll(h, "playlistId").firstNotNullOfOrNull { e -> e.str("playlistId")?.takeIf { it.startsWith("RD") } } }
        return ArtistPage(
            name = name,
            description = description,
            thumbnail = thumbnail,
            avatar = avatar,
            channelId = channelId,
            subscribed = subscribed,
            subscribers = subscribers,
            monthlyListeners = monthly,
            radioPlaylistId = radio,
            topSongs = topSongs,
            topSongsId = topSongsId,
            sections = sections,
        )
    }

    // ---- search ------------------------------------------------------------------------------

    fun parseSearchAll(root: JSONObject): SearchResults {
        val r = SearchResults()
        val top = ArrayList<BrowseItem>()
        val songs = ArrayList<BrowseItem>()
        val albums = ArrayList<BrowseItem>()
        val artists = ArrayList<BrowseItem>()
        val playlists = ArrayList<BrowseItem>()
        val contents = findAll(root, "sectionListRenderer").firstNotNullOfOrNull { it.arr("contents")?.objects() } ?: return r
        for (node in contents) {
            val card = node.obj("musicCardShelfRenderer")
            if (card != null) {
                cardShelfMain(card)?.let { top += it }
                card.arr("contents")?.objects()?.forEach { c ->
                    c.obj("musicResponsiveListItemRenderer")?.let { li ->
                        listItemToBrowseItem(li)?.let { top += it }
                    }
                }
            } else {
                for (li in findAll(node, "musicResponsiveListItemRenderer")) {
                    val bi = listItemToBrowseItem(li) ?: continue
                    when (bi.kind) {
                        BrowseKind.ALBUM -> albums += bi
                        BrowseKind.ARTIST -> artists += bi
                        BrowseKind.PLAYLIST -> playlists += bi
                        else -> songs += bi
                    }
                }
            }
        }
        return SearchResults(top, songs, albums, artists, playlists)
    }

    fun parseSearchCards(root: JSONObject): List<BrowseItem> =
        findAll(root, "musicResponsiveListItemRenderer").mapNotNull { li ->
            val nav = li.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
            if (nav != null) listItemToBrowseItem(li) else parseListItem(li)?.let { songToBrowse(it) }
        }

    fun parseSearchSuggestions(root: JSONObject): SearchSuggestions {
        val queries = ArrayList<QuerySuggestion>()
        val items = ArrayList<BrowseItem>()
        for (section in findAll(root, "searchSuggestionsSectionRenderer")) {
            val contents = section.arr("contents")?.objects() ?: continue
            for (c in contents) {
                c.obj("musicResponsiveListItemRenderer")?.let { li ->
                    listItemToBrowseItem(li)?.let { items += it }
                    continue
                }
                val hist = c.obj("historySuggestionRenderer")
                val s = hist ?: c.obj("searchSuggestionRenderer") ?: continue
                val text = findFirstStr(s, "query") ?: textOf(s.opt("suggestion")) ?: continue
                queries += QuerySuggestion(text, history = hist != null)
            }
        }
        return SearchSuggestions(queries.distinctBy { it.text }, items)
    }

    // ---- next --------------------------------------------------------------------------------

    fun parseNext(root: JSONObject): NextResult {
        val items = panelRows(root).mapNotNull { parsePanelVideo(it) }
        val continuation = findFirstStr(root, "continuation")
        val automix = findAll(root, "automixPreviewVideoRenderer").firstNotNullOfOrNull { n -> findFirstStr(n, "playlistId") }
        val lyrics = findAll(root, "browseEndpoint").firstNotNullOfOrNull { be ->
            be.str("browseId")?.takeIf { findFirstStr(be, "pageType") == "MUSIC_PAGE_TYPE_TRACK_LYRICS" }
        }
        return NextResult(items, continuation, lyrics, automix)
    }

    // ---- lyrics ------------------------------------------------------------------------------

    fun parseLyricsTimed(root: JSONObject): List<LyricsLine> {
        for (arr in findAllArrays(root, "timedLyricsData")) {
            val out = ArrayList<LyricsLine>()
            for (e in arr.objects()) {
                val text = e.str("lyricLine") ?: continue
                val ms = e.obj("cueRange")?.str("startTimeMilliseconds")?.toLongOrNull()
                    ?: e.obj("cueRange")?.long("startTimeMilliseconds") ?: continue
                out += LyricsLine(ms, text)
            }
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    fun parseLyricsPlain(root: JSONObject): Pair<String, String?>? {
        val shelf = findAll(root, "musicDescriptionShelfRenderer").firstOrNull() ?: return null
        val text = textOf(shelf.opt("description")) ?: return null
        return text to textOf(shelf.opt("footer"))
    }

    fun parseLyrics(root: JSONObject, source: String): LyricsResult {
        val lines = parseLyricsTimed(root)
        if (lines.isNotEmpty()) return LyricsResult(lines = lines, source = source)
        val plain = parseLyricsPlain(root)
        return if (plain != null) LyricsResult(plain = plain.first, footer = plain.second, source = source)
        else LyricsResult(source = source)
    }

    // ---- player ------------------------------------------------------------------------------

    data class Format(
        val itag: Int,
        val url: String?,
        val mimeType: String,
        val bitrate: Int,
        val width: Int?,
        val audioQuality: String?,
        val audioChannels: Int?,
        val loudnessDb: Double?,
        val isOriginal: Boolean,
        val ciphered: Boolean,
    ) {
        val isAudio: Boolean get() = width == null || mimeType.startsWith("audio/")
        val qualityRank: Int
            get() = when (audioQuality) {
                "AUDIO_QUALITY_HIGH" -> 3
                "AUDIO_QUALITY_MEDIUM" -> 2
                "AUDIO_QUALITY_LOW" -> 1
                else -> 0
            }
        val codecScore: Int
            get() = when {
                mimeType.contains("opus") -> 2
                mimeType.contains("mp4a") -> 1
                else -> 0
            }
    }

    data class Playability(val ok: Boolean, val status: String, val reason: String?)

    data class PlayerOutcome(
        val stream: ResolvedStream? = null,
        val status: String = "",
        val reason: String? = null,
        val playable: Boolean = false,
    )

    private fun parseFormats(arr: JSONArray?): List<Format> {
        arr ?: return emptyList()
        val out = ArrayList<Format>()
        for (o in arr.objects()) {
            val mime = o.str("mimeType") ?: continue
            val itag = o.int("itag") ?: 0
            val track = o.obj("audioTrack")
            val original = track == null || (track.bool("isAutoDubbed") != true && track.bool("audioIsDefault") == true)
            out += Format(
                itag = itag,
                url = o.str("url"),
                mimeType = mime,
                bitrate = o.long("bitrate")?.toInt() ?: 0,
                width = o.int("width"),
                audioQuality = o.str("audioQuality"),
                audioChannels = o.int("audioChannels"),
                loudnessDb = o.dbl("loudnessDb"),
                isOriginal = original,
                ciphered = o.str("signatureCipher") != null || o.str("cipher") != null,
            )
        }
        return out
    }

    /** Picks the best audio format for [lowQuality] (capped at 128 kbps when possible). */
    fun pickFormat(formats: List<Format>, lowQuality: Boolean): Format? {
        val audio = formats.filter { it.isAudio && it.url != null && !it.ciphered }
        if (audio.isEmpty()) return null
        val original = audio.filter { it.isOriginal }
        val pool = if (original.isEmpty()) audio else original
        return if (lowQuality) {
            val capped = pool.filter { it.bitrate <= 128_000 }
            val use = if (capped.isEmpty()) pool else capped
            use.maxWithOrNull(
                compareBy<Format> { it.isOriginal }.thenBy { it.bitrate },
            )
        } else {
            pool.maxWithOrNull(
                compareBy<Format> { it.qualityRank }
                    .thenBy { it.audioChannels ?: 2 }
                    .thenBy { it.codecScore }
                    .thenBy { it.bitrate },
            )
        }
    }

    fun parsePlayer(root: JSONObject, lowQuality: Boolean): PlayerOutcome {
        val status = root.obj("playabilityStatus")
        val state = status?.str("status") ?: "ERROR"
        if (state != "OK") {
            return PlayerOutcome(status = state, reason = status?.str("reason"), playable = false)
        }
        val details = root.obj("videoDetails")
        val streaming = root.obj("streamingData")
        val title = details?.str("title")
        val author = details?.str("author")
        val durationMs = (details?.long("lengthSeconds") ?: 0L) * 1000L
        val isLive = details?.bool("isLive") == true
        val thumbnail = details?.let { lastThumbnail(it) }
        if (streaming == null) {
            return PlayerOutcome(status = "UNPLAYABLE", reason = "No streaming data", playable = true)
        }
        if (isLive) {
            val hls = streaming.str("hlsManifestUrl") ?: streaming.str("hlsLiveStreamUrl")
            if (!hls.isNullOrEmpty()) {
                val track = details?.str("musicVideoType")
                return PlayerOutcome(
                    stream = ResolvedStream(
                        url = hls, mimeType = "application/x-mpegURL", bitrate = 0, itag = 0,
                        isHls = true, durationMs = 0, title = title, author = author, isLive = true,
                        isVideo = track != null && track != "MUSIC_VIDEO_TYPE_ATV",
                        thumbnail = thumbnail,
                    ),
                    status = "OK", playable = true,
                )
            }
            return PlayerOutcome(status = "UNPLAYABLE", reason = "Live stream has no manifest", playable = true)
        }
        var formats = parseFormats(streaming.arr("adaptiveFormats"))
        var chosen = pickFormat(formats, lowQuality)
        if (chosen == null) {
            formats = parseFormats(streaming.arr("formats"))
            chosen = pickFormat(formats, lowQuality)
        }
        if (chosen == null) {
            return PlayerOutcome(status = "UNPLAYABLE", reason = "No direct audio stream", playable = true)
        }
        return PlayerOutcome(
            stream = ResolvedStream(
                url = chosen.url!!,
                mimeType = chosen.mimeType,
                bitrate = chosen.bitrate,
                itag = chosen.itag,
                isHls = false,
                durationMs = durationMs,
                loudnessDb = chosen.loudnessDb,
                title = title,
                author = author,
                isLive = false,
                isVideo = false,
                thumbnail = thumbnail,
            ),
            status = "OK",
            playable = true,
        )
    }
}
