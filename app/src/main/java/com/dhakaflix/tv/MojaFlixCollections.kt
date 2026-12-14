package com.dhakaflix.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class FranchiseCollectionItem(
    val id: String,
    val title: String,
    val items: List<MediaEntry>
)

private fun normTitle(s: String): String =
    s.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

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
        val collected = mutableListOf<MediaEntry>()
        val seenUrls = HashSet<String>()

        fun addToCatalog(entries: List<MediaEntry>, tag: String) {
            for (e in entries) {
                if (e.isNav) continue
                if (seenUrls.add(e.url)) {
                    collected.add(e.copy(categoryName = e.categoryName ?: tag))
                }
            }
        }

        val imdbTop20 = mutableListOf<MediaEntry>()
        runCatching {
            val top = repo.browseDirectory("http://172.16.50.14/DHAKA-FLIX-14/IMDb%20Top-250%20Movies/", "IMDb Top 250")
            val entries = (top.folders.filter { !it.isNav } + top.videos).take(20)
            imdbTop20.addAll(entries)
            addToCatalog(entries, "IMDb Top 250")
        }

        suspend fun fetchRecentFrom(url: String, label: String, maxSubfolders: Int = 3): List<MediaEntry> {
            val out = mutableListOf<MediaEntry>()
            runCatching {
                val top = repo.browseDirectory(url, label)
                out.addAll(top.videos.map { it.copy(categoryName = label) })
                val yearFolders = top.folders
                    .filter { !it.isNav }
                    .sortedWith(
                        compareByDescending<MediaEntry> { it.year?.toIntOrNull() ?: 0 }
                            .thenByDescending { it.rawName.lowercase() }
                    )
                    .take(maxSubfolders)
                for (sub in yearFolders) {
                    runCatching {
                        val nested = repo.browseDirectory(sub.url, label)
                        val items = (nested.folders.filter { !it.isNav } + nested.videos)
                            .map { it.copy(categoryName = label) }
                        out.addAll(items)
                    }
                }
            }
            val distinct = out.distinctBy { it.url }
            addToCatalog(distinct, label)
            return distinct
                .sortedByDescending { it.year?.toIntOrNull() ?: 0 }
                .take(18)
        }

        val recentHollywood = (
            fetchRecentFrom("http://172.16.50.14/DHAKA-FLIX-14/English%20Movies%20%281080p%29/", "Hollywood", 2) +
            fetchRecentFrom("http://172.16.50.7/DHAKA-FLIX-7/English%20Movies/", "Hollywood", 2)
        ).distinctBy { it.url }.take(18)

        val recentBollywood = (
            fetchRecentFrom("http://172.16.50.14/DHAKA-FLIX-14/Hindi%20Movies/", "Bollywood", 2) +
            fetchRecentFrom("http://172.16.50.14/DHAKA-FLIX-14/SOUTH%20INDIAN%20MOVIES/Hindi%20Dubbed/", "Bollywood", 1)
        ).distinctBy { it.url }.take(18)

        val recentTvSeries = fetchRecentFrom("http://172.16.50.12/DHAKA-FLIX-12/TV-WEB-Series/", "TV Series", 3)

        val featuredPool = (recentHollywood + recentBollywood + imdbTop20).distinctBy { it.url }
        val featured = if (featuredPool.isNotEmpty()) {
            featuredPool[(daySeed % featuredPool.size).toInt()]
        } else {
            collected.firstOrNull()
        }

        val shelves = buildList {
            if (imdbTop20.isNotEmpty()) add(CuratedShelf("imdb_top_20", "Top 20 IMDb Movies", isTopTen = true, items = imdbTop20))
            if (recentHollywood.isNotEmpty()) add(CuratedShelf("recent_hollywood", "Recently Added Hollywood Movies", items = recentHollywood))
            if (recentBollywood.isNotEmpty()) add(CuratedShelf("recent_bollywood", "Recently Added Bollywood Movies", items = recentBollywood))
            if (recentTvSeries.isNotEmpty()) add(CuratedShelf("recent_tv", "Recently Added TV Series", items = recentTvSeries))
        }

        val collections = buildFranchiseCollectionCards(collected)
        Triple(featured, shelves, collections)
    }
