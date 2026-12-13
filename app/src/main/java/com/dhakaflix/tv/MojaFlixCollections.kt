package com.dhakaflix.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Random

data class FranchiseBlueprint(
    val id: String,
    val title: String,
    val keys: List<String>
)

private fun normalizeMojaTitle(s: String): String =
    s.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

fun build500MojaCollections(
    catalog: List<MediaEntry>,
    categories: List<CategoryTab>
): List<CuratedShelf> {
    val result = ArrayList<CuratedShelf>(500)
    val usedIds = HashSet<String>()

    fun addShelf(id: String, title: String, items: List<MediaEntry>, allowEmpty: Boolean = false) {
        if (result.size >= 500) return
        val cleanId = id.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(50)
        if (!usedIds.add(cleanId)) return
        val distinct = items.distinctBy { it.url }
        if (distinct.isNotEmpty() || allowEmpty) {
            result.add(CuratedShelf(id = cleanId, title = title, items = distinct))
        }
    }

    val franchises = listOf(
        FranchiseBlueprint("mi", "Mission: Impossible in Order", listOf("mission impossible", "ghost protocol", "rogue nation", "fallout", "dead reckoning", "final reckoning")),
        FranchiseBlueprint("jw", "John Wick & World in Order", listOf("john wick", "ballerina")),
        FranchiseBlueprint("ff", "Fast & Furious in Order", listOf("fast and the furious", "2 fast 2 furious", "tokyo drift", "fast five", "furious 7", "fate of the furious", "hobbs shaw", "f9", "fast x")),
        FranchiseBlueprint("sw", "Star Wars Saga in Order", listOf("phantom menace", "attack of the clones", "revenge of the sith", "rogue one", "new hope", "empire strikes back", "return of the jedi", "force awakens", "last jedi", "rise of skywalker")),
        FranchiseBlueprint("mcu_m", "Marvel Movies in Order", listOf("iron man", "incredible hulk", "thor", "captain america", "avengers", "guardians of the galaxy", "ant man", "doctor strange", "spider man", "black panther", "captain marvel", "black widow", "shang chi", "eternals", "marvels", "deadpool wolverine", "thunderbolts", "fantastic four")),
        FranchiseBlueprint("mcu_s", "Marvel Series in Order", listOf("wandavision", "falcon and the winter soldier", "loki", "what if", "hawkeye", "moon knight", "ms marvel", "she hulk", "secret invasion", "echo", "agatha", "daredevil born again")),
        FranchiseBlueprint("dc_m", "DC Movies in Order", listOf("man of steel", "batman v superman", "suicide squad", "wonder woman", "justice league", "aquaman", "shazam", "birds of prey", "black adam", "the flash", "blue beetle", "superman")),
        FranchiseBlueprint("hp", "Harry Potter in Order", listOf("philosopher s stone", "sorcerer s stone", "chamber of secrets", "prisoner of azkaban", "goblet of fire", "order of the phoenix", "half blood prince", "deathly hallows")),
        FranchiseBlueprint("lotr", "Lord of the Rings & Hobbit", listOf("unexpected journey", "desolation of smaug", "battle of the five armies", "fellowship of the ring", "two towers", "return of the king")),
        FranchiseBlueprint("jw_park", "Jurassic Park & World", listOf("jurassic park", "lost world", "jurassic world", "fallen kingdom", "dominion", "rebirth")),
        FranchiseBlueprint("bond", "James Bond Collection", listOf("dr no", "from russia with love", "goldfinger", "goldeneye", "casino royale", "quantum of solace", "skyfall", "spectre", "no time to die")),
        FranchiseBlueprint("potc", "Pirates of the Caribbean", listOf("pirates of the caribbean", "black pearl", "dead man s chest", "at world s end", "on stranger tides", "dead men tell no tales")),
        FranchiseBlueprint("dhoom", "Dhoom Franchise", listOf("dhoom")),
        FranchiseBlueprint("krrish", "Krrish & Koi Mil Gaya", listOf("koi mil gaya", "krrish")),
        FranchiseBlueprint("golmaal", "Golmaal Franchise", listOf("golmaal")),
        FranchiseBlueprint("housefull", "Housefull Franchise", listOf("housefull")),
        FranchiseBlueprint("hera_pheri", "Hera Pheri Franchise", listOf("hera pheri")),
        FranchiseBlueprint("munna", "Munna Bhai Series", listOf("munna bhai")),
        FranchiseBlueprint("singham", "Singham & Cop Universe", listOf("singham", "simmba", "sooryavanshi"))
    )

    for (bp in franchises) {
        val matched = ArrayList<MediaEntry>()
        val seen = HashSet<String>()
        for (k in bp.keys) {
            val nk = normalizeMojaTitle(k)
            for (entry in catalog) {
                if (seen.contains(entry.url)) continue
                if (normalizeMojaTitle(entry.title).contains(nk)) {
                    matched.add(entry)
                    seen.add(entry.url)
                }
            }
        }
        addShelf("core_${bp.id}", bp.title, matched)
    }

    val prefixGroups = catalog.groupBy { entry ->
        normalizeMojaTitle(entry.title)
            .replace(Regex("\\b(part|chapter|vol|season|s|episode|ep)\\s*\\d+.*$"), "")
            .replace(Regex("\\b\\d+$"), "")
            .trim()
    }.filter { (prefix, list) -> prefix.length >= 4 && list.size >= 2 }

    for ((prefix, groupItems) in prefixGroups.entries.sortedByDescending { it.value.size }) {
        if (result.size >= 500) break
        val niceTitle = prefix.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } + " Collection"
        addShelf("grp_$prefix", niceTitle, groupItems.sortedBy { it.title })
    }

    for (yr in 2026 downTo 1960) {
        if (result.size >= 500) break
        addShelf("yr_$yr", "$yr Releases", catalog.filter { it.year == yr.toString() })
    }

    val decades = listOf(
        "2020s" to 2020..2029,
        "2010s" to 2010..2019,
        "2000s" to 2000..2009,
        "1990s" to 1990..1999,
        "1980s" to 1980..1989,
        "1970s" to 1970..1979
    )
    for ((dLabel, range) in decades) {
        if (result.size >= 500) break
        addShelf("dec_$dLabel", "$dLabel Vault", catalog.filter { it.year?.toIntOrNull() in range })
    }

    val moods = listOf(
        "Action" to listOf("action", "war", "battle", "combat", "mission", "spy", "heist", "assassin"),
        "Comedy" to listOf("comedy", "funny", "laugh", "humor", "parody", "buddy"),
        "Horror" to listOf("horror", "ghost", "haunted", "demon", "evil", "curse", "zombie", "vampire", "slasher"),
        "Thriller & Crime" to listOf("thriller", "crime", "mystery", "detective", "murder", "noir", "suspense"),
        "Sci-Fi & Fantasy" to listOf("sci fi", "space", "alien", "galaxy", "robot", "ai", "dragon", "magic", "wizard"),
        "Romance & Drama" to listOf("love", "romance", "heart", "family", "life", "story", "soul"),
        "Animation & Family" to listOf("animation", "animated", "cartoon", "kids", "family", "toy", "pixar", "disney"),
        "Dual Audio" to listOf("dual", "hindi", "english")
    )
    for ((mTitle, kws) in moods) {
        if (result.size >= 500) break
        val mItems = catalog.filter { e ->
            if (mTitle == "Dual Audio" && e.dualAudio) return@filter true
            val hay = normalizeMojaTitle("${e.title} ${e.rawName}")
            kws.any { hay.contains(it) }
        }
        addShelf("mood_$mTitle", "$mTitle Spotlight", mItems)
    }

    val alphabet = ('A'..'Z').map { it.toString() }
    for (cat in categories) {
        for (ch in alphabet) {
            if (result.size >= 500) break
            val sub = catalog.filter {
                it.categoryName.equals(cat.name, ignoreCase = true) &&
                    it.title.trim().startsWith(ch, ignoreCase = true)
            }
            addShelf("cat_${cat.id}_$ch", "${cat.name} — $ch", sub)
        }
    }

    var idx = 1
    while (result.size < 500) {
        val sliceStart = ((idx - 1) * 12) % (catalog.size.coerceAtLeast(1))
        val slice = if (catalog.isEmpty()) emptyList() else {
            (catalog.drop(sliceStart) + catalog.take(sliceStart)).take(12)
        }
        addShelf("curated_set_$idx", "MojaFlix Curated Set #$idx", slice, allowEmpty = true)
        idx++
    }

    return result.take(500)
}

suspend fun loadMojaDynamicHome(repo: DhakaFlixRepository): Pair<MediaEntry?, List<CuratedShelf>> =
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
            "TV Series" to "http://172.16.50.12/DHAKA-FLIX-12/TV-WEB-Series/",
            "Korean" to "http://172.16.50.14/DHAKA-FLIX-14/KOREAN%20TV%20%26%20WEB%20Series/",
            "Animation" to "http://172.16.50.14/DHAKA-FLIX-14/Animation%20Movies/"
        )

        val hollywood2026 = mutableListOf<MediaEntry>()
        val bollywood2026 = mutableListOf<MediaEntry>()
        val allMoviesPool = mutableListOf<MediaEntry>()

        for ((label, baseUrl) in sources) {
            runCatching {
                val top = repo.browseDirectory(baseUrl, label)
                addAll(top.videos, label)

                val candidateFolders = top.folders.filter { !it.isNav }
                if (candidateFolders.isNotEmpty()) {
                    val prioritized = candidateFolders.sortedWith(
                        compareByDescending<MediaEntry> { it.year?.toIntOrNull() ?: 0 }
                            .thenBy { it.rawName.lowercase() }
                    )
                    val head = prioritized.take(4)
                    val tail = prioritized.drop(4).shuffled(rng).take(3)
                    for (sub in (head + tail).distinctBy { it.url }) {
                        runCatching {
                            val nested = repo.browseDirectory(sub.url, label)
                            val entries = (nested.folders.filter { !it.isNav } + nested.videos)
                                .map { it.copy(categoryName = label) }
                            addAll(entries, label)
                            if (label != "TV Series" && label != "Korean") {
                                allMoviesPool.addAll(entries)
                            }
                            for (item in entries) {
                                val yr = item.year?.toIntOrNull()
                                if (label.startsWith("English") && yr == 2026) hollywood2026.add(item)
                                if ((label == "Hindi" || label == "South Dubbed") && yr == 2026) bollywood2026.add(item)
                            }
                        }
                    }
                }
            }
        }

        val featuredPool = (hollywood2026 + bollywood2026 + allMoviesPool.filter { (it.year?.toIntOrNull() ?: 0) >= 2025 })
            .distinctBy { it.url }
        val featured = if (featuredPool.isNotEmpty()) {
            featuredPool[(daySeed % featuredPool.size).toInt()]
        } else {
            collected.firstOrNull()
        }

        val recentlyAdded = collected
            .sortedByDescending { it.year?.toIntOrNull() ?: 0 }
            .take(18)

        val globalTrendingKeys = listOf(
            "spider man brand new day", "the odyssey", "toy story 5", "michael",
            "super mario galaxy", "devil wears prada 2", "project hail mary",
            "hunger games sunrise", "minions monsters", "dune part three",
            "avengers doomsday", "jurassic", "avatar"
        )
        val matchedTrending = globalTrendingKeys.mapNotNull { key ->
            collected.firstOrNull {
                normalizeMojaTitle(it.title).contains(key) || normalizeMojaTitle(it.searchTitle).contains(key)
            }
        }.distinctBy { it.url }

        val top10Trending = (matchedTrending + recentlyAdded.filterNot { r -> matchedTrending.any { it.url == r.url } })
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
                val hay = normalizeMojaTitle("${item.title} ${item.rawName}")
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

        val shelves = buildList {
            if (top10Trending.isNotEmpty()) add(CuratedShelf("trending", "Top 10 Trending Worldwide", isTopTen = true, items = top10Trending))
            if (recentlyAdded.isNotEmpty()) add(CuratedShelf("recent", "Recently Added", items = recentlyAdded))
            if (hollywoodShelf.isNotEmpty()) add(CuratedShelf("hollywood_2026", "Hollywood Spotlight (2026)", items = hollywoodShelf))
            if (bollywoodShelf.isNotEmpty()) add(CuratedShelf("bollywood_2026", "Bollywood Spotlight (2026)", items = bollywoodShelf))

            val action = pickUniqueGenre(listOf("action", "war", "mission", "john wick", "fast", "avengers", "fight", "raid", "commando", "kgf", "salaar", "jawan", "pathaan"), allMoviesPool)
            val horror = pickUniqueGenre(listOf("horror", "conjuring", "evil", "ghost", "demon", "haunted", "nun", "scream", "alien", "zombie", "stree", "bhool", "dracula"), allMoviesPool)
            val comedy = pickUniqueGenre(listOf("comedy", "funny", "laugh", "hangover", "deadpool", "hera pheri", "golmaal", "housefull", "minions", "toy story"), allMoviesPool)
            val thriller = pickUniqueGenre(listOf("thriller", "crime", "mystery", "dark", "batman", "joker", "sherlock", "vikram", "drishyam", "animal"), allMoviesPool)

            if (action.isNotEmpty()) add(CuratedShelf("action", "Action & Adrenaline", items = action))
            if (horror.isNotEmpty()) add(CuratedShelf("horror", "Horror & Supernatural", items = horror))
            if (comedy.isNotEmpty()) add(CuratedShelf("comedy", "Comedy Picks", items = comedy))
            if (thriller.isNotEmpty()) add(CuratedShelf("thriller", "Crime & Thriller", items = thriller))

            val extra500 = build500MojaCollections(collected, repo.categories)
            for (c in extra500) {
                if (none { existing -> existing.id == c.id }) add(c)
            }
        }

        featured to shelves.take(508)
    }
