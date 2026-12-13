package com.dhakaflix.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.time.LocalDate
import java.util.Random
import java.util.concurrent.TimeUnit

data class FranchiseCollectionItem(
    val id: String,
    val title: String,
    val items: List<MediaEntry>
)

private const val IMDB_TRENDING_LIST_URL = "https://www.imdb.com/list/ls528440169/"

private val imdbHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private var cachedImdbListDay: Long = -1L
private var cachedImdbTitles: List<String> = emptyList()

private fun normTitle(s: String): String =
    s.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

private fun fetchImdbListTitles(listUrl: String = IMDB_TRENDING_LIST_URL): List<String> {
    val today = LocalDate.now().toEpochDay()
    if (cachedImdbListDay == today && cachedImdbTitles.isNotEmpty()) {
        return cachedImdbTitles
    }

    val extracted = runCatching {
        val req = Request.Builder()
            .url(listUrl)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        val html = imdbHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching emptyList<String>()
            resp.body?.string().orEmpty()
        }
        if (html.isBlank()) return@runCatching emptyList<String>()

        val doc = Jsoup.parse(html)
        val titles = mutableListOf<String>()

        // 1. Parse structured JSON-LD list items
        for (script in doc.select("script[type=application/ld+json]")) {
            val rawJson = script.data().trim()
            if (!rawJson.contains("itemListElement")) continue
            runCatching {
                val root = JSONObject(rawJson)
                val listArr = root.optJSONObject("about")?.optJSONArray("itemListElement")
                    ?: root.optJSONArray("itemListElement")
                if (listArr != null) {
                    for (i in 0 until listArr.length()) {
                        val itemObj = listArr.optJSONObject(i)?.optJSONObject("item") ?: continue
                        val name = itemObj.optString("name").trim()
                        if (name.isNotEmpty()) titles.add(name)
                    }
                }
            }
            if (titles.isNotEmpty()) break
        }

        // 2. Fallback to visible IMDb title headings
        if (titles.isEmpty()) {
            for (el in doc.select("h3.ipc-title__text")) {
                val cleaned = el.text().replace(Regex("^\\d+\\.\\s*"), "").trim()
                if (cleaned.isNotEmpty() && !cleaned.equals("More to explore", ignoreCase = true)) {
                    titles.add(cleaned)
                }
            }
        }

        titles.distinct()
    }.getOrDefault(emptyList())

    if (extracted.isNotEmpty()) {
        cachedImdbListDay = today
        cachedImdbTitles = extracted
    }
    return extracted
}

fun buildFranchiseCollectionCards(catalog: List<MediaEntry>): List<FranchiseCollectionItem> {
    val specs: List<Triple<String, String, List<String>>> = listOf(
        Triple("marvel_movies", "Marvel Movies", listOf("iron man", "incredible hulk", "thor", "captain america", "avengers", "guardians of the galaxy", "ant man", "doctor strange", "spider man", "black panther", "captain marvel", "black widow", "shang chi", "eternals", "marvels", "deadpool wolverine", "thunderbolts", "fantastic four")),
        Triple("marvel_series", "Marvel Series", listOf("wandavision", "falcon and the winter soldier", "loki", "what if", "hawkeye", "moon knight", "ms marvel", "she hulk", "secret invasion", "echo", "agatha", "daredevil born again")),
        Triple("dc_movies", "DC Movies", listOf("man of steel", "batman v superman", "suicide squad", "wonder woman", "justice league", "aquaman", "shazam", "birds of prey", "black adam", "the flash", "blue beetle", "superman", "clayface")),
        Triple("harry_potter", "Harry Potter", listOf("philosopher s stone", "sorcerer s stone", "chamber of secrets", "prisoner of azkaban", "goblet of fire", "order of the phoenix", "half blood prince", "deathly hallows")),
        Triple("lotr", "Lord of the Rings", listOf("unexpected journey", "desolation of smaug", "battle of the five armies", "fellowship of the ring", "two towers", "return of the king")),
        Triple("mission_impossible", "Mission: Impossible", listOf("mission impossible", "ghost protocol", "rogue nation", "fallout", "dead reckoning", "final reckoning")),
        Triple("john_wick", "John Wick", listOf("john wick", "ballerina")),
        Triple("fast_furious", "Fast & Furious", listOf("fast and the furious", "2 fast 2 furious", "tokyo drift", "fast five", "furious 7", "fate of the furious", "hobbs shaw", "f9", "fast x")),
        Triple("star_wars", "Star Wars", listOf("phantom menace", "attack of the clones", "revenge of the sith", "rogue one", "new hope", "empire strikes back", "return of the jedi", "force awakens", "last jedi", "rise of skywalker")),
        Triple("jurassic", "Jurassic Park & World", listOf("jurassic park", "lost world", "jurassic world", "fallen kingdom", "dominion", "rebirth")),
        Triple("bond", "James Bond", listOf("dr no", "from russia with love", "goldfinger", "goldeneye", "casino royale", "quantum of solace", "skyfall", "spectre", "no time to die")),
        Triple("pirates", "Pirates of the Caribbean", listOf("pirates of the caribbean", "black pearl", "dead man s chest", "at world s end", "on stranger tides", "dead men tell no tales")),
        Triple("dhoom", "Dhoom", listOf("dhoom")),
        Triple("krrish", "Krrish", listOf("koi mil gaya", "krrish")),
        Triple("golmaal", "Golmaal", listOf("golmaal")),
        Triple("housefull", "Housefull", listOf("housefull")),
        Triple("hera_pheri", "Hera Pheri", listOf("hera pheri")),
        Triple("munna_bhai", "Munna Bhai", listOf("munna bhai")),
        Triple("singham", "Singham Universe", listOf("singham", "simmba", "sooryavanshi"))
    )

    return specs.mapNotNull { (id, title, keys) ->
        val matched = ArrayList<MediaEntry>()
        val seen = HashSet<String>()
        for (k in keys) {
            val nk = normTitle(k)
            for (entry in catalog) {
                if (seen.contains(entry.url)) continue
                if (normTitle(entry.title).contains(nk)) {
                    matched.add(entry)
                    seen.add(entry.url)
                }
            }
        }
        if (matched.isNotEmpty()) FranchiseCollectionItem(id = id, title = title, items = matched) else null
    }
}

suspend fun loadMojaDynamicHome(
    repo: DhakaFlixRepository
): Triple<MediaEntry?, List<CuratedShelf>, List<FranchiseCollectionItem>> =
    withContext(Dispatchers.IO) {
        val daySeed = LocalDate.now().toEpochDay()
        val rng = Random(daySeed)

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
            "TV Series" to "http://172.16.50.12/DHAKA-FLIX-12/TV-WEB-Series/"
        )

        val movies2026 = mutableListOf<MediaEntry>()
        val hollywood2026 = mutableListOf<MediaEntry>()
        val bollywood2026 = mutableListOf<MediaEntry>()
        val allMoviesPool = mutableListOf<MediaEntry>()

        for ((label, baseUrl) in sources) {
            runCatching {
                val top = repo.browseDirectory(baseUrl, label)
                addAll(top.videos, label)

                val folders = top.folders.filter { !it.isNav }
                val prioritized = folders.sortedWith(
                    compareByDescending<MediaEntry> { it.year?.toIntOrNull() ?: 0 }
                        .thenBy { it.rawName.lowercase() }
                )
                val picks = (prioritized.take(6) + prioritized.drop(6).shuffled(rng).take(4)).distinctBy { it.url }

                for (sub in picks) {
                    runCatching {
                        val nested = repo.browseDirectory(sub.url, label)
                        val entries = (nested.folders.filter { !it.isNav } + nested.videos)
                            .map { it.copy(categoryName = label) }
                        addAll(entries, label)
                        if (label != "TV Series") allMoviesPool.addAll(entries)

                        for (item in entries) {
                            val yr = item.year?.toIntOrNull()
                            if (yr == 2026) {
                                movies2026.add(item)
                                if (label.startsWith("English")) hollywood2026.add(item)
                                if (label == "Hindi" || label == "South Dubbed") bollywood2026.add(item)
                            }
                        }
                    }
                }
            }
        }

        // Live IMDb list extraction (https://www.imdb.com/list/ls528440169/) with safe fallback
        val imdbTitles = fetchImdbListTitles()
        val fallback2026Order = listOf(
            "spider man brand new day",
            "the odyssey",
            "toy story 5",
            "michael",
            "super mario galaxy",
            "devil wears prada 2",
            "project hail mary",
            "pegasus 3",
            "hunger games sunrise",
            "minions monsters",
            "obsession",
            "resident evil",
            "backrooms",
            "hoppers"
        )
        val trendingKeys = if (imdbTitles.isNotEmpty()) {
            imdbTitles.map { normTitle(it) }.filter { it.length >= 2 }
        } else {
            fallback2026Order
        }

        val strictly2026Catalog = collected.filter { it.year == "2026" }.distinctBy { it.url }
        val rankedFromImdb = trendingKeys.mapNotNull { key ->
            strictly2026Catalog.firstOrNull {
                normTitle(it.title).contains(key) || normTitle(it.searchTitle).contains(key)
            } ?: collected.firstOrNull {
                normTitle(it.title).contains(key) || normTitle(it.searchTitle).contains(key)
            }
        }.distinctBy { it.url }

        val recentFallback = collected
            .filterNot { it.isNav }
            .sortedByDescending { it.year?.toIntOrNull() ?: 0 }

        val top10Trending2026 = (rankedFromImdb + strictly2026Catalog + recentFallback)
            .distinctBy { it.url }
            .take(10)

        val featuredPool = (movies2026 + allMoviesPool.filter { (it.year?.toIntOrNull() ?: 0) >= 2025 }).distinctBy { it.url }
        val featured = if (featuredPool.isNotEmpty()) featuredPool[(daySeed % featuredPool.size).toInt()] else collected.firstOrNull()

        val recentlyAdded = collected
            .sortedByDescending { it.year?.toIntOrNull() ?: 0 }
            .take(16)

        val hollywoodShelf = (if (hollywood2026.isNotEmpty()) hollywood2026 else allMoviesPool.filter { it.categoryName?.startsWith("English") == true })
            .distinctBy { it.url }.shuffled(rng).take(14)

        val bollywoodShelf = (if (bollywood2026.isNotEmpty()) bollywood2026 else allMoviesPool.filter { it.categoryName == "Hindi" || it.categoryName == "South Dubbed" })
            .distinctBy { it.url }.shuffled(rng).take(14)

        val usedUrls = HashSet<String>()
        fun pickDistinctGenre(keywords: List<String>, pool: List<MediaEntry>): List<MediaEntry> {
            val hits = pool.filterNot { usedUrls.contains(it.url) }.filter { item ->
                val hay = normTitle("${item.title} ${item.rawName}")
                keywords.any { kw -> hay.contains(kw) }
            }.shuffled(rng)
            val fill = pool.filterNot { usedUrls.contains(it.url) }
                .filterNot { h -> hits.any { it.url == h.url } }
                .shuffled(rng)
            val chosen = (hits + fill).take(12)
            for (c in chosen) usedUrls.add(c.url)
            return chosen
        }

        val shelves = buildList {
            if (top10Trending2026.isNotEmpty()) add(CuratedShelf("trending_2026", "Top 10 Trending (2026)", isTopTen = true, items = top10Trending2026))
            if (recentlyAdded.isNotEmpty()) add(CuratedShelf("recent", "Recently Added", items = recentlyAdded))
            if (hollywoodShelf.isNotEmpty()) add(CuratedShelf("hollywood_2026", "Hollywood Spotlight", items = hollywoodShelf))
            if (bollywoodShelf.isNotEmpty()) add(CuratedShelf("bollywood_2026", "Bollywood Spotlight", items = bollywoodShelf))

            val action = pickDistinctGenre(listOf("action", "war", "mission", "john wick", "fast", "avengers", "fight", "raid", "commando", "kgf", "salaar", "jawan", "pathaan"), allMoviesPool)
            val horror = pickDistinctGenre(listOf("horror", "conjuring", "evil", "ghost", "demon", "haunted", "nun", "scream", "alien", "zombie", "stree", "bhool", "dracula", "obsession"), allMoviesPool)
            val comedy = pickDistinctGenre(listOf("comedy", "funny", "laugh", "hangover", "deadpool", "hera pheri", "golmaal", "housefull", "minions", "toy story", "prada"), allMoviesPool)
            val thriller = pickDistinctGenre(listOf("thriller", "crime", "mystery", "dark", "batman", "joker", "sherlock", "vikram", "drishyam", "animal"), allMoviesPool)

            if (action.isNotEmpty()) add(CuratedShelf("action", "Action & Adrenaline", items = action))
            if (horror.isNotEmpty()) add(CuratedShelf("horror", "Horror & Supernatural", items = horror))
            if (comedy.isNotEmpty()) add(CuratedShelf("comedy", "Comedy Picks", items = comedy))
            if (thriller.isNotEmpty()) add(CuratedShelf("thriller", "Crime & Thriller", items = thriller))
        }

        val collections = buildFranchiseCollectionCards(collected)
        Triple(featured, shelves, collections)
    }
