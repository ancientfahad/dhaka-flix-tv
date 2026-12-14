package com.dhakaflix.tv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class CategoryTab(val id: String, val name: String, val url: String)
data class SubtitleFile(val name: String, val url: String)

data class MediaEntry(
    val url: String,
    val rawName: String,
    val title: String,
    val searchTitle: String,
    val year: String? = null,
    val resolution: String? = null,
    val episodeTag: String? = null,
    val dualAudio: Boolean = false,
    val isVideo: Boolean = false,
    val isNav: Boolean = false,
    val categoryName: String? = null,
    val posterUrl: String? = null,
    val resumePositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val addedEpochMs: Long = 0L
)

data class CuratedShelf(
    val id: String,
    val title: String,
    val isTopTen: Boolean = false,
    val items: List<MediaEntry>
)

data class DirectoryResult(
    val currentUrl: String,
    val folders: List<MediaEntry>,
    val videos: List<MediaEntry>,
    val subtitles: List<SubtitleFile>,
    val localPoster: String?
)

class DhakaFlixRepository(context: Context) {

    private val prefs = context.getSharedPreferences("dhaka_flix_tv_prefs", Context.MODE_PRIVATE)

    val categories = listOf(
        CategoryTab("home", "Home", "http://172.16.50.4/"),
        CategoryTab("eng", "English", "http://172.16.50.7/DHAKA-FLIX-7/English%20Movies/"),
        CategoryTab("eng1080", "English 1080p", "http://172.16.50.14/DHAKA-FLIX-14/English%20Movies%20%281080p%29/"),
        CategoryTab("imdb250", "IMDB Top 250", "http://172.16.50.14/DHAKA-FLIX-14/IMDb%20Top-250%20Movies/"),
        CategoryTab("hindi", "Hindi", "http://172.16.50.14/DHAKA-FLIX-14/Hindi%20Movies/"),
        CategoryTab("south_dub", "South Dubbed", "http://172.16.50.14/DHAKA-FLIX-14/SOUTH%20INDIAN%20MOVIES/Hindi%20Dubbed/"),
        CategoryTab("south", "South", "http://172.16.50.14/DHAKA-FLIX-14/SOUTH%20INDIAN%20MOVIES/South%20Movies/"),
        CategoryTab("foreign", "Foreign", "http://172.16.50.7/DHAKA-FLIX-7/Foreign%20Language%20Movies/"),
        CategoryTab("kolkata", "Kolkata Bangla", "http://172.16.50.7/DHAKA-FLIX-7/Kolkata%20Bangla%20Movies/"),
        CategoryTab("satyajit", "Satyajit Ray Films", "http://172.16.50.7/DHAKA-FLIX-7/Kolkata%20Bangla%20Movies/Satyajit%20Ray%20Films/"),
        CategoryTab("series", "TV Series", "http://172.16.50.12/DHAKA-FLIX-12/TV-WEB-Series/"),
        CategoryTab("korean", "Korean", "http://172.16.50.14/DHAKA-FLIX-14/KOREAN%20TV%20%26%20WEB%20Series/"),
        CategoryTab("cartoon", "Cartoon", "http://172.16.50.10/DHAKA-FLIX-10/Anime%20%26%20Cartoon%20TV%20Series/"),
        CategoryTab("anim", "Animation", "http://172.16.50.14/DHAKA-FLIX-14/Animation%20Movies/"),
        CategoryTab("anim1080", "Animation 1080p", "http://172.16.50.14/DHAKA-FLIX-14/Animation%20Movies%20%281080p%29/"),
        CategoryTab("doc", "Documentary", "http://172.16.50.10/DHAKA-FLIX-10/Documentary/"),
        CategoryTab("awards", "Awards & TV Shows", "http://172.16.50.10/DHAKA-FLIX-10/Awards%20%26%20TV%20Shows/")
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val videoExts = setOf("mkv", "mp4", "webm", "avi", "mov", "m4v")
    private val subExts = setOf("srt", "vtt", "ass", "ssa")
    private val imgExts = setOf("jpg", "jpeg", "png", "webp")

    private val dirCache = ConcurrentHashMap<String, Pair<Long, DirectoryResult>>()
    private val posterMemCache = ConcurrentHashMap<String, String>()
    private val searchIndex = ConcurrentHashMap<String, MediaEntry>()

    @Volatile
    var isIndexingSearch = false
        private set

    private fun isAllowedHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        return host.matches(Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.\\d{1,3}\\.\\d{1,3}$")) ||
            host.matches(Regex("^10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$")) ||
            host.matches(Regex("^192\\.168\\.\\d{1,3}\\.\\d{1,3}$"))
    }

    private fun encodePathSegmentSafe(segment: String): String {
        val decoded = runCatching { URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment)
        return URLEncoder.encode(decoded, "UTF-8")
            .replace("+", "%20")
            .replace("%28", "(")
            .replace("%29", ")")
            .replace("%26", "&")
            .replace("%2D", "-")
            .replace("%5F", "_")
            .replace("%2E", ".")
    }

    private fun sanitizeUrl(raw: String): String {
        val trimmed = raw.trim().replace(" ", "%20")
        val initialUri = URI(trimmed)
        require(initialUri.scheme == "http" && isAllowedHost(initialUri.host)) {
            "Blocked URL outside local ISP network: ${initialUri.host}"
        }
        val rawPath = initialUri.rawPath ?: "/"
        val endsWithSlash = rawPath.endsWith("/")
        val segments = rawPath.split("/").filter { it.isNotEmpty() }
        val rebuiltPath = buildString {
            append("/")
            if (segments.isNotEmpty()) {
                append(segments.joinToString("/") { encodePathSegmentSafe(it) })
                if (endsWithSlash) append("/")
            }
        }
        val portPart = if (initialUri.port != -1) ":${initialUri.port}" else ""
        return "http://${initialUri.host}$portPart$rebuiltPath"
    }

    private fun isNavFolder(rawName: String, cleanTitle: String): Boolean {
        val s = rawName.trim()
        if (s.matches(Regex("^\\(?\\d{4}(\\s*[-–&]\\s*\\d{4})?\\)?(\\s*1080p.*|\\s*&.*)?$", RegexOption.IGNORE_CASE))) return true
        if (s.matches(Regex("^(19|20)\\d{2}\\s*(&|to|-)\\s*before.*", RegexOption.IGNORE_CASE))) return true
        if (s.matches(Regex("^[A-Z0-9]\\s*[-–]\\s*[A-Z0-9]$", RegexOption.IGNORE_CASE)) || s.matches(Regex("^[A-Z]$", RegexOption.IGNORE_CASE))) return true
        if (cleanTitle.matches(Regex("^(season|series|part|vol|volume|disc)\\s*\\d+$", RegexOption.IGNORE_CASE))) return true
        if (s.matches(Regex("^(subs?|subtitles?)$", RegexOption.IGNORE_CASE))) return true
        if (s.matches(Regex("^(movies?|english|hindi|bangla|tamil|telugu|south|korean|anime|animation|dubbed|dual audio|tv|web|1080p|720p|4k|dhaka-flix).*", RegexOption.IGNORE_CASE)) &&
            !s.contains(Regex("\\(\\d{4}\\)"))
        ) return true
        return false
    }

    private fun parseMeta(segment: String, url: String, isVideo: Boolean, categoryLabel: String? = null): MediaEntry {
        val decoded = runCatching { URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment).trimEnd('/')
        val noExt = decoded.replace(Regex("\\.(mkv|mp4|avi|webm|mov|m4v)$", RegexOption.IGNORE_CASE), "")

        val epMatch = Regex("\\b(S\\d{1,2}\\s*E\\d{1,3}|E\\d{1,3}|Episode\\s*\\d{1,3})\\b", RegexOption.IGNORE_CASE).find(noExt)
        val epTag = epMatch?.value?.uppercase()?.replace("\\s+".toRegex(), "")

        val yearMatch = Regex("\\((\\d{4})\\)|\\b(19\\d{2}|20\\d{2})\\b").find(noExt)
        val year = yearMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

        val resMatch = Regex("\\b(2160p|4K|1080p|720p|480p)\\b", RegexOption.IGNORE_CASE).find(noExt)
        val resolution = resMatch?.value?.uppercase()

        val dualAudio = noExt.contains(Regex("dual\\s*audio", RegexOption.IGNORE_CASE))

        var searchTitle = noExt
            .replace(Regex("[\\(\\[]?(19\\d{2}|20\\d{2})[\\)\\]]?.*$"), "")
            .replace(Regex("\\b(S\\d{1,2}\\s*E\\d{1,3}|Season\\s*\\d+|Complete\\s*Series)\\b.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(2160p|1080p|720p|480p|WEB-DL|WEBRip|BluRay|BRRip|HDRip|NF|AMZN|DSNP|x264|x265|HEVC|AAC|DD5)\\b.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[.*?\\]"), " ")
            .replace(Regex("[._]"), " ")
            .replace(Regex("\\s*-\\s*$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (searchTitle.isBlank()) searchTitle = noExt.replace(Regex("[._]"), " ").trim()

        val displayTitle = if (epTag != null && !searchTitle.uppercase().contains(epTag)) {
            "$epTag • $searchTitle"
        } else searchTitle

        val nav = !isVideo && isNavFolder(decoded, searchTitle)

        return MediaEntry(
            url = url,
            rawName = decoded,
            title = displayTitle,
            searchTitle = searchTitle,
            year = year,
            resolution = resolution,
            episodeTag = epTag,
            dualAudio = dualAudio,
            isVideo = isVideo,
            isNav = nav,
            categoryName = categoryLabel
        )
    }

    suspend fun browseDirectory(rawUrl: String, categoryLabel: String? = null): DirectoryResult = withContext(Dispatchers.IO) {
        val safeTarget = sanitizeUrl(if (rawUrl.endsWith("/")) rawUrl else "$rawUrl/")
        val cached = dirCache[safeTarget]
        if (cached != null && System.currentTimeMillis() - cached.first < 180_000L) {
            return@withContext cached.second
        }

        val req = Request.Builder()
            .url(safeTarget)
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
            .header("Connection", "close")
            .build()

        val html = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("HTTP ${resp.code} from ISP server")
            resp.body?.string().orEmpty()
        }

        val baseUri = URI(safeTarget)
        val decodedBasePath = URLDecoder.decode(baseUri.rawPath, "UTF-8")
        val isPortalHost = baseUri.host == "172.16.50.4"

        val doc = Jsoup.parse(html, safeTarget)
        val seen = HashSet<String>()
        val folders = mutableListOf<MediaEntry>()
        val videos = mutableListOf<MediaEntry>()
        val subs = mutableListOf<SubtitleFile>()
        val images = mutableListOf<String>()

        for (a in doc.select("a[href]")) {
            val href = a.attr("href").trim()
            if (href.isEmpty() || href.startsWith("?") || href.startsWith("#") || href.startsWith("javascript:") || href.startsWith("mailto:")) continue

            val resolved = runCatching { baseUri.resolve(href.replace(" ", "%20")) }.getOrNull() ?: continue
            if (resolved.scheme != "http" || !isAllowedHost(resolved.host)) continue
            if (resolved.rawPath.contains("/_h5ai/")) continue

            if (isPortalHost) {
                val cleanHref = sanitizeUrl(URI(resolved.scheme, resolved.authority, resolved.rawPath, null, null).toASCIIString())
                val folderHref = if (cleanHref.endsWith("/")) cleanHref else "$cleanHref/"
                if (folderHref == safeTarget || folderHref.matches(Regex(".*\\.(css|js|ico|svg|gif|png|jpe?g|webp|php|html?)/?$", RegexOption.IGNORE_CASE))) continue
                if (!seen.add(folderHref)) continue

                val label = a.text().trim().ifEmpty {
                    URLDecoder.decode(resolved.rawPath, "UTF-8").trim('/').substringAfterLast('/').ifEmpty { resolved.host }
                }
                folders.add(
                    MediaEntry(
                        url = folderHref,
                        rawName = label,
                        title = label,
                        searchTitle = label,
                        resolution = if (label.contains("1080p", true)) "1080P" else null,
                        isVideo = false,
                        isNav = true
                    )
                )
                continue
            }

            if (resolved.host != baseUri.host || resolved.rawQuery != null) continue
            val decodedPath = URLDecoder.decode(resolved.rawPath, "UTF-8")
            if (!decodedPath.startsWith(decodedBasePath)) continue

            val remainder = decodedPath.removePrefix(decodedBasePath)
            if (remainder.isEmpty()) continue
            val isFolder = remainder.endsWith("/")
            val cleanSeg = if (isFolder) remainder.dropLast(1) else remainder
            if (cleanSeg.isEmpty() || cleanSeg.contains("/")) continue

            val finalHref = sanitizeUrl(resolved.toASCIIString())
            if (!seen.add(finalHref)) continue

            if (isFolder) {
                val entry = parseMeta(cleanSeg, if (finalHref.endsWith("/")) finalHref else "$finalHref/", false, categoryLabel)
                folders.add(entry)
                if (!entry.isNav) searchIndex.putIfAbsent(entry.url, entry)
            } else {
                val ext = cleanSeg.substringAfterLast('.', "").lowercase()
                when {
                    ext in videoExts -> {
                        val entry = parseMeta(cleanSeg, finalHref, true, categoryLabel)
                        videos.add(entry)
                        searchIndex.putIfAbsent(entry.url, entry)
                    }
                    ext in subExts -> subs.add(SubtitleFile(cleanSeg, finalHref))
                    ext in imgExts -> images.add(finalHref)
                }
            }
        }

        videos.sortWith(compareBy { it.rawName.lowercase() })

        val res = DirectoryResult(
            currentUrl = safeTarget,
            folders = folders,
            videos = videos,
            subtitles = subs,
            localPoster = images.firstOrNull()
        )
        dirCache[safeTarget] = System.currentTimeMillis() to res
        res
    }

    suspend fun discoverSubtitlesForVideo(videoUrl: String): List<SubtitleFile> = withContext(Dispatchers.IO) {
        runCatching {
            val parentUrl = videoUrl.substringBeforeLast('/') + "/"
            val dir = browseDirectory(parentUrl)
            val all = dir.subtitles.toMutableList()
            val subFolders = dir.folders.filter { it.rawName.trim().matches(Regex("^(subs?|subtitles?)$", RegexOption.IGNORE_CASE)) }
            for (sf in subFolders.take(2)) {
                runCatching {
                    val subDir = browseDirectory(sf.url)
                    all.addAll(subDir.subtitles.map { SubtitleFile("${sf.rawName}/${it.name}", it.url) })
                }
            }
            all.distinctBy { it.url }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchPosterUrl(searchTitle: String, year: String?): String? = withContext(Dispatchers.IO) {
        val clean = searchTitle.replace(Regex("[-:]"), " ").replace(Regex("\\s+"), " ").trim().take(55)
        if (clean.length < 2) return@withContext null

        val key = "poster_${clean.lowercase()}_${year.orEmpty()}"
        posterMemCache[key]?.let { return@withContext it.ifEmpty { null } }
        prefs.getString(key, null)?.let { cached ->
            posterMemCache[key] = cached
            return@withContext cached.ifEmpty { null }
        }

        suspend fun queryImdb(q: String): String? {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val req = Request.Builder()
                .url("https://v3.sg.media-imdb.com/suggestion/x/$encoded.json")
                .header("User-Agent", "Mozilla/5.0")
                .build()
            return runCatching {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return null
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val arr = root.optJSONArray("d") ?: return null
                    var fallbackPoster: String? = null
                    val targetYear = year?.toIntOrNull()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        if (!obj.optString("id").startsWith("tt")) continue
                        val img = obj.optJSONObject("i")?.optString("imageUrl") ?: continue
                        val resized = img.replace(Regex("\\._V1_.*?\\.(jpg|png|webp)$", RegexOption.IGNORE_CASE), "._V1_UX420_.$1")
                        if (fallbackPoster == null) fallbackPoster = resized
                        val itemYear = obj.optInt("y", 0)
                        if (targetYear != null && itemYear > 0 && kotlin.math.abs(itemYear - targetYear) <= 1) {
                            return resized
                        }
                    }
                    fallbackPoster
                }
            }.getOrNull()
        }

        val found = (if (!year.isNullOrBlank()) queryImdb("$clean $year") else null)
            ?: if (year.isNullOrBlank()) queryImdb(clean) else null
        if (!found.isNullOrEmpty()) {
            posterMemCache[key] = found
            prefs.edit().putString(key, found).apply()
        }
        found
    }

    suspend fun searchGlobal(query: String): List<MediaEntry> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@withContext emptyList()

        if (!isIndexingSearch && searchIndex.size < 30) {
            isIndexingSearch = true
            try {
                for (cat in categories.filter { it.id != "home" }) {
                    delay(300)
                    val top = runCatching { browseDirectory(cat.url, cat.name) }.getOrNull() ?: continue
                    val yearDirs = top.folders.filter { it.isNav }.sortedByDescending { it.rawName }.take(8)
                    for (yd in yearDirs) {
                        delay(350)
                        runCatching { browseDirectory(yd.url, cat.name) }
                    }
                }
            } finally {
                isIndexingSearch = false
            }
        }

        val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        searchIndex.values.filter { item ->
            val hay = "${item.title} ${item.rawName} ${item.year.orEmpty()} ${item.categoryName.orEmpty()}".lowercase()
            tokens.all { hay.contains(it) }
        }.take(80)
    }

    fun getHistory(): List<MediaEntry> = decodeEntries(prefs.getString("watch_history_json", "[]") ?: "[]")

    fun saveProgress(entry: MediaEntry, positionMs: Long, durationMs: Long) {
        if (positionMs < 5_000L) return
        val current = getHistory().toMutableList()
        current.removeAll { it.url == entry.url }

        if (durationMs <= 60_000L || positionMs.toDouble() / durationMs.toDouble() < 0.95) {
            current.add(0, entry.copy(isVideo = true, resumePositionMs = positionMs, durationMs = durationMs))
        }
        prefs.edit().putString("watch_history_json", encodeEntries(current.take(25))).apply()
    }

    fun clearHistory() {
        prefs.edit().putString("watch_history_json", "[]").apply()
    }

    fun getWatchlist(): List<MediaEntry> = decodeEntries(prefs.getString("watchlist_json", "[]") ?: "[]")

    fun toggleWatchlist(entry: MediaEntry): Boolean {
        val current = getWatchlist().toMutableList()
        val idx = current.indexOfFirst { it.url == entry.url }
        val added = if (idx >= 0) {
            current.removeAt(idx)
            false
        } else {
            current.add(0, entry)
            true
        }
        prefs.edit().putString("watchlist_json", encodeEntries(current)).apply()
        return added
    }

    private fun encodeEntries(list: List<MediaEntry>): String {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject().apply {
                    put("url", e.url)
                    put("rawName", e.rawName)
                    put("title", e.title)
                    put("searchTitle", e.searchTitle)
                    put("year", e.year ?: "")
                    put("resolution", e.resolution ?: "")
                    put("episodeTag", e.episodeTag ?: "")
                    put("dualAudio", e.dualAudio)
                    put("isVideo", e.isVideo)
                    put("posterUrl", e.posterUrl ?: "")
                    put("resumePositionMs", e.resumePositionMs)
                    put("durationMs", e.durationMs)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeEntries(json: String): List<MediaEntry> = runCatching {
        val arr = JSONArray(json)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            MediaEntry(
                url = o.getString("url"),
                rawName = o.optString("rawName"),
                title = o.optString("title"),
                searchTitle = o.optString("searchTitle"),
                year = o.optString("year").ifEmpty { null },
                resolution = o.optString("resolution").ifEmpty { null },
                episodeTag = o.optString("episodeTag").ifEmpty { null },
                dualAudio = o.optBoolean("dualAudio"),
                isVideo = o.optBoolean("isVideo", true),
                posterUrl = o.optString("posterUrl").ifEmpty { null },
                resumePositionMs = o.optLong("resumePositionMs", 0L),
                durationMs = o.optLong("durationMs", 0L)
            )
        }
    }.getOrDefault(emptyList())

    suspend fun loadCuratedHomeShelves(): List<CuratedShelf> = withContext(Dispatchers.IO) {
        val collected = mutableListOf<MediaEntry>()
        val seenUrls = HashSet<String>()

        fun addEntries(entries: List<MediaEntry>, tag: String) {
            for (e in entries) {
                if (e.isNav) continue
                if (seenUrls.add(e.url)) {
                    collected.add(e.copy(categoryName = e.categoryName ?: tag))
                }
            }
        }

        // Sample recent/popular folders across key movie & series libraries
        val sources = listOf(
            "English" to "http://172.16.50.7/DHAKA-FLIX-7/English%20Movies/",
            "English 1080p" to "http://172.16.50.14/DHAKA-FLIX-14/English%20Movies%20%281080p%29/",
            "IMDB Top 250" to "http://172.16.50.14/DHAKA-FLIX-14/IMDb%20Top-250%20Movies/",
            "Hindi" to "http://172.16.50.14/DHAKA-FLIX-14/Hindi%20Movies/",
            "South Dubbed" to "http://172.16.50.14/DHAKA-FLIX-14/SOUTH%20INDIAN%20MOVIES/Hindi%20Dubbed/",
            "TV Series" to "http://172.16.50.12/DHAKA-FLIX-12/TV-WEB-Series/"
        )

        val hindiPool = mutableListOf<MediaEntry>()
        val hollywoodPool = mutableListOf<MediaEntry>()
        val top250Pool = mutableListOf<MediaEntry>()

        for ((label, baseUrl) in sources) {
            runCatching {
                val top = browseDirectory(baseUrl, label)
                addEntries(top.videos, label)

                if (label == "IMDB Top 250") {
                    top250Pool.addAll(top.folders.filter { !it.isNav }.take(12))
                    addEntries(top250Pool, label)
                }

                // Dive into newest year/sub-folders first for "Recently Added" & shelf variety
                val subFolders = top.folders
                    .filter { !it.isNav || it.rawName.contains(Regex("2026|2025|2024|2023|Trending|Popular|Latest", RegexOption.IGNORE_CASE)) }
                    .sortedByDescending { it.rawName }
                    .take(3)

                for (sf in subFolders) {
                    runCatching {
                        val nested = browseDirectory(sf.url, label)
                        val candidates = (nested.folders.filter { !it.isNav } + nested.videos).take(10)
                        addEntries(candidates, label)
                        when {
                            label.contains("Hindi", true) || label.contains("South", true) -> hindiPool.addAll(candidates)
                            label.contains("English", true) -> hollywoodPool.addAll(candidates)
                        }
                    }
                }
            }
        }

        val recentlyAdded = collected
            .sortedWith(
                compareByDescending<MediaEntry> { it.year?.toIntOrNull() ?: 0 }
                    .thenByDescending { it.rawName.lowercase() }
            )
            .take(18)

        val trendingTop10 = (if (top250Pool.isNotEmpty()) top250Pool else recentlyAdded)
            .distinctBy { it.url }
            .take(10)

        fun matchGenre(keywords: List<String>, fallbackPool: List<MediaEntry>): List<MediaEntry> {
            val matched = collected.filter { item ->
                val hay = "${item.title} ${item.rawName}".lowercase()
                keywords.any { kw -> hay.contains(kw) }
            }.distinctBy { it.url }
            return if (matched.size >= 4) matched.take(16)
            else (matched + fallbackPool.filterNot { f -> matched.any { it.url == f.url } }).distinctBy { it.url }.take(14)
        }

        val shelves = mutableListOf<CuratedShelf>()
        if (trendingTop10.isNotEmpty()) {
            shelves.add(CuratedShelf("trending", "Top 10 Trending", isTopTen = true, items = trendingTop10))
        }
        if (recentlyAdded.isNotEmpty()) {
            shelves.add(CuratedShelf("recent", "Recently Added", items = recentlyAdded))
        }
        if (hollywoodPool.isNotEmpty()) {
            shelves.add(CuratedShelf("hollywood", "Hollywood Spotlight", items = hollywoodPool.distinctBy { it.url }.take(16)))
        }
        if (hindiPool.isNotEmpty()) {
            shelves.add(CuratedShelf("bollywood", "Bollywood & Indian Cinema", items = hindiPool.distinctBy { it.url }.take(16)))
        }
        shelves.add(
            CuratedShelf(
                "action",
                "Action & Adrenaline",
                items = matchGenre(listOf("action", "war", "mission", "john wick", "fast", "avengers", "fight", "raid", "commando", "kgf", "salaar", "jawan", "pathaan"), hollywoodPool + hindiPool)
            )
        )
        shelves.add(
            CuratedShelf(
                "horror",
                "Horror & Supernatural",
                items = matchGenre(listOf("horror", "conjuring", "evil", "ghost", "demon", "haunted", "nun", "scream", "alien", "zombie", "stree", "bhool"), recentlyAdded)
            )
        )
        shelves.add(
            CuratedShelf(
                "comedy",
                "Comedy Picks",
                items = matchGenre(listOf("comedy", "funny", "laugh", "hangover", "deadpool", "hera pheri", "golmaal", "housefull"), recentlyAdded)
            )
        )
        shelves.add(
            CuratedShelf(
                "thriller",
                "Crime & Thriller",
                items = matchGenre(listOf("thriller", "crime", "mystery", "dark", "batman", "joker", "sherlock", "vikram", "drishyam", "animal"), recentlyAdded)
            )
        )

        shelves.filter { it.items.isNotEmpty() }
    }

    private fun parseRowTimestampMs(rowText: String): Long {
        // Match yyyy-MM-dd HH:mm or dd-MMM-yyyy HH:mm in Apache/Nginx autoindex listings
        val isoMatch = Regex("(\\d{4}-\\d{2}-\\d{2})[T\\s]+(\\d{2}:\\d{2})").find(rowText)
        if (isoMatch != null) {
            runCatching {
                val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                return fmt.parse("${isoMatch.groupValues[1]} ${isoMatch.groupValues[2]}")?.time ?: 0L
            }
        }
        val dmyMatch = Regex("(\\d{2}-[A-Za-z]{3}-\\d{4})\\s+(\\d{2}:\\d{2})").find(rowText)
        if (dmyMatch != null) {
            runCatching {
                val fmt = java.text.SimpleDateFormat("dd-MMM-yyyy HH:mm", java.util.Locale.US)
                return fmt.parse("${dmyMatch.groupValues[1]} ${dmyMatch.groupValues[2]}")?.time ?: 0L
            }
        }
        return 0L
    }

    suspend fun loadDynamicHomeShelves(): Pair<MediaEntry?, List<CuratedShelf>> = withContext(Dispatchers.IO) {
        val daySeed = java.time.LocalDate.now().toEpochDay()
        val rng = java.util.Random(daySeed)

        val collected = mutableListOf<MediaEntry>()
        val seenUrls = HashSet<String>()

        fun addAll(entries: List<MediaEntry>, tag: String) {
            for (e in entries) {
                if (e.isNav) continue
                if (seenUrls.add(e.url)) {
                    collected.add(e.copy(categoryName = e.categoryName ?: tag))
                }
            }
        }

        val sources = listOf(
            "English" to "http://172.16.50.7/DHAKA-FLIX-7/English%20Movies/",
            "English 1080p" to "http://172.16.50.14/DHAKA-FLIX-14/English%20Movies%20%281080p%29/",
            "Hindi" to "http://172.16.50.14/DHAKA-FLIX-14/Hindi%20Movies/",
            "South Dubbed" to "http://172.16.50.14/DHAKA-FLIX-14/SOUTH%20INDIAN%20MOVIES/Hindi%20Dubbed/",
            "TV Series" to "http://172.16.50.12/DHAKA-FLIX-12/TV-WEB-Series/",
            "Korean" to "http://172.16.50.14/DHAKA-FLIX-14/KOREAN%20TV%20%26%20WEB%20Series/",
            "Animation" to "http://172.16.50.14/DHAKA-FLIX-14/Animation%20Movies/"
        )

        val hollywood2026 = mutableListOf<MediaEntry>()
        val bollywood2026 = mutableListOf<MediaEntry>()
        val allMoviesPool = mutableListOf<MediaEntry>()
        val allSeriesPool = mutableListOf<MediaEntry>()

        for ((label, baseUrl) in sources) {
            runCatching {
                val top = browseDirectory(baseUrl, label)
                addAll(top.videos, label)

                val candidateFolders = top.folders.filter { !it.isNav }.toMutableList()
                if (candidateFolders.isNotEmpty()) {
                    // Rotate folder picks daily while prioritizing current/recent years & timestamps
                    val prioritized = candidateFolders.sortedWith(
                        compareByDescending<MediaEntry> { it.addedEpochMs }
                            .thenByDescending { it.year?.toIntOrNull() ?: 0 }
                    )
                    val head = prioritized.take(4)
                    val tail = prioritized.drop(4).shuffled(rng).take(3)
                    for (sub in (head + tail).distinctBy { it.url }) {
                        runCatching {
                            val nested = browseDirectory(sub.url, label)
                            val entries = (nested.folders.filter { !it.isNav } + nested.videos)
                                .map { it.copy(categoryName = label) }
                            addAll(entries, label)
                            if (label == "TV Series" || label == "Korean") {
                                allSeriesPool.addAll(entries)
                            } else {
                                allMoviesPool.addAll(entries)
                            }
                            for (item in entries) {
                                val yr = item.year?.toIntOrNull()
                                if (label.startsWith("English") && yr == 2026) {
                                    hollywood2026.add(item)
                                }
                                if ((label == "Hindi" || label == "South Dubbed") && yr == 2026) {
                                    bollywood2026.add(item)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Dynamic Featured Movie from server entries (rotates daily across current/recent titles)
        val featuredPool = (hollywood2026 + bollywood2026 + allMoviesPool.filter { (it.year?.toIntOrNull() ?: 0) >= 2025 })
            .distinctBy { it.url }
        val featured = if (featuredPool.isNotEmpty()) {
            featuredPool[(daySeed % featuredPool.size).toInt()]
        } else {
            collected.firstOrNull()
        }

        // Actual Recently Added ordered by server timestamp first, then release year
        val recentlyAdded = collected
            .sortedWith(
                compareByDescending<MediaEntry> { it.addedEpochMs }
                    .thenByDescending { it.year?.toIntOrNull() ?: 0 }
            )
            .take(18)

        // Global / 2026 Trending rankings blended with live catalog matches
        val globalTrendingTitles = listOf(
            "spider man brand new day",
            "the odyssey",
            "toy story 5",
            "michael",
            "super mario galaxy",
            "devil wears prada 2",
            "project hail mary",
            "hunger games sunrise",
            "minions monsters",
            "dune part three",
            "avengers doomsday",
            "jurassic",
            "avatar"
        )
        val matchedGlobal = globalTrendingTitles.mapNotNull { key ->
            collected.firstOrNull { entry ->
                entry.searchTitle.lowercase().contains(key) || entry.title.lowercase().contains(key)
            }
        }.distinctBy { it.url }

        val top10Trending = (matchedGlobal + recentlyAdded.filterNot { r -> matchedGlobal.any { it.url == r.url } })
            .distinctBy { it.url }
            .take(10)

        val hollywoodShelf = (if (hollywood2026.isNotEmpty()) hollywood2026 else allMoviesPool.filter { it.categoryName?.startsWith("English") == true })
            .distinctBy { it.url }
            .shuffled(rng)
            .take(16)

        val bollywoodShelf = (if (bollywood2026.isNotEmpty()) bollywood2026 else allMoviesPool.filter { it.categoryName == "Hindi" || it.categoryName == "South Dubbed" })
            .distinctBy { it.url }
            .shuffled(rng)
            .take(16)

        val usedInGenres = HashSet<String>()
        fun pickUniqueGenre(keywords: List<String>, pool: List<MediaEntry>): List<MediaEntry> {
            val hits = pool.filterNot { usedInGenres.contains(it.url) }.filter { item ->
                val hay = "${item.title} ${item.rawName}".lowercase()
                keywords.any { kw -> hay.contains(kw) }
            }.shuffled(rng)

            val extras = pool
                .filterNot { usedInGenres.contains(it.url) }
                .filterNot { h -> hits.any { it.url == h.url } }
                .shuffled(rng)

            val chosen = (hits + extras).take(12)
            for (c in chosen) usedInGenres.add(c.url)
            return chosen
        }

        val actionItems = pickUniqueGenre(
            listOf("action", "war", "mission", "john wick", "fast", "avengers", "fight", "raid", "commando", "kgf", "salaar", "jawan", "pathaan", "apex", "thrash"),
            allMoviesPool
        )
        val horrorItems = pickUniqueGenre(
            listOf("horror", "conjuring", "evil", "ghost", "demon", "haunted", "nun", "scream", "alien", "zombie", "stree", "bhool", "werwulf", "dracula"),
            allMoviesPool
        )
        val comedyItems = pickUniqueGenre(
            listOf("comedy", "funny", "laugh", "hangover", "deadpool", "hera pheri", "golmaal", "housefull", "office romance", "minions", "toy story"),
            allMoviesPool
        )
        val thrillerItems = pickUniqueGenre(
            listOf("thriller", "crime", "mystery", "dark", "batman", "joker", "sherlock", "vikram", "drishyam", "animal", "peaky blinders"),
            allMoviesPool
        )

        // Franchise collections in ordered release/chronological sequence
        val franchiseSpecs: List<Triple<String, String, List<String>>> = listOf(
            Triple(
                "franchise_marvel_movies",
                "Marvel Movies in Order",
                listOf(
                    "iron man", "incredible hulk", "iron man 2", "thor", "captain america the first avenger",
                    "avengers", "iron man 3", "thor the dark world", "captain america the winter soldier",
                    "guardians of the galaxy", "avengers age of ultron", "ant man", "captain america civil war",
                    "doctor strange", "guardians of the galaxy vol 2", "spider man homecoming", "thor ragnarok",
                    "black panther", "avengers infinity war", "ant man and the wasp", "captain marvel",
                    "avengers endgame", "spider man far from home", "black widow", "shang chi", "eternals",
                    "spider man no way home", "doctor strange in the multiverse", "thor love and thunder",
                    "guardians of the galaxy vol 3", "the marvels", "deadpool wolverine",
                    "captain america brave new world", "thunderbolts", "fantastic four first steps",
                    "spider man brand new day", "avengers doomsday"
                )
            ),
            Triple(
                "franchise_marvel_series",
                "Marvel Series in Order",
                listOf(
                    "wandavision", "falcon and the winter soldier", "loki", "what if", "hawkeye",
                    "moon knight", "ms marvel", "she hulk", "secret invasion", "echo",
                    "agatha all along", "friendly neighborhood spider man", "daredevil born again"
                )
            ),
            Triple(
                "franchise_dc_movies",
                "DC Movies in Order",
                listOf(
                    "man of steel", "batman v superman", "suicide squad", "wonder woman",
                    "justice league", "aquaman", "shazam", "birds of prey", "wonder woman 1984",
                    "the suicide squad", "black adam", "shazam fury of the gods", "the flash",
                    "blue beetle", "aquaman and the lost kingdom", "superman", "clayface"
                )
            ),
            Triple(
                "franchise_harry_potter",
                "Harry Potter in Order",
                listOf(
                    "philosopher s stone", "sorcerer s stone", "chamber of secrets", "prisoner of azkaban",
                    "goblet of fire", "order of the phoenix", "half blood prince",
                    "deathly hallows part 1", "deathly hallows part 2"
                )
            ),
            Triple(
                "franchise_mi",
                "Mission: Impossible in Order",
                listOf(
                    "mission impossible", "mission impossible ii", "mission impossible iii",
                    "ghost protocol", "rogue nation", "fallout", "dead reckoning", "final reckoning"
                )
            ),
            Triple(
                "franchise_john_wick",
                "John Wick in Order",
                listOf("john wick", "john wick chapter 2", "john wick chapter 3 parabellum", "john wick chapter 4")
            )
        )

        val franchiseShelves = franchiseSpecs.mapNotNull { (id, title, orderedKeys) ->
            val orderedMatches = mutableListOf<MediaEntry>()
            val matchedUrls = HashSet<String>()
            for (k in orderedKeys) {
                val normKey = k.replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
                val hit = collected.firstOrNull { entry ->
                    if (matchedUrls.contains(entry.url)) return@firstOrNull false
                    val normTitle = entry.title.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ")
                    normTitle.contains(normKey)
                }
                if (hit != null) {
                    orderedMatches.add(hit)
                    matchedUrls.add(hit.url)
                }
            }
            if (orderedMatches.isNotEmpty()) CuratedShelf(id = id, title = title, items = orderedMatches) else null
        }

        val shelves = buildList {
            if (top10Trending.isNotEmpty()) add(CuratedShelf("trending", "Top 10 Trending Worldwide", isTopTen = true, items = top10Trending))
            if (recentlyAdded.isNotEmpty()) add(CuratedShelf("recent", "Recently Added", items = recentlyAdded))
            if (hollywoodShelf.isNotEmpty()) add(CuratedShelf("hollywood_2026", "Hollywood Spotlight (2026)", items = hollywoodShelf))
            if (bollywoodShelf.isNotEmpty()) add(CuratedShelf("bollywood_2026", "Bollywood Spotlight (2026)", items = bollywoodShelf))
            if (actionItems.isNotEmpty()) add(CuratedShelf("action", "Action & Adrenaline", items = actionItems))
            if (horrorItems.isNotEmpty()) add(CuratedShelf("horror", "Horror & Supernatural", items = horrorItems))
            if (comedyItems.isNotEmpty()) add(CuratedShelf("comedy", "Comedy Picks", items = comedyItems))
            if (thrillerItems.isNotEmpty()) add(CuratedShelf("thriller", "Crime & Thriller", items = thrillerItems))
            addAll(franchiseShelves)
        }

        featured to shelves
    }

    fun removeFromHistory(url: String) {
        val updated = getHistory().filterNot { it.url == url }
        val arr = org.json.JSONArray()
        for (item in updated) {
            arr.put(
                org.json.JSONObject().apply {
                    put("url", item.url)
                    put("rawName", item.rawName)
                    put("title", item.title)
                    put("searchTitle", item.searchTitle)
                    put("isVideo", item.isVideo)
                    put("year", item.year ?: org.json.JSONObject.NULL)
                    put("resolution", item.resolution ?: org.json.JSONObject.NULL)
                    put("dualAudio", item.dualAudio)
                    put("posterUrl", item.posterUrl ?: org.json.JSONObject.NULL)
                    put("categoryName", item.categoryName ?: org.json.JSONObject.NULL)
                    put("resumePositionMs", item.resumePositionMs)
                    put("durationMs", item.durationMs)
                }
            )
        }
        prefs.edit().putString("history_json", arr.toString()).apply()
    }
}
