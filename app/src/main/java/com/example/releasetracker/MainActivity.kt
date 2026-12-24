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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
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
            MaterialTheme(colorScheme = colors) { ReleaseCalendarApp() }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReleaseCalendarApp() {
    val apiKey = BuildConfig.TMDB_API_KEY
    val context = LocalContext.current
    val rollingMonths = remember { val c = YearMonth.now(); listOf(c, c.plusMonths(1), c.plusMonths(2)) }
    var selectedMonth by remember { mutableStateOf(rollingMonths.first()) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedProvider by remember { mutableStateOf(StreamingProvider.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }
    var itemsList by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val tabs = listOf("UK Cinema", "Digital VOD", "US TV", "UK TV")
    val monthFmt = remember { DateTimeFormatter.ofPattern("MMM yyyy") }

    LaunchedEffect(selectedMonth, selectedTab, selectedProvider, searchQuery, isSearchActive) {
        isLoading = true; errorMessage = null
        try {
            if (isSearchActive && searchQuery.isNotBlank()) {
                delay(350)
                val res = TmdbClient.api.searchMedia(apiKey = apiKey, query = searchQuery.trim())
                itemsList = enrichMoviesWithFormats(apiKey, res.results.filter { it.media_type == "movie" || it.media_type == "tv" || it.media_type == null })
            } else {
                val lookbackDate = if (selectedTab == 0) LocalDate.now().minusWeeks(3) else LocalDate.now().minusDays(2)
                val mStart = selectedMonth.atDay(1)
                val start = if (selectedMonth == YearMonth.now() && lookbackDate.isAfter(mStart)) lookbackDate.toString() else mStart.toString()
                val end = selectedMonth.atEndOfMonth().toString()
                when (selectedTab) {
                    0 -> {
                        val c = (1..3).flatMap { TmdbClient.api.getUkCinemaMovies(apiKey, startDate = start, endDate = end, page = it).results }.distinctBy { it.id }
                        itemsList = enrichMoviesWithFormats(apiKey, c, preferUkCinema = true).filter { it.rawSortDate in start..end || it.rawSortDate == "9999-99-99" }.sortedBy { it.rawSortDate }
                    }
                    1 -> {
                        val regions = when {
                            selectedProvider == StreamingProvider.ALL -> listOf("GB", "US")
                            selectedProvider.watchRegion == "GB" -> listOf("GB")
                            selectedProvider.isUk -> listOf("GB", "US")
                            else -> listOf("US")
                        }
                        val directDigital = regions.flatMap { reg ->
                            (1..2).flatMap { p ->
                                TmdbClient.api.getUsDigitalMovies(apiKey, region = reg, watchRegion = reg, providerId = selectedProvider.tmdbId, monetizationTypes = if (selectedProvider.tmdbId != null) "flatrate|rent|buy" else null, startDate = start, endDate = end, page = p).results
                            }
                        }
                        val recentCinemaForPvod = if (selectedProvider == StreamingProvider.ALL) {
                            val prevStart = selectedMonth.minusMonths(2).atDay(1).toString()
                            val prevEnd = selectedMonth.atDay(1).minusDays(1).toString()
                            listOf("GB", "US").flatMap { reg ->
                                (1..2).flatMap { p ->
                                    TmdbClient.api.getUkCinemaMovies(apiKey, region = reg, startDate = prevStart, endDate = prevEnd, page = p).results
                                }
                            }
                        } else emptyList()
                        val c = (directDigital + recentCinemaForPvod).distinctBy { it.id }
                        itemsList = enrichMoviesWithFormats(apiKey, c, preferDigital = true)
                            .filter { it.rawSortDate in start..end }
                            .sortedBy { it.rawSortDate }
                    }
                    else -> {
                        val isUkTv = selectedTab == 3
                        val regionCode = if (isUkTv) "GB" else selectedProvider.watchRegion
                        val originCode = if (isUkTv) "GB" else "US"
                        val discoverShows = (1..4).flatMap {
                            TmdbClient.api.getTvPremieres(apiKey, watchRegion = regionCode, originCountry = originCode, providerId = selectedProvider.tmdbId, startDate = start, endDate = end, page = it).results
                        }
                        val catsShows = if (isUkTv || selectedProvider == StreamingProvider.ALL || selectedProvider == StreamingProvider.SKY) {
                            (TmdbClient.api.searchMedia(apiKey, "8 Out of 10 Cats").results +
                             TmdbClient.api.searchMedia(apiKey, "8 Out of 10 Cats Does Countdown").results)
                                .filter { it.media_type == "tv" || it.first_air_date != null }
                        } else emptyList()
                        val blockedGenres = setOf(10763, 10764, 10766, 10767)
                        val blockedSoaps = setOf("emmerdale", "eastenders", "coronation street", "hollyoaks", "casualty", "doctors", "neighbours", "home and away")
                        val c = (discoverShows + catsShows).distinctBy { it.id }.filter { show ->
                            val titleLower = show.displayTitle.lowercase()
                            val isCats = titleLower.contains("8 out of 10 cats")
                            val isSoap = blockedSoaps.any { titleLower.contains(it) } || (10766 in show.genre_ids)
                            !isSoap && (isCats || show.genre_ids.none { it in blockedGenres })
                        }
                        itemsList = enrichTvReleases(apiKey, c, start, end).sortedBy { it.rawSortDate }
                    }
                }
            }
        } catch (e: Exception) { errorMessage = e.localizedMessage ?: "Failed to load releases"; itemsList = emptyList() } finally { isLoading = false }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface, titleContentColor = Color.White),
                title = { if (isSearchActive) OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = { Text("Search movies & TV...") }, singleLine = true, modifier = Modifier.fillMaxWidth()) else Row(verticalAlignment = Alignment.CenterVertically) { Text("ScreenPulse", fontWeight = FontWeight.Bold); Spacer(Modifier.width(8.dp)); Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) } },
                actions = {
                    IconButton(onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.buymeacoffee.com/Marcus650807"))
                        context.startActivity(intent)
                    }) {
                        Icon(Icons.Default.LocalCafe, contentDescription = "Buy Me a Coffee", tint = MaterialTheme.colorScheme.secondary)
                    }
                    IconButton(onClick = { isSearchActive = !isSearchActive; if (!isSearchActive) searchQuery = "" }) {
                        Icon(if (isSearchActive) Icons.Default.Close else Icons.Default.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            )
        }
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad)) {
            if (!isSearchActive) {
                ScrollableTabRow(selectedTabIndex = selectedTab, containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary, edgePadding = 8.dp) {
                    tabs.forEachIndexed { idx, t -> Tab(selected = selectedTab == idx, onClick = { selectedTab = idx; selectedProvider = StreamingProvider.ALL }, text = { Text(t, fontWeight = FontWeight.SemiBold) }) }
                }
                LazyRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(rollingMonths) { m -> FilterChip(selected = selectedMonth == m, onClick = { selectedMonth = m }, label = { Text(m.format(monthFmt)) }) }
                }
                if (selectedTab != 0) {
                    val providers = if (selectedTab == 3) StreamingProvider.entries.filter { it.isUk } else StreamingProvider.entries
                    LazyRow(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(providers) { p -> FilterChip(selected = selectedProvider == p, onClick = { selectedProvider = p }, label = { Text(p.label) }) }
                    }
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.primary)
                    errorMessage != null -> Text("Error: $errorMessage", color = MaterialTheme.colorScheme.error, modifier = Modifier.align(Alignment.Center).padding(16.dp))
                    itemsList.isEmpty() -> Text("No releases found.", color = Color.LightGray, modifier = Modifier.align(Alignment.Center))
                    else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(itemsList, key = { "${it.id}-${it.displayTitle}" }) { item -> MediaReleaseCard(item, showAllFormats = selectedTab == 0 || isSearchActive) }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaReleaseCard(item: MediaItem, showAllFormats: Boolean = false) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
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
                Text(item.displayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
