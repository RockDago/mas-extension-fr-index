package eu.kanade.tachiyomi.lib.vidzyextractor

import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.lib.playlistutils.PlaylistUtils
import eu.kanade.tachiyomi.network.GET
import extensionsfr.utils.Extractor
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

class VidzyExtractor(private val client: OkHttpClient) : Extractor() {

    override val name = "Vidzy"

    override val supportedUrls = listOf(
        "vidzy.org",
        "vidzy.cc",
        "vidzy.live",
        "vidzy.lol",
        "vidzy.pro",
    )

    private val playlistUtils by lazy { PlaylistUtils(client) }

    private val m3u8SrcRegex = Regex("""sources:\s*\[\{\s*src:\s*["']([^"']+\.m3u8[^"']*)["']""")
    private val m3u8FileRegex = Regex("""(?:sources|file):\s*(?:\[\{\s*)?(?:file|src):\s*["']([^"']+\.m3u8[^"']*)["']""")
    private val jsSrcVarRegex = Regex("""\bSRC\s*=\s*["']([^"']+\.m3u8[^"']*)["']""")
    private val fallbackRegex = Regex("""["'](https?:\\?/\\?/[^"']+\.urlset\\?/master\.m3u8[^"']*)["']""")

    override fun videosFromHoster(hoster: Hoster): List<Video> {
        return videosFromUrl(hoster.hosterUrl, hoster.hosterName)
    }

    fun videosFromUrl(url: String, prefix: String = "Vidzy"): List<Video> {
        return try {
            val headers = Headers.Builder()
                .set("Referer", url)
                .set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .build()
            val response = client.newCall(GET(url, headers)).execute()
            val body = response.body.string()

            val rawMasterUrl = m3u8SrcRegex.find(body)?.groupValues?.get(1)
                ?: m3u8FileRegex.find(body)?.groupValues?.get(1)
                ?: jsSrcVarRegex.find(body)?.groupValues?.get(1)
                ?: fallbackRegex.find(body)?.groupValues?.get(1)
                ?: return emptyList()

            val masterUrl = rawMasterUrl.replace("""\/""", "/")
            val masterQuery = masterUrl.toHttpUrlOrNull()?.let { httpUrl ->
                val tok = httpUrl.queryParameter("s")
                val exp = httpUrl.queryParameter("e")
                if (!tok.isNullOrBlank() && !exp.isNullOrBlank()) "s=$tok&e=$exp" else null
            }

            fun signUrl(u: String): String {
                if (masterQuery == null || !u.contains("/hls/") || u.contains("s=")) return u
                return u + (if ("?" in u) "&" else "?") + masterQuery
            }

            val videos = playlistUtils.extractFromHls(
                masterUrl,
                referer = "https://vidzy.org/",
                videoNameGen = { "$prefix - $it" },
            )

            if (masterQuery == null) {
                videos
            } else {
                videos.map { video ->
                    video.copy(
                        videoUrl = signUrl(video.videoUrl),
                        subtitleTracks = video.subtitleTracks.map { Track(signUrl(it.url), it.lang) },
                        audioTracks = video.audioTracks.map { Track(signUrl(it.url), it.lang) },
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
