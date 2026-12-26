@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
package com.example.releasetracker

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.ui.platform.LocalContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

object AppCache {
    val movieFormats = ConcurrentHashMap<Int, Triple<String, String, String?>>()
    val dvdSiteCache = ConcurrentHashMap<String, Pair<String?, String?>>()
    val imdbPosterCache = ConcurrentHashMap<String, String>()
    val tvDetailsCache = ConcurrentHashMap<Int, TvDetailsResponse>()
    val tvSeasonCache = ConcurrentHashMap<String, List<EpisodeInfo>>()
    val trailerCache = ConcurrentHashMap<String, String>()
    val netSemaphore = Semaphore(6)
}


suspend fun fetchDvdReleaseDatesSite(title: String, year: String?): Pair<String?, String?> = AppCache.dvdSiteCache[title] ?: AppCache.netSemaphore.withPermit { withContext(Dispatchers.IO) {
    try {
        val base = "https://www.dvdsreleasedates.com"
        val ddg = "https://html.duckduckgo.com/html/?q="
        val slug = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        var movieUrl: String? = null

        for (searchUrl in listOf("$base/search.php?q=${URLEncoder.encode(title, "UTF-8")}", "$ddg${URLEncoder.encode("site:https://dvdsreleasedates.com $title", "UTF-8")}")) {
            try {
                val c = (URL(searchUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    connectTimeout = 4500; readTimeout = 4500
                }
                val html = c.inputStream.bufferedReader().readText()
                val exact = Regex("(?:https?://www\\.dvdsreleasedates\\.com)?(/movies/\\d+/$slug[^\"&\\s]*)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
                val anyMovie = Regex("(?:https?://www\\.dvdsreleasedates\\.com)?(/movies/\\d+/[^\"&\\s]+)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
                val path = exact ?: anyMovie
                if (path != null) { movieUrl = "$base$path"; break }
            } catch (_: Exception) {}
        }

        val target = movieUrl ?: return@withContext Pair(null, null)
        val mc = (URL(target).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
            connectTimeout = 4500; readTimeout = 4500
        }
        val plain = mc.inputStream.bufferedReader().readText().replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ")
        val dp = "(January|February|March|April|May|June|July|August|September|October|November|December)\\s+(\\d{1,2}),\\s+(202[5-9])"
        fun parse(r: Regex): String? {
            val m = r.find(plain) ?: return null
            val raw = "${m.groupValues[1].lowercase().replaceFirstChar { it.uppercase() }} ${m.groupValues[2]}, ${m.groupValues[3]}"
            return try { LocalDate.parse(raw, DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH)).toString() } catch (_: Exception) { null }
        }
        val dig = parse(Regex("Digital HD\\s+Release Date\\s+$dp", RegexOption.IGNORE_CASE))
            ?: parse(Regex("available on Digital HD[^.]{0,80}on\\s+$dp", RegexOption.IGNORE_CASE))
        val blu = parse(Regex("Blu-ray(?: \\+ Digital)?(?:\\s+UPC:[^R]+)?\\s+Release Date\\s+$dp", RegexOption.IGNORE_CASE))
            ?: parse(Regex("DVD(?:\\s+UPC:[^R]+)?\\s+Release Date\\s+$dp", RegexOption.IGNORE_CASE))
        Pair(dig, blu).also { AppCache.dvdSiteCache[title] = it }
    } catch (_: Exception) { Pair(null, null) }
} }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val colors = darkColorScheme(background = Color(0xFF0F172A), surface = Color(0xFF1E293B), primary = Color(0xFF22D3EE), secondary = Color(0xFFFACC15))
            MaterialTheme(colorScheme = colors) { ReleaseCalendarApp(intent?.data?.getQueryParameter("session_id")) }
        }
    }
}

fun findEarliestFormatRelease(results: List<CountryRelease>, typeCode: Int): Pair<String?, String?> {
    val asiaCodes = setOf("JP", "KR", "IN", "CN", "HK", "TW", "SG")
    val digitalNotes = listOf("digital", "vod", "amazon", "apple", "sky", "netflix", "prime", "streaming", "hulu", "max", "disney")
    val allEntries = results.flatMap { c ->
        c.release_dates.filter { it.release_date.length >= 10 }.map { entry ->
            val noteLower = entry.note.orEmpty().lowercase()
            val matchesType = entry.type == typeCode || (typeCode == 4 && (entry.type == 6 || digitalNotes.any { noteLower.contains(it) }))
            if (matchesType) Triple(entry.release_date.take(10), c.iso_3166_1, entry.type) else null
        }.filterNotNull()
    }.sortedWith(compareBy({ it.first }, { if (it.second == "GB") 0 else if (it.second == "US") 1 else 2 }))

    val best = allEntries.firstOrNull() ?: return Pair(null, null)
    val tag = when { best.second == "GB" -> null; best.second in asiaCodes -> "Asia"; else -> best.second }
    return Pair(best.first, formatUkDate(best.first) + (tag?.let { " ($it)" } ?: ""))
}
suspend fun enrichMoviesWithFormats(apiKey: String, movies: List<MediaItem>, preferDigital: Boolean = false, preferUkCinema: Boolean = false): List<MediaItem> = coroutineScope {
    movies.map { item ->
        async {
            if (item.first_air_date != null && item.release_date == null) return@async item
            try {
                val res = TmdbClient.api.getMovieReleaseDates(movieId = item.id, apiKey = apiKey)
                val rawUk = res.results.find { it.iso_3166_1 == "GB" }?.release_dates?.firstOrNull { (it.type == 3 || it.type == 2) && it.release_date.length >= 10 }?.release_date?.take(10)
                var (rawDig, fmtDig) = findEarliestFormatRelease(res.results, 4)
                var (rawBlu, fmtBlu) = findEarliestFormatRelease(res.results, 5)
                if (rawDig == null || rawBlu == null) {
                    val (sDig, sBlu) = fetchDvdReleaseDatesSite(item.displayTitle, item.release_date)
                    if (rawDig == null && sDig != null) { rawDig = sDig; fmtDig = "${formatUkDate(sDig)} (VOD)" }
                    if (rawBlu == null && sBlu != null) { rawBlu = sBlu; fmtBlu = "${formatUkDate(sBlu)} (US)" }
                }
                val override = when { preferDigital -> rawDig ?: "9999-99-99"; preferUkCinema -> rawUk ?: "9999-99-99"; else -> null }
                item.copy(digitalDate = fmtDig ?: "TBA", blurayDate = fmtBlu ?: "TBA", overrideSortDate = override)
            } catch (_: Exception) { item.copy(overrideSortDate = if (preferDigital || preferUkCinema) "9999-99-99" else null) }
        }
    }.awaitAll()
}

suspend fun enrichTvReleases(apiKey: String, shows: List<MediaItem>, startDate: String, endDate: String): List<MediaItem> = coroutineScope {
    shows.map { item ->
        async {
            val firstAir = item.first_air_date.orEmpty()
            val isNewSeries = firstAir in startDate..endDate
            val isCats = item.displayTitle.contains("8 Out of 10 Cats", ignoreCase = true)
            try {
                val d = TmdbClient.api.getTvDetails(tvId = item.id, apiKey = apiKey)
                val targetSeason = d.seasons?.filter { it.season_number > 0 }?.maxByOrNull { it.season_number }
                val seasonEps = if (targetSeason != null) {
                    try { TmdbClient.api.getTvSeasonDetails(item.id, targetSeason.season_number, apiKey).episodes.orEmpty() } catch (_: Exception) { emptyList() }
                } else emptyList()
                val specialEps = if (isCats && d.seasons?.any { it.season_number == 0 } == true) {
                    try { TmdbClient.api.getTvSeasonDetails(item.id, 0, apiKey).episodes.orEmpty() } catch (_: Exception) { emptyList() }
                } else emptyList()

                val all = seasonEps + specialEps + listOfNotNull(d.next_episode_to_air, d.last_episode_to_air)
                val ep = all.firstOrNull { it.air_date != null && it.air_date in startDate..endDate && (it.season_number == 0 || it.episode_number == 1 || it.episode_type == "finale") }
                    ?: all.firstOrNull { it.air_date != null && it.air_date in startDate..endDate }

                val sNum = ep?.season_number ?: if (isNewSeries) 1 else null
                val eNum = ep?.episode_number ?: if (isNewSeries) 1 else null
                val epLabel = when {
                    sNum == 0 && eNum != null -> "Special E$eNum"
                    sNum != null && eNum != null -> "S$sNum E$eNum"
                    else -> null
                }
                val isFinale = ep?.episode_type == "finale" && (eNum ?: 0) in 2..30

                val bestTvPoster = item.poster_path ?: d.poster_path ?: targetSeason?.poster_path ?: ep?.still_path ?: item.backdrop_path ?: d.backdrop_path ?: try {
                    val imgs = TmdbClient.api.getTvImages(item.id, apiKey)
                    (imgs.posters.firstOrNull() ?: imgs.backdrops.firstOrNull())?.file_path
                } catch (_: Exception) { null }
                when {
                    isCats && ep != null -> item.copy(tvStatusBadge = if (sNum == 0) "SPECIAL" else if (eNum == 1) "RETURNING" else null, tvEpisodeLabel = epLabel, isSeasonFinale = isFinale, overrideSortDate = ep.air_date, overridePosterPath = bestTvPoster)
                    isNewSeries && (sNum == null || sNum == 1) && (eNum == null || eNum == 1) -> item.copy(tvStatusBadge = "NEW", tvEpisodeLabel = epLabel ?: "S1 E1", isSeasonFinale = isFinale, overrideSortDate = ep?.air_date ?: firstAir, overridePosterPath = bestTvPoster)
                    ep != null && (eNum == 1 || isFinale) -> item.copy(tvStatusBadge = if (eNum == 1 && (sNum ?: 1) > 1) "RETURNING" else if (eNum == 1 && sNum == 1) "NEW" else null, tvEpisodeLabel = epLabel, isSeasonFinale = isFinale, overrideSortDate = ep.air_date, overridePosterPath = bestTvPoster)
                    else -> null
                }
            } catch (_: Exception) {
                if (isNewSeries) item.copy(tvStatusBadge = "NEW", tvEpisodeLabel = "S1 E1", overrideSortDate = firstAir) else null
            }
        }
    }.awaitAll().filterNotNull()
}

@Composable
fun ReleaseCalendarApp(initialSessionId: String? = null) {
    val apiKey = BuildConfig.TMDB_API_KEY
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val rollingMonths = remember { val c = YearMonth.now(); listOf(c, c.plusMonths(1), c.plusMonths(2)) }
    var selectedMonth by remember { mutableStateOf(rollingMonths.first()) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedProvider by remember { mutableStateOf(StreamingProvider.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var isPro by remember { mutableStateOf(TrialManager.hasProAccess(context)) }
    var lockedFeature by remember { mutableStateOf<String?>(null) }
    var showBackupSheet by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(initialSessionId) {
        TrialManager.init(context)
        isPro = TrialManager.hasProAccess(context)
        if (!initialSessionId.isNullOrBlank() && !TrialManager.isUnlocked(context)) {
            val (ok, msg) = TrialManager.verifySession(context, initialSessionId)
            isPro = TrialManager.hasProAccess(context)
            banner = msg
        }
    }
    fun requirePro(n: String, a: () -> Unit) { if (TrialManager.hasProAccess(context)) a() else lockedFeature = n }
    var watchlist by remember { mutableStateOf(WatchlistStore.load(context)) }
    var selectedItem by remember { mutableStateOf<MediaItem?>(null) }
    var itemsList by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var boxingEvents by remember { mutableStateOf(BoxingRepository.fallbackEvents) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val tabs = listOf("UK Cinema", "Digital VOD", "US TV", "UK TV", "Watchlist", "Boxing PPV")
    val monthFmt = remember { DateTimeFormatter.ofPattern("MMM yyyy") }
    val bmcUrl = "https://www.buymeacoffee.com/Marcus650807"
    LaunchedEffect(selectedMonth, selectedTab, selectedProvider, searchQuery, isSearchActive, refreshTrigger) {
        if (selectedTab == 4 && !isSearchActive) { isLoading = false; errorMessage = null; itemsList = watchlist.sortedBy { it.rawSortDate }; return@LaunchedEffect }
        isLoading = true; errorMessage = null
        try {
            if (isSearchActive && searchQuery.isNotBlank()) {
                delay(350)
                val res = TmdbClient.api.searchMedia(apiKey = apiKey, query = searchQuery.trim())
                itemsList = enrichMoviesWithFormats(apiKey, res.results.filter { it.media_type == "movie" || it.media_type == "tv" || it.media_type == null })
            } else {
                val lookback = if (selectedTab == 0) LocalDate.now().minusWeeks(3) else LocalDate.now().minusDays(2)
                val mStart = selectedMonth.atDay(1)
                val start = if (selectedMonth == YearMonth.now() && lookback.isAfter(mStart)) lookback.toString() else mStart.toString()
                val end = selectedMonth.atEndOfMonth().toString()
                when (selectedTab) {
                    0 -> {
                        val c = (1..3).flatMap { TmdbClient.api.getUkCinemaMovies(apiKey, startDate = start, endDate = end, page = it).results }.distinctBy { it.id }
                        itemsList = enrichMoviesWithFormats(apiKey, c, preferUkCinema = true).filter { it.rawSortDate in start..end || it.rawSortDate == "9999-99-99" }.sortedBy { it.rawSortDate }
                    }
                    1 -> {
                        val regs = when { selectedProvider == StreamingProvider.ALL -> listOf("GB", "US"); selectedProvider.watchRegion == "GB" -> listOf("GB"); selectedProvider.isUk -> listOf("GB", "US"); else -> listOf("US") }
                        val direct = regs.flatMap { r -> (1..2).flatMap { p -> TmdbClient.api.getUsDigitalMovies(apiKey, region = r, watchRegion = r, providerId = selectedProvider.tmdbId, monetizationTypes = if (selectedProvider.tmdbId != null) "flatrate|rent|buy" else null, startDate = start, endDate = end, page = p).results } }
                        val pvod = if (selectedProvider == StreamingProvider.ALL) listOf("GB", "US").flatMap { r -> (1..2).flatMap { p -> TmdbClient.api.getUkCinemaMovies(apiKey, region = r, startDate = selectedMonth.minusMonths(2).atDay(1).toString(), endDate = selectedMonth.atDay(1).minusDays(1).toString(), page = p).results } } else emptyList()
                        itemsList = enrichMoviesWithFormats(apiKey, (direct + pvod).distinctBy { it.id }, preferDigital = true).filter { it.rawSortDate in start..end }.sortedBy { it.rawSortDate }
                    }
                    else -> {
                        val isUk = selectedTab == 3
                        val disc = (1..4).flatMap { TmdbClient.api.getTvPremieres(apiKey, watchRegion = if (isUk) "GB" else selectedProvider.watchRegion, originCountry = if (isUk) "GB" else "US", providerId = selectedProvider.tmdbId, startDate = start, endDate = end, page = it).results }
                        val cats = if (isUk || selectedProvider == StreamingProvider.ALL || selectedProvider == StreamingProvider.SKY) (TmdbClient.api.searchMedia(apiKey, "8 Out of 10 Cats").results + TmdbClient.api.searchMedia(apiKey, "8 Out of 10 Cats Does Countdown").results).filter { it.media_type == "tv" || it.first_air_date != null } else emptyList()
                        val blocked = setOf(10763, 10764, 10766, 10767)
                        val soaps = setOf("emmerdale", "eastenders", "coronation street", "hollyoaks", "casualty", "doctors", "neighbours", "home and away")
                        val c = (disc + cats).distinctBy { it.id }.filter { s -> val t = s.displayTitle.lowercase(); t.contains("8 out of 10 cats") || (soaps.none { t.contains(it) } && s.genre_ids.none { it in blocked }) }
                        val bfqPoster = if (isUk && start <= "2026-12-26" && end >= "2026-12-26") runCatching { TmdbClient.api.searchMedia(apiKey, "Big Fat Quiz").results.firstOrNull { !it.poster_path.isNullOrBlank() }?.poster_path }.getOrNull() else null
                        val bfq = if (isUk && start <= "2026-12-26" && end >= "2026-12-26") listOf(
                            MediaItem(
                                id = 992026,
                                name = "The Big Fat Quiz of the Year 2026",
                                poster_path = bfqPoster,
                                first_air_date = "2026-12-26",
                                media_type = "tv",
                                genre_ids = listOf(35),
                                overview = "Jimmy Carr quizzes Richard Ayoade, Katherine Ryan, Roisin Conaty, Phil Wang, Sophie Willan and Sam Campbell on the biggest news, pop culture and viral moments of 2026. Airs Boxing Day at 9:00 PM on Channel 4.",
                                tvStatusBadge = "BOXING DAY SPECIAL",
                                tvEpisodeLabel = "Channel 4 • 9:00 PM",
                                overrideSortDate = "2026-12-26"
                            )
                        ) else emptyList()
                        itemsList = (bfq + enrichTvReleases(apiKey, c, start, end)).sortedBy { it.rawSortDate }
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { errorMessage = e.localizedMessage ?: "Failed to load releases"; itemsList = emptyList() } finally { isLoading = false }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface, titleContentColor = Color.White),
                title = {
                    if (isSearchActive) OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = { Text("Search movies & TV...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    else Row(verticalAlignment = Alignment.CenterVertically) { Text("WatchBeacon", modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { lockedFeature = "Owner Unlock" }), fontWeight = FontWeight.Bold); Spacer(Modifier.width(6.dp)); Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        if (TrialManager.isUnlocked(context)) {
                            Spacer(Modifier.width(6.dp))
                            Surface(color = Color(0xFF065F46), shape = RoundedCornerShape(6.dp)) {
                                Text("PRO", modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color(0xFF34D399))
                            }
                        } }
                },
                actions = {
                    if (isPro && !isSearchActive && selectedTab != 4) {
                    IconButton(onClick = { AppCache.movieFormats.clear(); AppCache.dvdSiteCache.clear(); AppCache.tvDetailsCache.clear(); AppCache.tvSeasonCache.clear(); refreshTrigger++ }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.LightGray) }
                    if (!TrialManager.isUnlocked(context)) {
                        IconButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(bmcUrl))) }) { Icon(Icons.Default.LocalCafe, contentDescription = "Buy Me a Coffee", tint = MaterialTheme.colorScheme.secondary) }
                            }
                    }
                    IconButton(onClick = { showBackupSheet = true }) { Icon(Icons.Default.Settings, contentDescription = "Backup & Pro Settings", tint = Color.LightGray) }
                        IconButton(onClick = { isSearchActive = !isSearchActive; if (!isSearchActive) searchQuery = "" }) { Icon(if (isSearchActive) Icons.Default.Close else Icons.Default.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.primary) }
                }
            )
        }
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad)) {
            if (!isSearchActive) {
                ScrollableTabRow(selectedTabIndex = selectedTab, containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary, edgePadding = 8.dp) {
                    tabs.forEachIndexed { idx, t -> Tab(selected = selectedTab == idx, onClick = { if (idx == 4) requirePro("Watchlist") { selectedTab = idx; selectedProvider = StreamingProvider.ALL } else { selectedTab = idx; selectedProvider = StreamingProvider.ALL } }, text = { Text(if (idx == 4 && watchlist.isNotEmpty()) "$t (${watchlist.size})" else t, fontWeight = FontWeight.SemiBold) }) }
                }
                if (selectedTab != 4 && selectedTab != 5) {
                    LazyRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(rollingMonths) { m -> FilterChip(selected = selectedMonth == m, onClick = { selectedMonth = m }, label = { Text(m.format(monthFmt)) }) }
                        if (selectedMonth == YearMonth.now() && itemsList.isNotEmpty()) {
                            item { AssistChip(onClick = { val today = LocalDate.now().toString(); val i = itemsList.indexOfFirst { it.rawSortDate >= today }.coerceAtLeast(0); scope.launch { listState.animateScrollToItem(i) } }, label = { Text("Jump to Today") }) }
                        }
                    }
                    if (selectedTab != 0 && selectedTab != 5) {
                        val provs = if (selectedTab == 3) StreamingProvider.entries.filter { it.isUk } else StreamingProvider.entries
                        LazyRow(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(provs) { p -> FilterChip(selected = selectedProvider == p, onClick = { selectedProvider = p }, label = { Text(p.label) }) }
                        }
                    }
                }
            }
            if (!isSearchActive && selectedTab != 4 && selectedTab != 5 && selectedMonth == YearMonth.now() && !isLoading) {
                WeekendSpotlightBanner(items = itemsList, watchlist = watchlist, onSelect = { selectedItem = it })
            }
            Box(modifier = Modifier.fillMaxSize()) {
                if (selectedTab == 5) {
                val filteredBoxing = if (searchQuery.isBlank()) boxingEvents else boxingEvents.filter { it.title.contains(searchQuery, true) || it.undercard.contains(searchQuery, true) || it.broadcaster.contains(searchQuery, true) }
                when {
                    isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.primary)
                    errorMessage != null -> Text("Error: $errorMessage", color = MaterialTheme.colorScheme.error, modifier = Modifier.align(Alignment.Center).padding(16.dp))
                    filteredBoxing.isEmpty() -> Text("No Boxing PPV events found.", color = Color.LightGray, modifier = Modifier.align(Alignment.Center).padding(16.dp))
                    else -> {
                        val boxingListState = androidx.compose.foundation.lazy.rememberLazyListState()
                        LaunchedEffect(filteredBoxing.size) {
                            val todayIso = LocalDate.now().toString()
                            val nextIdx = filteredBoxing.indexOfFirst { it.date >= todayIso && it.ukTime != "FINAL RESULT" && !it.title.startsWith("RESULT:") }
                            if (nextIdx > 0) boxingListState.scrollToItem(nextIdx)
                        }
                        LazyColumn(state = boxingListState, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(filteredBoxing, key = { it.id }) { ev ->
                            BoxingEventCard(
                                ev = ev,
                                onCalendar = { requirePro("Calendar Reminders") { BoxingRepository.addFightCalendar(context, ev) } },
                                onTrailer = { requirePro("Official Trailers") { BoxingRepository.openPromoTrailer(context, ev) } },
                                onShare = { requirePro("Release Sharing") { BoxingRepository.shareFight(context, ev) } }
                            )
                        }
                        }
                    }
                }
            } else {
            val active = if (selectedTab == 4 && !isSearchActive) watchlist.sortedBy { it.rawSortDate } else itemsList
                LaunchedEffect(selectedTab, selectedMonth, active.size, isSearchActive) {
                    if (!isSearchActive && active.isNotEmpty()) {
                        val todayIso = LocalDate.now().toString()
                        val idx = if (selectedTab == 4 || selectedMonth == YearMonth.now()) {
                            active.indexOfFirst { it.rawSortDate >= todayIso && it.rawSortDate != "9999-99-99" }
                        } else 0
                        if (idx >= 0) listState.scrollToItem(idx)
                    }
                }
                when {
                    isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.primary)
                    errorMessage != null -> Text("Error: $errorMessage", color = MaterialTheme.colorScheme.error, modifier = Modifier.align(Alignment.Center).padding(16.dp))
                    active.isEmpty() -> Text(if (selectedTab == 4) "Tap the star on any movie or TV show to save it here." else "No releases found.", color = Color.LightGray, modifier = Modifier.align(Alignment.Center).padding(16.dp))
                    else -> LazyColumn(state = listState, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(active, key = { "${it.id}-${it.displayTitle}" }) { item ->
                            MediaReleaseCard(item = item, showAllFormats = selectedTab == 0 || selectedTab == 4 || isSearchActive, isSaved = watchlist.any { it.id == item.id && it.displayTitle == item.displayTitle }, onToggleSave = { requirePro("Watchlist") { watchlist = WatchlistStore.toggle(context, item); WatchlistNotificationPrefs.triggerImmediateCheck(context) } }, onAddCalendar = { requirePro("Calendar Reminders") { WatchlistStore.addToCalendar(context, item) } }, onShare = { requirePro("Release Sharing") { shareRelease(context, item) } }, onOpenDetails = { selectedItem = item })
                        }
                    }
                }
            }
        }
    }
        }
    banner?.let { msg ->
        AlertDialog(onDismissRequest = { banner = null }, title = { Text("WatchBeacon Pro") }, text = { Text(msg) }, confirmButton = { TextButton(onClick = { banner = null }) { Text("OK") } })
    }
    if (showBackupSheet) {
        BackupAndSettingsSheet(
            watchlist = watchlist,
            isPro = isPro,
            onWatchlistUpdated = { watchlist = it },
            onRequestPro = { feat, action -> requirePro(feat, action) },
            onOpenRestorePurchase = { lockedFeature = "Restore Pro Purchase" },
            onDismiss = { showBackupSheet = false }
        )
    }
    lockedFeature?.let { feat ->
        ProUnlockDialog(featureName = feat, onUnlocked = { isPro = true }, onDismiss = { lockedFeature = null })
    }
    selectedItem?.let { current ->
        MediaDetailsSheet(
            item = current,
            apiKey = apiKey,
            isSaved = watchlist.any { it.id == current.id && it.displayTitle == current.displayTitle },
            onToggleSave = { requirePro("Watchlist") { watchlist = WatchlistStore.toggle(context, current); WatchlistNotificationPrefs.triggerImmediateCheck(context) } },
            onAddCalendar = { requirePro("Calendar Reminders") { WatchlistStore.addToCalendar(context, current) } },
            onShare = { requirePro("Release Sharing") { shareRelease(context, current) } },
            onDismiss = { selectedItem = null }
        )
    }
}

@Composable
fun WeekendSpotlightBanner(items: List<MediaItem>, watchlist: List<MediaItem>, onSelect: (MediaItem) -> Unit) {
    val today = LocalDate.now()
    val sunday = today.plusDays((7 - today.dayOfWeek.value).toLong().coerceAtLeast(0))
    val todayIso = today.toString()
    val sunIso = sunday.toString()
    val weekendDrops = remember(items) { items.filter { it.rawSortDate in todayIso..sunIso } }
    val savedHits = remember(weekendDrops, watchlist) {
        weekendDrops.filter { w -> watchlist.any { it.id == w.id && it.displayTitle == w.displayTitle } }
    }
    if (weekendDrops.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("DROPPING TODAY & THIS WEEKEND", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.weight(1f))
                Text("${weekendDrops.size} release${if (weekendDrops.size == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
            }
            if (savedHits.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("Watchlist Alert: ${savedHits.joinToString { it.displayTitle }} drops this week!", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(weekendDrops.take(10), key = { "spot-${it.id}-${it.displayTitle}" }) { drop ->
                    AssistChip(
                        onClick = { onSelect(drop) },
                        label = { Text("${drop.displayTitle} (${drop.displayDate.take(5)})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }
    }
}

@Composable
fun MediaDetailsSheet(item: MediaItem, apiKey: String, isSaved: Boolean, onToggleSave: () -> Unit, onAddCalendar: () -> Unit, onShare: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var trailerKey by remember(item.id) { mutableStateOf<String?>(null) }
    var loadingTrailer by remember(item.id) { mutableStateOf(true) }

    LaunchedEffect(item.id) {
        val mType = if (item.first_air_date != null && item.release_date == null) "tv" else "movie"
        val cacheKey = "$mType-${item.id}"
        val cached = AppCache.trailerCache[cacheKey]
        if (cached != null) {
            trailerKey = cached.ifEmpty { null }
            loadingTrailer = false
            return@LaunchedEffect
        }
        try {
            val vids = TmdbClient.api.getVideos(mType, item.id, apiKey).results
            val yt = vids.firstOrNull { it.site.equals("YouTube", true) && it.type.equals("Trailer", true) && it.official }
                ?: vids.firstOrNull { it.site.equals("YouTube", true) && it.type.equals("Trailer", true) }
                ?: vids.firstOrNull { it.site.equals("YouTube", true) }
            AppCache.trailerCache[cacheKey] = yt?.key ?: ""
            trailerKey = yt?.key
        } catch (_: Exception) {}
        loadingTrailer = false
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(item.displayTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(6.dp))
            if (item.first_air_date == null) {
                Text("Cinema: ${item.displayDate}   •   Digital VOD: ${item.digitalDate ?: "TBA"}   •   Blu-ray: ${item.blurayDate ?: "TBA"}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            } else {
                Text("Air Date: ${item.displayDate}   ${item.tvEpisodeLabel.orEmpty()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(12.dp))
            Text(item.overview.ifBlank { "No synopsis available yet." }, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE2E8F0))
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        trailerKey?.let { key ->
                            val ytUrl = "https://www." + "youtube" + ".com/watch?v=$key"
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ytUrl)))
                        }
                    },
                    enabled = !loadingTrailer && trailerKey != null,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (loadingTrailer) "Finding..." else if (trailerKey != null) "Watch Trailer" else "No Trailer", maxLines = 1, softWrap = false)
                }
                FilledTonalIconButton(onClick = onAddCalendar) { Icon(Icons.Default.EventAvailable, contentDescription = "Calendar") }
                FilledTonalIconButton(onClick = onShare) { Icon(Icons.Default.Share, contentDescription = "Share") }
                FilledTonalIconButton(onClick = onToggleSave) { Icon(if (isSaved) Icons.Default.Star else Icons.Outlined.StarBorder, contentDescription = "Save") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}


@Composable
fun MediaReleaseCard(item: MediaItem, showAllFormats: Boolean = false, isSaved: Boolean = false, onToggleSave: () -> Unit = {}, onAddCalendar: () -> Unit = {}, onShare: () -> Unit = {}, onOpenDetails: () -> Unit = {}) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().clickable { onOpenDetails() }) {
        Row(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            var imgFailed by remember(item.id, item.fullPosterUrl) { mutableStateOf(false) }
            if (item.fullPosterUrl != null && !imgFailed) {
                AsyncImage(
                    model = item.fullPosterUrl,
                    contentDescription = item.displayTitle,
                    contentScale = ContentScale.Crop,
                    onError = { imgFailed = true },
                    modifier = Modifier.size(width = 64.dp, height = 96.dp).clip(RoundedCornerShape(8.dp))
                )
            } else {
                Box(
                    modifier = Modifier.size(width = 64.dp, height = 96.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF334155)).padding(6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.displayTitle,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF94A3B8),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(item.displayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); IconButton(onClick = onShare, modifier = Modifier.size(30.dp)) { Icon(Icons.Default.Share, contentDescription = "Share", tint = Color.LightGray, modifier = Modifier.size(17.dp)) }; IconButton(onClick = onAddCalendar, modifier = Modifier.size(30.dp)) { Icon(Icons.Default.EventAvailable, contentDescription = "Add to Calendar", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }; IconButton(onClick = onToggleSave, modifier = Modifier.size(32.dp)) { Icon(if (isSaved) Icons.Default.Star else Icons.Outlined.StarBorder, contentDescription = "Save", tint = if (isSaved) MaterialTheme.colorScheme.secondary else Color.LightGray, modifier = Modifier.size(20.dp)) } }
                Spacer(modifier = Modifier.height(4.dp))
                if (showAllFormats && item.first_air_date == null) {
                    Text("Cinema: ${item.displayDate}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
                    Text("Digital VOD: ${item.digitalDate ?: "TBA"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    Text("Blu-ray: ${item.blurayDate ?: "TBA"}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8), fontWeight = FontWeight.SemiBold)
                } else {
                    val epSuffix = item.tvEpisodeLabel?.let { " • $it" } ?: ""
                    Text("Release: ${item.displayDate}$epSuffix", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
                    if (item.tvStatusBadge != null || item.isSeasonFinale) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.tvStatusBadge != null) {
                                val badgeColor = if (item.tvStatusBadge == "NEW") Color(0xFFEF4444) else Color(0xFF22C55E)
                                Text(item.tvStatusBadge, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(badgeColor).padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                            if (item.isSeasonFinale) {
                                Text("SEASON FINALE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFFA855F7)).padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
                if (item.overview.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(item.overview, style = MaterialTheme.typography.bodySmall, color = Color.LightGray, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
