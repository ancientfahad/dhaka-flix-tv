package com.dhakaflix.tv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CinemaActionButton(
    text: String,
    icon: ImageVector? = null,
    isSelected: Boolean = false,
    isPrimary: Boolean = false,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val bgColor = when {
        isFocused -> Color.White
        isPrimary -> Color(0xFFE50914)
        isSelected -> Color(0xFF33333D)
        else -> Color(0xFF1E1E26)
    }
    val contentColor = when {
        isFocused -> Color.Black
        isPrimary -> Color.White
        isSelected -> Color(0xFFFF6B72)
        else -> Color(0xFFF4F4F6)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = when {
                    isFocused -> Color(0xFFE50914)
                    isSelected -> Color(0x88E50914)
                    else -> Color(0x22FFFFFF)
                },
                shape = RoundedCornerShape(10.dp)
            )
            .onFocusChanged { state ->
                isFocused = state.isFocused
                if (state.isFocused) onFocused?.invoke()
            }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                    (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER ||
                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    onClick()
                    true
                } else false
            }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 9.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = text,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun BrowseScreen(
    repo: DhakaFlixRepository,
    isTelevision: Boolean,
    onPlayVideo: (video: MediaEntry, playlist: List<MediaEntry>, index: Int, subs: List<SubtitleFile>) -> Unit
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val sidebarTopFocus = remember { FocusRequester() }
    val contentStartFocus = remember { FocusRequester() }

    var sidebarOpen by remember { mutableStateOf(false) }
    var activeColumnIndex by remember { mutableIntStateOf(1) } // Column 0 = Sidebar, Column 1+ = Main content
    var activeTabId by remember { mutableStateOf("home") }
    var urlStack by remember { mutableStateOf(listOf(repo.categories.first().url)) }

    var viewMode by remember { mutableStateOf("home_curated") } // home_curated | browse | watchlist | search | collection_detail
    var featuredEntry by remember { mutableStateOf<MediaEntry?>(null) }
    var curatedShelves by remember { mutableStateOf<List<CuratedShelf>>(emptyList()) }
    var franchiseCollections by remember { mutableStateOf<List<FranchiseCollectionItem>>(emptyList()) }
    var selectedCollection by remember { mutableStateOf<FranchiseCollectionItem?>(null) }

    var dirData by remember { mutableStateOf<DirectoryResult?>(null) }
    var searchResults by remember { mutableStateOf<List<MediaEntry>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var history by remember { mutableStateOf(repo.getHistory()) }
    var watchlist by remember { mutableStateOf(repo.getWatchlist()) }

    fun refreshLists() {
        history = repo.getHistory()
        watchlist = repo.getWatchlist()
    }

    fun openMediaEntry(item: MediaEntry) {
        if (item.isVideo) {
            scope.launch {
                val subs = repo.discoverSubtitlesForVideo(item.url)
                val saved = history.find { it.url == item.url }?.resumePositionMs ?: 0L
                onPlayVideo(item.copy(resumePositionMs = saved), listOf(item), 0, subs)
            }
        } else {
            viewMode = "browse"
            isLoading = true
            errorMsg = null
            if (urlStack.lastOrNull() != item.url) {
                urlStack = urlStack + item.url
            }
            scope.launch {
                runCatching { repo.browseDirectory(item.url) }
                    .onSuccess { data ->
                        val nonSubDirs = data.folders.filter { !it.rawName.matches(Regex("^(subs?|subtitles?)$", RegexOption.IGNORE_CASE)) }
                        if (data.videos.size == 1 && nonSubDirs.isEmpty()) {
                            val vid = data.videos.first()
                            val savedPos = history.find { it.url == vid.url }?.resumePositionMs ?: 0L
                            val allSubs = repo.discoverSubtitlesForVideo(vid.url)
                            urlStack = urlStack.dropLast(1).ifEmpty { listOf(item.url) }
                            isLoading = false
                            onPlayVideo(vid.copy(resumePositionMs = savedPos), data.videos, 0, allSubs)
                        } else {
                            dirData = data
                            isLoading = false
                        }
                        refreshLists()
                    }
                    .onFailure { err ->
                        errorMsg = err.message ?: "Could not connect to ISP server"
                        isLoading = false
                    }
            }
        }
    }

    fun loadCuratedHome(forceRefresh: Boolean = false) {
        activeTabId = "home"
        viewMode = "home_curated"
        errorMsg = null
        refreshLists()
        if (curatedShelves.isNotEmpty() && !forceRefresh) {
            isLoading = false
            return
        }
        isLoading = true
        scope.launch {
            runCatching { loadMojaDynamicHome(repo) }
                .onSuccess { (hero, shelves, cols) ->
                    featuredEntry = hero
                    curatedShelves = shelves
                    franchiseCollections = cols
                    isLoading = false
                }
                .onFailure { err ->
                    errorMsg = err.message ?: "Could not load MojaFlix home"
                    isLoading = false
                }
        }
    }

    fun loadCategoryTab(tab: CategoryTab, pushStack: Boolean = false) {
        sidebarOpen = false
        activeColumnIndex = 1
        if (tab.id == "home") {
            loadCuratedHome()
            return
        }
        activeTabId = tab.id
        viewMode = "browse"
        isLoading = true
        errorMsg = null
        if (!pushStack) {
            urlStack = listOf(tab.url)
        } else if (urlStack.lastOrNull() != tab.url) {
            urlStack = urlStack + tab.url
        }
        scope.launch {
            runCatching { repo.browseDirectory(tab.url, tab.name) }
                .onSuccess { data ->
                    val nonSubDirs = data.folders.filter { !it.rawName.matches(Regex("^(subs?|subtitles?)$", RegexOption.IGNORE_CASE)) }
                    if (pushStack && data.videos.size == 1 && nonSubDirs.isEmpty()) {
                        val vid = data.videos.first()
                        val savedPos = history.find { it.url == vid.url }?.resumePositionMs ?: 0L
                        val allSubs = repo.discoverSubtitlesForVideo(vid.url)
                        urlStack = urlStack.dropLast(1).ifEmpty { listOf(tab.url) }
                        isLoading = false
                        onPlayVideo(vid.copy(resumePositionMs = savedPos), data.videos, 0, allSubs)
                    } else {
                        dirData = data
                        isLoading = false
                    }
                    refreshLists()
                }
                .onFailure { err ->
                    errorMsg = err.message ?: "Could not connect to ISP server"
                    isLoading = false
                }
        }
    }

    fun stepBack() {
        when {
            sidebarOpen -> {
                sidebarOpen = false
                activeColumnIndex = 1
            }
            viewMode == "collection_detail" -> {
                selectedCollection = null
                viewMode = "home_curated"
            }
            viewMode == "watchlist" || viewMode == "search" -> {
                searchQuery = ""
                if (activeTabId == "home") loadCuratedHome() else viewMode = "browse"
            }
            viewMode == "browse" && urlStack.size > 1 -> {
                val popped = urlStack.dropLast(1)
                urlStack = popped
                isLoading = true
                errorMsg = null
                scope.launch {
                    runCatching { repo.browseDirectory(popped.last()) }
                        .onSuccess { dirData = it; isLoading = false }
                        .onFailure { errorMsg = it.message; isLoading = false }
                }
            }
            viewMode == "browse" && activeTabId != "home" -> {
                loadCuratedHome()
            }
        }
    }

    LaunchedEffect(Unit) {
        loadCuratedHome()
    }

    LaunchedEffect(sidebarOpen) {
        if (sidebarOpen) {
            delay(80)
            runCatching { sidebarTopFocus.requestFocus() }
        } else {
            delay(80)
            runCatching { contentStartFocus.requestFocus() }
        }
    }

    BackHandler(enabled = sidebarOpen || viewMode != "home_curated" || urlStack.size > 1) {
        stepBack()
    }

    val horizontalPad = if (isTelevision) 32.dp else 14.dp
    val verticalPad = if (isTelevision) 18.dp else 12.dp
    val minCardWidth = if (isTelevision) 152.dp else 130.dp

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E12))
            .statusBarsPadding()
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (sidebarOpen) {
                                true
                            } else if (activeColumnIndex <= 1) {
                                sidebarOpen = true
                                activeColumnIndex = 0
                                true
                            } else {
                                activeColumnIndex = (activeColumnIndex - 1).coerceAtLeast(1)
                                false
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (sidebarOpen) {
                                sidebarOpen = false
                                activeColumnIndex = 1
                                true
                            } else {
                                activeColumnIndex += 1
                                false
                            }
                        }
                        else -> false
                    }
                } else false
            }
    ) {
        AnimatedVisibility(
            visible = sidebarOpen,
            enter = expandHorizontally(),
            exit = shrinkHorizontally()
        ) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp),
                modifier = Modifier
                    .width(if (isTelevision) 225.dp else 205.dp)
                    .fillMaxHeight()
                    .background(Color(0xFF13131A))
            ) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 10.dp, start = 4.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(Color(0xFFE50914))
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = "MojaFlix",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp
                        )
                    }
                }

                item {
                    val favLabel = if (watchlist.isNotEmpty()) "My List (${watchlist.size})" else "My List"
                    CinemaActionButton(
                        text = favLabel,
                        icon = Icons.Rounded.Bookmarks,
                        isSelected = viewMode == "watchlist",
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(sidebarTopFocus),
                        onClick = {
                            sidebarOpen = false
                            activeColumnIndex = 1
                            refreshLists()
                            viewMode = "watchlist"
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                }

                items(repo.categories, key = { it.id }) { cat ->
                    val isSelected = (viewMode == "home_curated" && cat.id == "home") ||
                        (viewMode == "browse" && activeTabId == cat.id)
                    CinemaActionButton(
                        text = cat.name,
                        icon = if (cat.id == "home") Icons.Rounded.Home else Icons.Rounded.Folder,
                        isSelected = isSelected,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { loadCategoryTab(cat, pushStack = false) }
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = horizontalPad, vertical = verticalPad)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (viewMode != "home_curated") {
                        CinemaActionButton(
                            text = "Back",
                            icon = Icons.Rounded.ArrowBack,
                            modifier = Modifier.focusRequester(contentStartFocus),
                            onFocused = { activeColumnIndex = 1 },
                            onClick = { stepBack() }
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .then(if (viewMode == "home_curated") Modifier.focusRequester(contentStartFocus) else Modifier)
                            .clickable { sidebarOpen = !sidebarOpen }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = "Open Menu",
                            tint = Color(0xFFE50914),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "MojaFlix",
                            color = Color.White,
                            fontSize = if (isTelevision) 22.sp else 19.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp
                        )
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { q ->
                        searchQuery = q
                        if (q.length >= 2) {
                            viewMode = "search"
                            isLoading = true
                            scope.launch {
                                searchResults = repo.searchGlobal(q)
                                isLoading = false
                            }
                        } else if (q.isEmpty() && viewMode == "search") {
                            loadCuratedHome()
                        }
                    },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.Gray) },
                    placeholder = { Text("Search movies & series...", color = Color.Gray, fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFFE50914),
                        unfocusedBorderColor = Color(0xFF2B2B35)
                    ),
                    modifier = Modifier
                        .widthIn(min = 150.dp, max = 250.dp)
                        .height(50.dp)
                )
            }

            Spacer(Modifier.height(14.dp))

            when {
                isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = Color(0xFFE50914))
                            Text("Loading MojaFlix...", color = Color(0xFFA1A1AA), fontSize = 13.sp)
                        }
                    }
                }

                errorMsg != null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Connection Error: $errorMsg", color = Color(0xFFF87171), fontSize = 15.sp)
                            Spacer(Modifier.height(12.dp))
                            CinemaActionButton(
                                text = "Retry",
                                isPrimary = true,
                                onClick = {
                                    if (viewMode == "home_curated") {
                                        loadCuratedHome(forceRefresh = true)
                                    } else {
                                        loadCategoryTab(repo.categories.firstOrNull { it.id == activeTabId } ?: repo.categories.first(), pushStack = true)
                                    }
                                }
                            )
                        }
                    }
                }

                viewMode == "collection_detail" -> {
                    val col = selectedCollection
                    if (col != null) {
                        Text(col.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        MediaGrid(
                            items = col.items,
                            watchlist = watchlist,
                            minCardWidth = minCardWidth,
                            repo = repo,
                            onSelect = { openMediaEntry(it) },
                            onToggleFav = {
                                repo.toggleWatchlist(it)
                                refreshLists()
                            },
                            onColumnChange = { activeColumnIndex = it }
                        )
                    }
                }

                viewMode == "home_curated" -> {
                    val featured = featuredEntry ?: curatedShelves.firstOrNull()?.items?.firstOrNull()
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (featured != null) {
                            item {
                                HeroSpotlightCard(
                                    entry = featured,
                                    repo = repo,
                                    isFav = watchlist.any { it.url == featured.url },
                                    isTelevision = isTelevision,
                                    onPlay = { openMediaEntry(featured) },
                                    onToggleFav = {
                                        repo.toggleWatchlist(featured)
                                        refreshLists()
                                    },
                                    onColumnChange = { activeColumnIndex = it }
                                )
                            }
                        }

                        if (history.isNotEmpty()) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Continue Watching", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                        CinemaActionButton(
                                            text = "Clear History",
                                            icon = Icons.Rounded.DeleteOutline,
                                            onFocused = { activeColumnIndex = 1 },
                                            onClick = {
                                                repo.clearHistory()
                                                refreshLists()
                                            }
                                        )
                                    }
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        itemsIndexed(history, key = { idx, it -> "hist_${idx}_${it.url}" }) { idx, item ->
                                            Box(modifier = Modifier.width(minCardWidth)) {
                                                PosterCard(
                                                    entry = item,
                                                    repo = repo,
                                                    isFav = watchlist.any { it.url == item.url },
                                                    modifier = Modifier.fillMaxWidth(),
                                                    onFocused = { activeColumnIndex = idx + 1 },
                                                    onClick = { openMediaEntry(item) },
                                                    onToggleFav = {
                                                        repo.toggleWatchlist(item)
                                                        refreshLists()
                                                    }
                                                )
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(6.dp)
                                                        .size(26.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(0xCC000000))
                                                        .clickable {
                                                            repo.removeFromHistory(item.url)
                                                            refreshLists()
                                                        }
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "Remove from history",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        items(curatedShelves, key = { it.id }) { shelf ->
                            ShelfRowSection(
                                title = shelf.title,
                                items = shelf.items,
                                watchlist = watchlist,
                                cardWidth = minCardWidth,
                                isTopTen = shelf.isTopTen,
                                repo = repo,
                                onSelect = { openMediaEntry(it) },
                                onToggleFav = {
                                    repo.toggleWatchlist(it)
                                    refreshLists()
                                },
                                onColumnChange = { activeColumnIndex = it }
                            )
                        }

                        if (franchiseCollections.isNotEmpty()) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Collections", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        itemsIndexed(franchiseCollections, key = { idx, it -> "col_${idx}_${it.id}" }) { idx, col ->
                                            CollectionHubCard(
                                                collection = col,
                                                repo = repo,
                                                modifier = Modifier.width(minCardWidth),
                                                onFocused = { activeColumnIndex = idx + 1 },
                                                onClick = {
                                                    selectedCollection = col
                                                    viewMode = "collection_detail"
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                viewMode == "watchlist" -> {
                    Text("My Watchlist", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    if (watchlist.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Tap ♡ on any poster card to build your MojaFlix Watchlist.", color = Color.Gray)
                        }
                    } else {
                        MediaGrid(
                            items = watchlist,
                            watchlist = watchlist,
                            minCardWidth = minCardWidth,
                            repo = repo,
                            onSelect = { openMediaEntry(it) },
                            onToggleFav = {
                                repo.toggleWatchlist(it)
                                refreshLists()
                            },
                            onColumnChange = { activeColumnIndex = it }
                        )
                    }
                }

                viewMode == "search" -> {
                    val idxNote = if (repo.isIndexingSearch) " (Indexing libraries...)" else ""
                    Text("Search Results$idxNote", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    MediaGrid(
                        items = searchResults,
                        watchlist = watchlist,
                        minCardWidth = minCardWidth,
                        repo = repo,
                        onSelect = { openMediaEntry(it) },
                        onToggleFav = {
                            repo.toggleWatchlist(it)
                            refreshLists()
                        },
                        onColumnChange = { activeColumnIndex = it }
                    )
                }

                else -> {
                    val data = dirData ?: return@Column
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = minCardWidth),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(data.videos.size) { idx ->
                            val vid = data.videos[idx].copy(posterUrl = data.localPoster)
                            val savedPos = history.find { it.url == vid.url }?.resumePositionMs ?: 0L
                            PosterCard(
                                entry = vid.copy(resumePositionMs = savedPos),
                                repo = repo,
                                isFav = watchlist.any { it.url == vid.url },
                                onFocused = { activeColumnIndex = (idx % 6) + 1 },
                                onClick = { openMediaEntry(vid.copy(resumePositionMs = savedPos)) },
                                onToggleFav = {
                                    repo.toggleWatchlist(vid)
                                    refreshLists()
                                }
                            )
                        }
                        itemsIndexed(data.folders, key = { idx, it -> "f_${idx}_${it.url}" }) { idx, folder ->
                            PosterCard(
                                entry = folder,
                                repo = repo,
                                isFav = watchlist.any { it.url == folder.url },
                                onFocused = { activeColumnIndex = (idx % 6) + 1 },
                                onClick = { openMediaEntry(folder) },
                                onToggleFav = {
                                    if (!folder.isNav) {
                                        repo.toggleWatchlist(folder)
                                        refreshLists()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionHubCard(
    collection: FranchiseCollectionItem,
    repo: DhakaFlixRepository,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val lead = collection.items.firstOrNull()
    var poster by remember(collection.id) { mutableStateOf(lead?.posterUrl) }
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (isFocused) 1.06f else 1f, label = "colZoom")

    LaunchedEffect(collection.id) {
        if (poster == null && lead != null) {
            poster = repo.fetchPosterUrl(lead.searchTitle, lead.year)
        }
    }

    Box(
        modifier = modifier
            .aspectRatio(0.72f)
            .scale(scale)
            .onFocusChanged { state ->
                isFocused = state.isFocused
                if (state.isFocused) onFocused?.invoke()
            }
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF281216), Color(0xFF14141A))))
            .border(
                width = if (isFocused) 3.dp else 1.dp,
                color = if (isFocused) Color(0xFFE50914) else Color(0x22FFFFFF),
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
    ) {
        if (!poster.isNullOrEmpty()) {
            AsyncImage(
                model = poster,
                contentDescription = collection.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0xBB0D0D12), Color(0xF809090C))))
        )
        Text(
            text = "${collection.items.size} titles",
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Color(0xFFE50914))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
        Column(modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(
                text = collection.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "COLLECTION",
                color = Color(0xFFFF6B72),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
private fun HeroSpotlightCard(
    entry: MediaEntry,
    repo: DhakaFlixRepository,
    isFav: Boolean,
    isTelevision: Boolean,
    onPlay: () -> Unit,
    onToggleFav: () -> Unit,
    onColumnChange: (Int) -> Unit
) {
    var poster by remember(entry.url) { mutableStateOf(entry.posterUrl) }
    LaunchedEffect(entry.url) {
        if (poster == null) poster = repo.fetchPosterUrl(entry.searchTitle, entry.year)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isTelevision) 230.dp else 180.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF1D1014), Color(0xFF14141B))))
            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(16.dp))
            .padding(20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (!poster.isNullOrEmpty()) {
                AsyncImage(
                    model = poster,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxHeight()
                        .aspectRatio(0.68f)
                        .clip(RoundedCornerShape(10.dp))
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = "FEATURED ON MOJAFLIX",
                    color = Color(0xFFE50914),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = entry.title,
                    color = Color.White,
                    fontSize = if (isTelevision) 23.sp else 18.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(entry.categoryName, entry.year, entry.resolution).joinToString(" • ")
                if (meta.isNotEmpty()) {
                    Text(text = meta, color = Color(0xFFB4B4BE), fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                    CinemaActionButton(
                        text = "Watch Now",
                        icon = Icons.Rounded.PlayArrow,
                        isPrimary = true,
                        onFocused = { onColumnChange(1) },
                        onClick = onPlay
                    )
                    CinemaActionButton(
                        text = if (isFav) "In My List" else "My List",
                        icon = if (isFav) Icons.Rounded.Check else Icons.Rounded.BookmarkAdd,
                        isSelected = isFav,
                        onFocused = { onColumnChange(2) },
                        onClick = onToggleFav
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfRowSection(
    title: String,
    items: List<MediaEntry>,
    watchlist: List<MediaEntry>,
    cardWidth: Dp,
    repo: DhakaFlixRepository,
    isTopTen: Boolean = false,
    onSelect: (MediaEntry) -> Unit,
    onToggleFav: (MediaEntry) -> Unit,
    onColumnChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(items, key = { idx, it -> "${title}_${idx}_${it.url}" }) { idx, item ->
                PosterCard(
                    entry = item,
                    repo = repo,
                    isFav = watchlist.any { it.url == item.url },
                    rankNumber = if (isTopTen) idx + 1 else null,
                    modifier = Modifier.width(cardWidth),
                    onFocused = { onColumnChange(idx + 1) },
                    onClick = { onSelect(item) },
                    onToggleFav = { onToggleFav(item) }
                )
            }
        }
    }
}

@Composable
private fun MediaGrid(
    items: List<MediaEntry>,
    watchlist: List<MediaEntry>,
    minCardWidth: Dp,
    repo: DhakaFlixRepository,
    onSelect: (MediaEntry) -> Unit,
    onToggleFav: (MediaEntry) -> Unit,
    onColumnChange: (Int) -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = minCardWidth),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(items, key = { idx, it -> "grid_${idx}_${it.url}" }) { idx, item ->
            PosterCard(
                entry = item,
                repo = repo,
                isFav = watchlist.any { it.url == item.url },
                onFocused = { onColumnChange((idx % 6) + 1) },
                onClick = { onSelect(item) },
                onToggleFav = { onToggleFav(item) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    entry: MediaEntry,
    repo: DhakaFlixRepository,
    isFav: Boolean,
    rankNumber: Int? = null,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit,
    onToggleFav: () -> Unit
) {
    var poster by remember(entry.url) { mutableStateOf(entry.posterUrl) }
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (isFocused) 1.07f else 1f, label = "cardZoom")

    LaunchedEffect(entry.url) {
        if (poster == null && !entry.isNav) {
            poster = repo.fetchPosterUrl(entry.searchTitle, entry.year)
        }
    }

    Box(
        modifier = modifier
            .aspectRatio(if (entry.isNav) 1.45f else 0.68f)
            .scale(scale)
            .onFocusChanged { state ->
                isFocused = state.isFocused
                if (state.isFocused) onFocused?.invoke()
            }
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF282832), Color(0xFF16161B))))
            .border(
                width = if (isFocused) 3.dp else 1.dp,
                color = if (isFocused) Color(0xFFE50914) else Color(0x1FFFFFFF),
                shape = RoundedCornerShape(12.dp)
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = { if (!entry.isNav) onToggleFav() }
            )
    ) {
        if (!poster.isNullOrEmpty()) {
            val ctx = LocalContext.current
            val imgReq = remember(poster) {
                ImageRequest.Builder(ctx)
                    .data(poster)
                    .size(260, 380)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imgReq,
                contentDescription = entry.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA0D0D10), Color(0xF509090B))))
        )

        if (rankNumber != null) {
            Text(
                text = "#$rankNumber",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFE50914))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        } else if (!entry.isNav) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color(0xAA000000))
                    .clickable(onClick = onToggleFav)
            ) {
                Text(
                    text = if (isFav) "♥" else "♡",
                    color = if (isFav) Color(0xFFE50914) else Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        entry.resolution?.let { res ->
            Text(
                text = res,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFFE50914))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        Column(modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(
                text = if (entry.isNav) "📁 ${entry.title}" else entry.title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val meta = listOfNotNull(entry.year, if (entry.dualAudio) "Dual Audio" else null).joinToString(" • ")
            if (meta.isNotEmpty()) {
                Text(text = meta, color = Color(0xFFB4B4BE), fontSize = 11.sp, maxLines = 1)
            }
        }

        if (entry.resumePositionMs > 0 && entry.durationMs > 0) {
            val pct = (entry.resumePositionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0.04f, 0.98f)
            Box(
                modifier = Modifier.fillMaxWidth().height(4.dp).background(Color(0x55FFFFFF)).align(Alignment.BottomCenter)
            ) {
                Box(modifier = Modifier.fillMaxWidth(pct).fillMaxHeight().background(Color(0xFFE50914)))
            }
        }
    }
}
