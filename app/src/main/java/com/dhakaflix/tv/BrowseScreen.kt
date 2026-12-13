package com.dhakaflix.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import android.view.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun CinemaActionButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    isSelected: Boolean = false,
    isPrimary: Boolean = false,
    modifier: Modifier = Modifier,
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
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                    (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                     event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER ||
                     event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 9.dp)
    ) {
        if (icon != null) {
            androidx.compose.material3.Icon(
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

    var activeTabId by remember { mutableStateOf("home") }
    var urlStack by remember { mutableStateOf(listOf(repo.categories.first().url)) }
    val currentUrl = urlStack.last()

    var viewMode by remember { mutableStateOf("browse") }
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

    fun loadUrl(targetUrl: String, pushStack: Boolean = true) {
        viewMode = "browse"
        isLoading = true
        errorMsg = null
        if (pushStack && urlStack.lastOrNull() != targetUrl) {
            urlStack = urlStack + targetUrl
        }
        scope.launch {
            runCatching { repo.browseDirectory(targetUrl) }
                .onSuccess { data ->
                    val nonSubDirs = data.folders.filter { !it.rawName.matches(Regex("^(subs?|subtitles?)$", RegexOption.IGNORE_CASE)) }
                    if (pushStack && data.videos.size == 1 && nonSubDirs.isEmpty()) {
                        val vid = data.videos.first()
                        val savedPos = history.find { it.url == vid.url }?.resumePositionMs ?: 0L
                        val allSubs = repo.discoverSubtitlesForVideo(vid.url)
                        urlStack = urlStack.dropLast(1).ifEmpty { listOf(targetUrl) }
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
        if (viewMode != "browse") {
            viewMode = "browse"
            searchQuery = ""
        } else if (urlStack.size > 1) {
            val popped = urlStack.dropLast(1)
            urlStack = popped
            loadUrl(popped.last(), pushStack = false)
        }
    }

    LaunchedEffect(Unit) {
        loadUrl(repo.categories.first().url, pushStack = false)
    }

    BackHandler(enabled = urlStack.size > 1 || viewMode != "browse") {
        stepBack()
    }

    val horizontalPad = if (isTelevision) 36.dp else 16.dp
    val verticalPad = if (isTelevision) 22.dp else 14.dp
    val minCardWidth = if (isTelevision) 155.dp else 135.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF111113))
            .statusBarsPadding()
            .padding(horizontal = horizontalPad, vertical = verticalPad)
    ) {
        // Brand + Search Header (Responsive for both narrow Phones & wide TVs)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (urlStack.size > 1 || viewMode != "browse") {
                    CinemaActionButton(text = "← Back", onClick = { stepBack() })
                }
                Text(
                    text = "DHAKA-FLIX",
                    color = Color(0xFFE50914),
                    fontSize = if (isTelevision) 24.sp else 20.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.clickable {
                        activeTabId = "home"
                        urlStack = listOf(repo.categories.first().url)
                        loadUrl(repo.categories.first().url, pushStack = false)
                    }
                )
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
                    } else if (q.isEmpty()) {
                        viewMode = "browse"
                    }
                },
                placeholder = { Text("Search movies...", color = Color.Gray, fontSize = 13.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = Color(0xFFE50914),
                    unfocusedBorderColor = Color(0xFF33333C)
                ),
                modifier = Modifier
                    .widthIn(min = 150.dp, max = 250.dp)
                    .height(50.dp)
            )
        }

        Spacer(Modifier.height(10.dp))

        // Scrollable Category Pills (Works with Touch Swipe & D-Pad Left/Right)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(repo.categories) { cat ->
                val isSelected = viewMode == "browse" && activeTabId == cat.id
                CinemaActionButton(
                    text = cat.name,
                    isSelected = isSelected,
                    onClick = {
                        activeTabId = cat.id
                        urlStack = listOf(cat.url)
                        loadUrl(cat.url, pushStack = false)
                    }
                )
            }

            item {
                val favCount = watchlist.size
                val label = if (favCount > 0) "♥ My List ($favCount)" else "♥ My List"
                CinemaActionButton(
                    text = label,
                    isSelected = viewMode == "watchlist",
                    onClick = {
                        refreshLists()
                        viewMode = "watchlist"
                    }
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        when {
            isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFFE50914))
                }
            }

            errorMsg != null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("ISP Connection Error: $errorMsg", color = Color(0xFFF87171), fontSize = 15.sp)
                        Spacer(Modifier.height(12.dp))
                        CinemaActionButton(
                            text = "Retry Connection",
                            isPrimary = true,
                            onClick = { loadUrl(currentUrl, pushStack = false) }
                        )
                    }
                }
            }

            viewMode == "watchlist" -> {
                Text("My Saved Watchlist", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                if (watchlist.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Your Watchlist is empty. Tap ♡ or long-press any movie card to save it!", color = Color.Gray)
                    }
                } else {
                    MediaGrid(
                        items = watchlist,
                        watchlist = watchlist,
                        minCardWidth = minCardWidth,
                        repo = repo,
                        onSelect = { item ->
                            if (item.isVideo) {
                                scope.launch {
                                    val subs = repo.discoverSubtitlesForVideo(item.url)
                                    val saved = history.find { it.url == item.url }?.resumePositionMs ?: 0L
                                    onPlayVideo(item.copy(resumePositionMs = saved), listOf(item), 0, subs)
                                }
                            } else {
                                loadUrl(item.url, pushStack = true)
                            }
                        },
                        onToggleFav = { item ->
                            repo.toggleWatchlist(item)
                            refreshLists()
                        }
                    )
                }
            }

            viewMode == "search" -> {
                val idxNote = if (repo.isIndexingSearch) " (Scanning folders...)" else ""
                Text("Global Search Results$idxNote", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                MediaGrid(
                    items = searchResults,
                    watchlist = watchlist,
                    minCardWidth = minCardWidth,
                    repo = repo,
                    onSelect = { item ->
                        if (item.isVideo) {
                            scope.launch {
                                val subs = repo.discoverSubtitlesForVideo(item.url)
                                onPlayVideo(item, listOf(item), 0, subs)
                            }
                        } else {
                            loadUrl(item.url, pushStack = true)
                        }
                    },
                    onToggleFav = { item ->
                        repo.toggleWatchlist(item)
                        refreshLists()
                    }
                )
            }

            else -> {
                val data = dirData ?: return@Column
                val isRootCategory = repo.categories.any { it.url == data.currentUrl }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = minCardWidth),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (isRootCategory && history.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                                ) {
                                    Text("Continue Watching", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                    CinemaActionButton(
                                        text = "Clear History",
                                        onClick = {
                                            repo.clearHistory()
                                            refreshLists()
                                        }
                                    )
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    items(history, key = { "hist_${it.url}" }) { h ->
                                        PosterCard(
                                            entry = h,
                                            repo = repo,
                                            isFav = watchlist.any { it.url == h.url },
                                            modifier = Modifier.width(minCardWidth),
                                            onClick = {
                                                scope.launch {
                                                    val subs = repo.discoverSubtitlesForVideo(h.url)
                                                    onPlayVideo(h, listOf(h), 0, subs)
                                                }
                                            },
                                            onToggleFav = {
                                                repo.toggleWatchlist(h)
                                                refreshLists()
                                            }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }

                    if (data.videos.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("Playable Movies & Episodes", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                        items(data.videos.size) { idx ->
                            val vid = data.videos[idx].copy(posterUrl = data.localPoster)
                            val savedPos = history.find { it.url == vid.url }?.resumePositionMs ?: 0L
                            PosterCard(
                                entry = vid.copy(resumePositionMs = savedPos),
                                repo = repo,
                                isFav = watchlist.any { it.url == vid.url },
                                onClick = {
                                    scope.launch {
                                        val subs = repo.discoverSubtitlesForVideo(vid.url)
                                        onPlayVideo(vid.copy(resumePositionMs = savedPos), data.videos, idx, subs)
                                    }
                                },
                                onToggleFav = {
                                    repo.toggleWatchlist(vid)
                                    refreshLists()
                                }
                            )
                        }
                    }

                    if (data.folders.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("Movies, Series & Directories", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                        items(data.folders, key = { it.url }) { folder ->
                            PosterCard(
                                entry = folder,
                                repo = repo,
                                isFav = watchlist.any { it.url == folder.url },
                                onClick = { loadUrl(folder.url, pushStack = true) },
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
private fun MediaGrid(
    items: List<MediaEntry>,
    watchlist: List<MediaEntry>,
    minCardWidth: androidx.compose.ui.unit.Dp,
    repo: DhakaFlixRepository,
    onSelect: (MediaEntry) -> Unit,
    onToggleFav: (MediaEntry) -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = minCardWidth),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items, key = { it.url }) { item ->
            PosterCard(
                entry = item,
                repo = repo,
                isFav = watchlist.any { it.url == item.url },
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
    modifier: Modifier = Modifier,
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
            .onFocusChanged { isFocused = it.isFocused }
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
            AsyncImage(
                model = poster,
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

        // Top-Left Touch-Friendly Favorite Heart Button (for Phones!)
        if (!entry.isNav) {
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

        // Top-Right Resolution Badge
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
