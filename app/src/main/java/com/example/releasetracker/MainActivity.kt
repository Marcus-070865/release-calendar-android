package com.example.releasetracker

import android.os.Bundle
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
import java.time.YearMonth
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val customDarkColors = darkColorScheme(background = Color(0xFF0F172A), surface = Color(0xFF1E293B), primary = Color(0xFF22D3EE), secondary = Color(0xFFFACC15))
            MaterialTheme(colorScheme = customDarkColors) { ReleaseCalendarApp() }
        }
    }
}

suspend fun enrichMoviesWithFormats(apiKey: String, movies: List<MediaItem>): List<MediaItem> = coroutineScope {
    movies.map { item ->
        async {
            if (item.first_air_date != null && item.release_date == null) return@async item
            try {
                val res = TmdbClient.api.getMovieReleaseDates(movieId = item.id, apiKey = apiKey)
                val gbEntries = res.results.find { it.iso_3166_1 == "GB" }?.release_dates.orEmpty()
                val usEntries = res.results.find { it.iso_3166_1 == "US" }?.release_dates.orEmpty()
                val combined = gbEntries + usEntries
                val digital = formatUkDate(combined.firstOrNull { it.type == 4 }?.release_date)
                val bluray = formatUkDate(combined.firstOrNull { it.type == 5 }?.release_date)
                item.copy(digitalDate = digital, blurayDate = bluray)
            } catch (_: Exception) { item }
        }
    }.awaitAll()
}

suspend fun enrichTvWithStatus(apiKey: String, shows: List<MediaItem>, startDate: String, endDate: String): List<MediaItem> = coroutineScope {
    shows.map { item ->
        async {
            val firstAir = item.first_air_date.orEmpty()
            val isNew = firstAir >= startDate
            val badge = if (isNew) "NEW" else "RETURNING"
            try {
                val details = TmdbClient.api.getTvDetails(tvId = item.id, apiKey = apiKey)
                val nextDate = details.next_episode_to_air?.air_date?.takeIf { it in startDate..endDate }
                val lastDate = details.last_episode_to_air?.air_date?.takeIf { it in startDate..endDate }
                val bestDate = nextDate ?: lastDate ?: firstAir.takeIf { it in startDate..endDate }
                item.copy(tvStatusBadge = badge, overrideSortDate = bestDate)
            } catch (_: Exception) {
                item.copy(tvStatusBadge = badge, overrideSortDate = firstAir.takeIf { it in startDate..endDate })
            }
        }
    }.awaitAll()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReleaseCalendarApp() {
    val apiKey = BuildConfig.TMDB_API_KEY
    val rollingMonths = remember { val c = YearMonth.now(); listOf(c, c.plusMonths(1), c.plusMonths(2)) }
    var selectedMonth by remember { mutableStateOf(rollingMonths.first()) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedProvider by remember { mutableStateOf(StreamingProvider.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }
    var itemsList by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val tabs = listOf("UK Cinema", "US Digital", "US TV")
    val monthFormatter = remember { DateTimeFormatter.ofPattern("MMM yyyy") }

    LaunchedEffect(selectedMonth, selectedTab, selectedProvider, searchQuery, isSearchActive) {
        isLoading = true
        errorMessage = null
        try {
            if (isSearchActive && searchQuery.isNotBlank()) {
                delay(350)
                val res = TmdbClient.api.searchMedia(apiKey = apiKey, query = searchQuery.trim())
                val filtered = res.results.filter { it.media_type == "movie" || it.media_type == "tv" || it.media_type == null }
                itemsList = enrichMoviesWithFormats(apiKey, filtered)
            } else {
                val start = selectedMonth.atDay(1).toString()
                val end = selectedMonth.atEndOfMonth().toString()
                when (selectedTab) {
                    0 -> {
                        val combined = (TmdbClient.api.getUkCinemaMovies(apiKey = apiKey, startDate = start, endDate = end, page = 1).results +
                            TmdbClient.api.getUkCinemaMovies(apiKey = apiKey, startDate = start, endDate = end, page = 2).results).distinctBy { it.id }
                        itemsList = enrichMoviesWithFormats(apiKey, combined.sortedBy { it.rawSortDate })
                    }
                    1 -> {
                        val res = TmdbClient.api.getUsDigitalMovies(apiKey = apiKey, region = selectedProvider.watchRegion, watchRegion = selectedProvider.watchRegion, providerId = selectedProvider.tmdbId, startDate = start, endDate = end)
                        itemsList = res.results.sortedBy { it.rawSortDate }
                    }
                    else -> {
                        val res = TmdbClient.api.getUsTvPremieres(apiKey = apiKey, watchRegion = selectedProvider.watchRegion, providerId = selectedProvider.tmdbId, startDate = start, endDate = end)
                        val enriched = enrichTvWithStatus(apiKey, res.results, start, end)
                        itemsList = enriched.sortedBy { it.rawSortDate }
                    }
                }
            }
        } catch (e: Exception) {
            errorMessage = e.localizedMessage ?: "Failed to load releases"
            itemsList = emptyList()
        } finally {
            isLoading = false
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface, titleContentColor = Color.White),
                title = {
                    if (isSearchActive) {
                        OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = { Text("Search movies & TV...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    } else {
                        Text("Release Calendar", fontWeight = FontWeight.Bold)
                    }
                },
                actions = {
                    IconButton(onClick = { isSearchActive = !isSearchActive; if (!isSearchActive) searchQuery = "" }) {
                        Icon(if (isSearchActive) Icons.Default.Close else Icons.Default.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (!isSearchActive) {
                TabRow(selectedTabIndex = selectedTab, containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary) {
                    tabs.forEachIndexed { index, title -> Tab(selected = selectedTab == index, onClick = { selectedTab = index }, text = { Text(title, fontWeight = FontWeight.SemiBold) }) }
                }
                LazyRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(rollingMonths) { month -> FilterChip(selected = selectedMonth == month, onClick = { selectedMonth = month }, label = { Text(month.format(monthFormatter)) }) }
                }
                if (selectedTab != 0) {
                    LazyRow(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(StreamingProvider.entries) { provider -> FilterChip(selected = selectedProvider == provider, onClick = { selectedProvider = provider }, label = { Text(provider.label) }) }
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
            if (item.fullPosterUrl != null) {
                AsyncImage(model = item.fullPosterUrl, contentDescription = item.displayTitle, contentScale = ContentScale.Crop, modifier = Modifier.size(width = 64.dp, height = 96.dp).clip(RoundedCornerShape(8.dp)))
            } else {
                Box(modifier = Modifier.size(width = 64.dp, height = 96.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF334155)), contentAlignment = Alignment.Center) { Icon(Icons.Default.Movie, contentDescription = null, tint = Color.LightGray) }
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Release: ${item.displayDate}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
                        if (item.tvStatusBadge != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            val badgeColor = if (item.tvStatusBadge == "NEW") Color(0xFFEF4444) else Color(0xFF22C55E)
                            Text(
                                text = item.tvStatusBadge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(badgeColor)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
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
