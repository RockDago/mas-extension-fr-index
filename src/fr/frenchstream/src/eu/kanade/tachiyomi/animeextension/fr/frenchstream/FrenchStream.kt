package eu.kanade.tachiyomi.animeextension.fr.frenchstream

import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.lib.cloudflareinterceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.lib.doodextractor.DoodExtractor
import eu.kanade.tachiyomi.lib.filemoonextractor.FilemoonExtractor
import eu.kanade.tachiyomi.lib.playlistutils.PlaylistUtils
import eu.kanade.tachiyomi.lib.sibnetextractor.SibnetExtractor
import eu.kanade.tachiyomi.lib.streamwishextractor.StreamWishExtractor
import eu.kanade.tachiyomi.lib.uqloadextractor.UqloadExtractor
import eu.kanade.tachiyomi.lib.vidmolyextractor.VidMolyExtractor
import eu.kanade.tachiyomi.lib.vidzyextractor.VidzyExtractor
import eu.kanade.tachiyomi.lib.voeextractor.VoeExtractor
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.util.asJsoup
import extensionsfr.utils.AnimeDomainSource
import extensionsfr.utils.Extractor
import extensionsfr.utils.LazyMutable
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

class FrenchStream : AnimeDomainSource() {

    override val name = "French Stream"

    override val lang = "fr"

    override val supportsLatest = true

    override var baseUrl by LazyMutable {
        preferences.getString(PREF_DOMAIN_KEY, DEFAULT_DOMAIN)?.takeIf { it.isNotBlank() } ?: DEFAULT_DOMAIN
    }

    override val client: OkHttpClient = network.client.newBuilder()
        .addInterceptor(CloudflareInterceptor(network.client))
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
        .add("Referer", "$baseUrl/")

    // ============================ Extractors ============================

    private class FilemoonWrapper(private val client: OkHttpClient) : Extractor() {
        override val name = "Filemoon"
        override val supportedUrls = listOf(
            "filemoon.sx",
            "filemoon.to",
            "filemoon.nl",
            "mxzhxco8dft.com",
            "kokoflix.lol",
            "trakx.lol",
            "vidara.to",
            "giobeqw.com",
            "ogbnequ.store",
        )
        private val extractor by lazy { FilemoonExtractor(client) }
        private val playlistUtils by lazy { PlaylistUtils(client) }
        override fun videosFromHoster(hoster: Hoster): List<Video> {
            val vidaraVideos = extractVidaraVideos(hoster)
            if (vidaraVideos.isNotEmpty()) return vidaraVideos
            return extractor.videosFromUrl(hoster.hosterUrl, "${hoster.hosterName} - ")
        }

        private fun extractVidaraVideos(hoster: Hoster): List<Video> {
            val httpUrl = hoster.hosterUrl.toHttpUrlOrNull() ?: return emptyList()
            val filecode = httpUrl.pathSegments.lastOrNull()?.takeIf { it.isNotBlank() } ?: return emptyList()
            if (!httpUrl.encodedPath.contains("/e/")) return emptyList()

            return try {
                val origin = "${httpUrl.scheme}://${httpUrl.host}"
                val payload = JSONObject()
                    .put("filecode", filecode)
                    .put("device", "web")
                    .toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val apiHeaders = Headers.Builder()
                    .add("Referer", hoster.hosterUrl)
                    .add("Origin", origin)
                    .add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                    .build()
                val json = client.newCall(POST("$origin/api/stream", apiHeaders, payload)).execute().use { res ->
                    if (!res.isSuccessful) return emptyList()
                    JSONObject(res.body.string())
                }
                val streamingUrl = json.optString("streaming_url").takeIf { it.startsWith("http") }
                    ?: return emptyList()
                val subtitleTracks = buildList {
                    val subs = json.optJSONArray("subtitles") ?: return@buildList
                    for (i in 0 until subs.length()) {
                        val sub = subs.optJSONObject(i) ?: continue
                        val file = sub.optString("file_path").takeIf { it.startsWith("http") } ?: continue
                        val label = sub.optString("label").ifBlank { sub.optString("language", "Sub") }
                        add(Track(file, label))
                    }
                }
                playlistUtils.extractFromHls(
                    streamingUrl,
                    referer = "$origin/",
                    subtitleList = subtitleTracks,
                    videoNameGen = { "${hoster.hosterName} - $it" },
                )
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    private class DoodWrapper(private val client: OkHttpClient) : Extractor() {
        override val name = "Doodstream"
        override val supportedUrls = listOf("dood.to", "dood.so", "dood.la", "dood.ws", "doodstream.com", "doods.pro", "ds2play.com", "d0o0d.com", "do0od.com", "playmogo.com")
        private val extractor by lazy { DoodExtractor(client) }
        override fun videosFromHoster(hoster: Hoster): List<Video> {
            return extractor.videoFromUrl(hoster.hosterUrl, hoster.hosterName)?.let { listOf(it) } ?: emptyList()
        }
    }

    private class StreamWishWrapper(private val client: OkHttpClient, private val headers: Headers) : Extractor() {
        override val name = "StreamWish"
        override val supportedUrls = listOf("streamwish", "wishembed", "mwish", "strwish", "awish", "sugarswish")
        private val extractor by lazy { StreamWishExtractor(client, headers) }
        override fun videosFromHoster(hoster: Hoster): List<Video> {
            return extractor.videosFromUrl(hoster.hosterUrl, hoster.hosterName)
        }
    }

    override val extractorList: List<Extractor> = listOf(
        VidzyExtractor(client),
        VoeExtractor(client, headers),
        UqloadExtractor(client),
        StreamWishWrapper(client, headers),
        VidMolyExtractor(client),
        SibnetExtractor(client),
        FilemoonWrapper(client),
        DoodWrapper(client),
    )

    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()

    // ============================== Popular ===============================

    override fun popularAnimeRequest(page: Int): Request =
        GET("$baseUrl/films/page/$page/", headers)

    override fun popularAnimeParse(response: Response): AnimesPage =
        parseAnimeList(response.asJsoup())

    // ============================== Latest ================================

    override fun latestUpdatesRequest(page: Int): Request =
        GET("$baseUrl/page/$page/", headers)

    override fun latestUpdatesParse(response: Response): AnimesPage =
        parseAnimeList(response.asJsoup())

    // ============================== Search ================================

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        if (query.isNotBlank()) {
            val body = FormBody.Builder()
                .add("do", "search")
                .add("subaction", "search")
                .add("search_start", page.toString())
                .add("full_search", "0")
                .add("result_from", ((page - 1) * 10 + 1).toString())
                .add("story", query.trim())
                .build()

            val postHeaders = headers.newBuilder()
                .add("Content-Type", "application/x-www-form-urlencoded")
                .build()

            return POST("$baseUrl/index.php?do=search", postHeaders, body)
        }

        var path = ""
        for (filter in filters) {
            when (filter) {
                is CategoryFilter -> {
                    if (filter.toUriPart().isNotBlank()) {
                        path = filter.toUriPart()
                    }
                }
                is GenreFilter -> {
                    if (filter.toUriPart().isNotBlank()) {
                        path = filter.toUriPart()
                    }
                }
                else -> {}
            }
        }

        val targetUrl = if (path.isNotBlank()) {
            "$baseUrl$path/page/$page/"
        } else {
            "$baseUrl/page/$page/"
        }

        return GET(targetUrl, headers)
    }

    override fun searchAnimeParse(response: Response): AnimesPage =
        parseAnimeList(response.asJsoup())

    private fun parseAnimeList(document: Document): AnimesPage {
        val elements = document.select("div#dle-content div.short")
        val animeList = elements.mapNotNull { element ->
            val linkEl = element.selectFirst("a.short-poster") ?: element.selectFirst("a[href]")
                ?: return@mapNotNull null
            val pageUrl = linkEl.absUrl("href").toHttpUrlOrNull() ?: return@mapNotNull null
            val titleText = element.selectFirst("div.short-title")?.text()
                ?: linkEl.attr("alt").takeIf { it.isNotBlank() }
                ?: linkEl.text().takeIf { it.isNotBlank() }
                ?: return@mapNotNull null

            val imgEl = element.selectFirst("img")
            val imgUrl = imgEl?.let { it.absUrl("data-src").ifBlank { it.absUrl("src") } } ?: ""

            SAnime.create().apply {
                title = titleText.trim()
                thumbnail_url = imgUrl
                url = pageUrl.pathWithQuery()
                fetch_type = FetchType.Episodes
            }
        }

        val hasNextPage = document.selectFirst("div.pagi-nav .pnext a, span.pnext a, span.navigation span + a") != null
        return AnimesPage(animeList, hasNextPage)
    }

    // =========================== Anime Details ============================

    override suspend fun getAnimeDetails(anime: SAnime): SAnime {
        checkBaseUrl()
        return super.getAnimeDetails(anime).apply {
            fetch_type = FetchType.Episodes
        }
    }

    override fun animeDetailsParse(response: Response): SAnime {
        val document = response.asJsoup()
        return SAnime.create().apply {
            title = document.selectFirst("h1.f-title, div.f-title")?.text()
                ?: document.selectFirst("h1")?.text() ?: ""
            description = document.selectFirst("div.f-desc, div.mov-desc, div[itemprop=description]")?.text() ?: ""
            genre = document.select("ul.f-meta a[href*='/genre/'], div.mov-desc a[href*='/genre/']").joinToString(", ") {
                it.text()
            }
            thumbnail_url = document.selectFirst(".f-poster img, .mov-poster img")?.let {
                it.absUrl("data-src").ifBlank { it.absUrl("src") }
            } ?: ""
            status = SAnime.COMPLETED
            fetch_type = FetchType.Episodes
        }
    }

    // ============================== Episodes ==============================

    override fun episodeListParse(response: Response): List<SEpisode> {
        val pageUrl = response.request.url
        val document = response.asJsoup()
        val episodeList = mutableListOf<SEpisode>()

        // Store a single page URL so clients can normalize it without dropping any players.
        val serieData = seriesDataElement(document)
        val filmData = filmDataElement(document)
        val newsId = newsId(document, pageUrl, serieData ?: filmData)

        if (newsId != null && serieData == null) {
            val hosters = movieHosters(pageUrl, newsId)
            if (filmData != null || hosters.isNotEmpty()) {
                episodeList.add(
                    SEpisode.create().apply {
                        name = MOVIE_EPISODE_NAME
                        episode_number = 1F
                        scanlator = hosterLanguages(hosters)
                        url = pageUrl.pathWithQuery()
                    },
                )
            }
        } else if (newsId != null) {
            val data = seriesPlayerData(pageUrl, newsId)
            if (data != null) {
                val keys = sequenceOf("vf", "vostfr")
                    .mapNotNull { data.optJSONObject(it) }
                    .flatMap { it.keys().asSequence() }
                    .distinct()
                    .filter { it.toIntOrNull() != null }

                for (key in keys) {
                    val hosters = seriesHosters(pageUrl, data, key)
                    if (hosters.isEmpty()) continue
                    episodeList.add(
                        SEpisode.create().apply {
                            name = "Épisode $key"
                            episode_number = key.toFloat()
                            scanlator = hosterLanguages(hosters)
                            url = pageUrl.pathWithQuery() + "#$SERIES_EPISODE_FRAGMENT$key"
                        },
                    )
                }
            }
        }

        if (episodeList.isEmpty()) {
            episodeList.add(
                SEpisode.create().apply {
                    name = if (iframeUrls(document).isEmpty()) "Épisode complet" else "Film / Épisode complet"
                    episode_number = 1F
                    url = pageUrl.pathWithQuery()
                },
            )
        }

        return episodeList.sortedBy { it.episode_number }
    }

    private fun filmDataElement(document: Document): Element? = document.selectFirst("#film-data")
        ?: document.selectFirst("div[data-newsid]:has(.f-player)")

    private fun seriesDataElement(document: Document): Element? = document.selectFirst("#serie-data")
        ?: document.selectFirst("div[data-newsid]:has(.player-serie)")

    private fun newsId(document: Document, pageUrl: HttpUrl, data: Element?): String? = sequenceOf(
        data?.attr("data-newsid"),
        pageUrl.queryParameter("newsid"),
        document.selectFirst("[data-newsid]")?.attr("data-newsid"),
        document.selectFirst("input[name=news_id]")?.attr("value"),
    ).filterNotNull().firstOrNull { it.toLongOrNull() != null }

    private fun hosterLanguages(hosters: List<Hoster>): String? {
        val hasVf = hosters.any { it.hosterName.startsWith("(VF)") }
        val hasVostfr = hosters.any { it.hosterName.startsWith("(VOSTFR)") }
        return when {
            hasVf && hasVostfr -> "VF & VOSTFR"
            hasVf -> "VF"
            hasVostfr -> "VOSTFR"
            else -> null
        }
    }

    private fun movieHosters(pageUrl: HttpUrl, newsId: String): List<Hoster> {
        val apiUrl = pageUrl.resolve("/engine/ajax/film_api.php")?.newBuilder()
            ?.addQueryParameter("id", newsId)
            ?.build() ?: return emptyList()
        val players = loadPlayerData(pageUrl, apiUrl)?.optJSONObject("players") ?: return emptyList()

        return buildList<Hoster> {
            for (key in players.keys()) {
                if (key == "premium") continue
                val player = players.optJSONObject(key) ?: continue
                val name = mapPlayerKeyToName(key)
                val vfUrl = sequenceOf("vff", "vf", "default", "vfq")
                    .mapNotNull { resolvePlayerUrl(pageUrl, player.opt(it) as? String) }
                    .firstOrNull()
                vfUrl?.let { add(Hoster(hosterUrl = it, hosterName = "(VF) $name")) }
                resolvePlayerUrl(pageUrl, player.opt("vostfr") as? String)?.let {
                    add(Hoster(hosterUrl = it, hosterName = "(VOSTFR) $name"))
                }
            }
        }.sortedByDescending { it.hosterName.startsWith("(VF)") }
    }

    private fun seriesPlayerData(pageUrl: HttpUrl, newsId: String): JSONObject? {
        val apiUrl = pageUrl.resolve("/ep-data.php")?.newBuilder()
            ?.addQueryParameter("id", newsId)
            ?.addQueryParameter("format", "js")
            ?.build() ?: return null
        return loadPlayerData(pageUrl, apiUrl)
    }

    private fun seriesHosters(pageUrl: HttpUrl, data: JSONObject, key: String): List<Hoster> = buildList {
        for (language in listOf("vf", "vostfr")) {
            val players = data.optJSONObject(language)?.optJSONObject(key) ?: continue
            for (player in players.keys()) {
                if (player == "premium") continue
                val url = resolvePlayerUrl(pageUrl, players.opt(player) as? String) ?: continue
                val name = mapPlayerKeyToName(player, url)
                add(Hoster(hosterUrl = url, hosterName = "(${language.uppercase()}) $name"))
            }
        }
    }

    private fun loadPlayerData(pageUrl: HttpUrl, apiUrl: HttpUrl): JSONObject? = try {
        val apiHeaders = headers.newBuilder().set("Referer", pageUrl.toString()).build()
        client.newCall(GET(apiUrl.toString(), apiHeaders)).execute().use { response ->
            if (response.isSuccessful) JSONObject(response.body.string()) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun resolvePlayerUrl(pageUrl: HttpUrl, value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.let { pageUrl.resolve(it)?.toString() }

    private fun HttpUrl.pathWithQuery(): String = encodedPath + (encodedQuery?.let { "?$it" } ?: "")

    private fun iframeUrls(document: Document): List<String> = document.select("iframe[src]")
        .filter { it.attr("src").isNotBlank() }
        .mapNotNull { it.absUrl("src").toHttpUrlOrNull()?.toString() }
        .distinct()

    // ============================ Video Links =============================

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val savedUrl = episode.url
        val origin = baseUrl.toHttpUrlOrNull()
        val pageUrl = when {
            savedUrl.startsWith("/") && !savedUrl.startsWith("//") -> origin?.resolve(savedUrl)
            '|' !in savedUrl && ',' !in savedUrl -> savedUrl.toHttpUrlOrNull()?.takeIf { it.host == origin?.host }
            else -> null
        }
        val hosters = if (pageUrl != null) {
            pageHosters(pageUrl, episode.name == MOVIE_EPISODE_NAME)
        } else {
            savedUrl.split(",").mapNotNull(::parseHoster)
        }

        val prefVoice = preferences.getString(PREF_VOICES_KEY, PREF_VOICES_DEFAULT) ?: PREF_VOICES_DEFAULT
        return when (prefVoice) {
            "vostfr" -> hosters.sortedByDescending { it.hosterName.startsWith("(VOSTFR)") }
            "vf" -> hosters.sortedByDescending { it.hosterName.startsWith("(VF)") }
            else -> hosters
        }
    }

    private fun pageHosters(url: HttpUrl, isMovie: Boolean): List<Hoster> {
        val episodeKey = url.fragment?.takeIf { it.startsWith(SERIES_EPISODE_FRAGMENT) }
            ?.removePrefix(SERIES_EPISODE_FRAGMENT)
            ?.takeIf { it.toIntOrNull() != null }
        val requestUrl = url.newBuilder().fragment(null).build()
        val page = try {
            client.newCall(GET(requestUrl.toString(), headers)).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                response.request.url to response.asJsoup()
            }
        } catch (_: Exception) {
            return emptyList()
        }

        val (pageUrl, document) = page
        if (episodeKey != null) {
            val newsId = newsId(document, pageUrl, seriesDataElement(document)) ?: return emptyList()
            val data = seriesPlayerData(pageUrl, newsId) ?: return emptyList()
            return seriesHosters(pageUrl, data, episodeKey)
        }

        val filmData = filmDataElement(document)
        if (filmData != null || isMovie) {
            val newsId = newsId(document, pageUrl, filmData)
            if (newsId != null) {
                val hosters = movieHosters(pageUrl, newsId)
                if (hosters.isNotEmpty()) return hosters
            }
        }
        return iframeUrls(document).mapNotNull(::parseHoster)
    }

    private fun parseHoster(entry: String): Hoster? {
        val parts = entry.split("|", limit = 2)
        val url = parts.last().trim()
        val playerUrl = (if (url.startsWith("//")) "https:$url" else url).toHttpUrlOrNull() ?: return null
        return Hoster(
            hosterUrl = playerUrl.toString(),
            hosterName = if (parts.size == 2) parts.first() else guessHosterName(playerUrl.toString()),
        )
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        return try {
            val resolvedUrl = resolveRedirectIfNeeded(hoster.hosterUrl)
            val resolvedHoster = Hoster(
                hosterUrl = resolvedUrl,
                hosterName = hoster.hosterName,
                internalData = hoster.internalData,
                lazy = hoster.lazy,
            )
            val hosterName = hoster.hosterName.removePrefix("(VF) ").removePrefix("(VOSTFR) ")
            val extractor = extractorList.firstOrNull { it.supportsUrl(resolvedUrl) }
                ?: extractorList.firstOrNull { it.supportsUrl(hoster.hosterUrl) }
                ?: extractorList.firstOrNull { it.name.equals(hosterName, ignoreCase = true) }
            extractor?.videosFromHoster(resolvedHoster)?.map {
                it.copy(preferred = isPreferred(hoster, it))
            } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    private fun mapPlayerKeyToName(key: String, url: String? = null): String {
        return when (key.lowercase()) {
            "vidzy" -> "Vidzy"
            "uqload" -> "Uqload"
            "voe" -> "VOE"
            "filmoon", "filemoon" -> "Filemoon"
            "dood", "doodstream" -> "Doodstream"
            "netu" -> if (url != null) guessHosterName(url) else "Doodstream"
            "streamwish" -> "StreamWish"
            "vidmoly" -> "VidMoly"
            "sibnet" -> "Sibnet"
            "sendvid" -> "Sendvid"
            else -> key.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    private fun guessHosterName(url: String): String {
        val lower = url.lowercase()
        return when {
            "vidzy" in lower -> "Vidzy"
            "uqload" in lower -> "Uqload"
            "voe" in lower || "osaka_go" in lower || "susanexpectcare" in lower -> "VOE"
            "filemoon" in lower || "grandline_go" in lower || "mxzhxco" in lower || "vidara" in lower || "giobeqw" in lower || "ogbnequ" in lower -> "Filemoon"
            "dood" in lower || "tokyo_go" in lower || "playmogo" in lower -> "Doodstream"
            "streamwish" in lower || "wishembed" in lower || "mwish" in lower || "strwish" in lower -> "StreamWish"
            "vidmoly" in lower -> "VidMoly"
            "sibnet" in lower -> "Sibnet"
            "sendvid" in lower -> "Sendvid"
            else -> extractorList.firstOrNull { it.supportsUrl(url) }?.name ?: "Lecteur"
        }
    }

    private fun resolveRedirectIfNeeded(url: String): String {
        if (!url.contains("kokoflix.lol") && !url.contains("trakx.lol")) {
            return url
        }
        return try {
            client.newCall(GET(url, headers)).execute().use { it.request.url.toString() }
        } catch (_: Exception) {
            url
        }
    }

    // ============================== Filters ===============================

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        AnimeFilter.Header("La recherche par mot-clé ignore les filtres ci-dessous"),
        CategoryFilter(),
        GenreFilter(),
    )

    private class CategoryFilter : UriPartFilter(
        "Catégorie",
        arrayOf(
            Pair("Tous", ""),
            Pair("Films", "/films"),
            Pair("Séries", "/series"),
            Pair("Films VF", "/films-vf"),
            Pair("Films VOSTFR", "/films-vostfr"),
            Pair("Séries VF", "/series-vf"),
            Pair("Séries VOSTFR", "/series-vostfr"),
        ),
    )

    private class GenreFilter : UriPartFilter(
        "Genre",
        arrayOf(
            Pair("Tous", ""),
            Pair("Action", "/genre/action"),
            Pair("Animation", "/genre/animation"),
            Pair("Arts Martiaux", "/genre/arts-martiaux"),
            Pair("Aventure", "/genre/aventure"),
            Pair("Biopic", "/genre/biopic"),
            Pair("Comédie", "/genre/comedie"),
            Pair("Comédie dramatique", "/genre/comedie-dramatique"),
            Pair("Comédie musicale", "/genre/comedie-musicale"),
            Pair("Documentaire", "/genre/documentaire"),
            Pair("Drame", "/genre/drame"),
            Pair("Epouvante-horreur", "/genre/epouvante-horreur"),
            Pair("Espionnage", "/genre/espionnage"),
            Pair("Famille", "/genre/famille"),
            Pair("Fantastique", "/genre/fantastique"),
            Pair("Guerre", "/genre/guerre"),
            Pair("Historique", "/genre/historique"),
            Pair("Judiciaire", "/genre/judiciaire"),
            Pair("Médical", "/genre/medical"),
            Pair("Musical", "/genre/musical"),
            Pair("Policier", "/genre/policier"),
            Pair("Romance", "/genre/romance"),
            Pair("Science-Fiction", "/genre/science-fiction"),
            Pair("Thriller", "/genre/thriller"),
            Pair("Western", "/genre/western"),
        ),
    )

    private open class UriPartFilter(displayName: String, val vals: Array<Pair<String, String>>) :
        AnimeFilter.Select<String>(displayName, vals.map { it.first }.toTypedArray()) {
        fun toUriPart() = vals[state].second
    }

    // ============================= Preferences =============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        super.setupPreferenceScreen(screen)

        ListPreference(screen.context).apply {
            key = PREF_VOICES_KEY
            title = "Préférence de langue (VF par défaut)"
            entries = arrayOf("VF uniquement", "VF et VOSTFR", "VOSTFR uniquement")
            entryValues = arrayOf("vf", "both", "vostfr")
            setDefaultValue(PREF_VOICES_DEFAULT)
            summary = "%s"

            setOnPreferenceChangeListener { _, newValue ->
                val selected = newValue as String
                val index = findIndexOfValue(selected)
                val entry = entryValues[index] as String
                preferences.edit().putString(key, entry).commit()
            }
        }.also(screen::addPreference)
    }

    companion object {
        private const val DEFAULT_DOMAIN = "https://french-stream.net"
        private const val MOVIE_EPISODE_NAME = "Film complet"
        private const val SERIES_EPISODE_FRAGMENT = "episode="
        private const val PREF_VOICES_KEY = "preferred_voices"
        private const val PREF_VOICES_DEFAULT = "vf"
    }
}
