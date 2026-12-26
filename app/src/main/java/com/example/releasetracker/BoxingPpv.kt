package com.example.releasetracker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId

data class BoxingEvent(
    val id: Int,
    val title: String,
    val undercard: String,
    val date: String,
    val ukTime: String,
    val venue: String,
    val broadcaster: String,
    val ppvPrice: String
)

object BoxingRepository {
    private val FEED_URL = "https://raw.githubusercontent." + "com/Marcus-070865/release-calendar-android/main/boxing_ppv.json"

    val fallbackEvents = listOf(
        BoxingEvent(8901, "RESULT: Cédric Doumbé def. Jake Paul (KO R6)", "Chantelle Cameron def. Mikaela Mayer (UD 10) • Alistair Overeem def. Errol Zimmerman (TKO R5)", "2026-12-24", "FINAL RESULT", "Coca-Cola Arena, Dubai", "DAZN PPV", "Completed"),
        BoxingEvent(8902, "RESULT: Jarrell Miller def. Tony Yoka (TKO R4)", "Theophilous Allotey def. Charlie Edwards (TKO 10) • Samuel Takyi def. Reece Bellotti (UD 10)", "2026-12-20", "FINAL RESULT", "Grand Arena, Accra", "DAZN", "Completed"),
        BoxingEvent(8903, "RESULT: Devin Haney def. Liam Paro (UD 12)", "Brian Norman Jr def. Abel Ramos (UD 10) • Anthony Cacace def. Nick Ball (UD 12, Belfast)", "2026-12-19", "FINAL RESULT", "Chase Center, San Francisco", "DAZN / TNT Sports", "Completed"),
        BoxingEvent(8900, "RESULT: Anthony Joshua def. Tyson Fury (MD 12)", "WBA Super World Heavyweight Title (114-114, 116-112, 116-112) • Martin Bakole def. Deontay Wilder (KO R3)", "2026-12-11", "FINAL RESULT", "Principality Stadium, Cardiff", "Netflix", "Completed"),
        BoxingEvent(9001, "Amanda Serrano vs Skye Falzon", "WBO World Featherweight Title • Collazo vs Canoy", "2027-01-09", "23:00 GMT", "Coliseo Jose Miguel Agrelot, San Juan", "DAZN", "Included with DAZN"),
        BoxingEvent(9002, "Tenshin Nasukawa vs Antonio Vargas", "Shokichi Iwata vs Rene Santiago (Unified WBA/WBC/WBO Light Flyweight)", "2027-01-11", "08:15 GMT", "Toyota Arena, Tokyo", "DAZN / Prime Video", "Included with DAZN"),
        BoxingEvent(9003, "Molly McCann vs Chloe Watson", "Commonwealth Title • Peter McGrail vs Ionut Baluta • Jack Rafferty", "2027-01-16", "22:00 GMT", "M&S Bank Arena, Liverpool", "DAZN", "Included with DAZN"),
        BoxingEvent(9004, "Janibek Alimkhanuly vs Jacob Bank", "WBO World Super Middleweight Title • Arnold Barboza Jr vs Oscar Duarte", "2027-01-23", "17:00 GMT", "Forum Horsens, Denmark", "DAZN", "Included with DAZN"),
        BoxingEvent(9005, "Daniel Dubois vs Joseph Parker", "WBO World Heavyweight Championship • Queensberry Retribution Card", "2027-01-30", "22:00 GMT", "Co-op Live, Manchester", "DAZN PPV", "£19.99 UK")
    )

    private fun filterRollingWindow(all: List<BoxingEvent>): List<BoxingEvent> {
        val today = LocalDate.now()
        val minResultDate = today.minusDays(9)
        val maxUpcomingDate = today.plusWeeks(4)
        val upcoming = all.filter { ev ->
            val isResult = ev.ukTime == "FINAL RESULT" || ev.title.startsWith("RESULT:")
            val d = runCatching { LocalDate.parse(ev.date.take(10)) }.getOrNull() ?: return@filter false
            !isResult && !d.isBefore(today) && !d.isAfter(maxUpcomingDate)
        }.sortedBy { it.date }
        val results = all.filter { ev ->
            val isResult = ev.ukTime == "FINAL RESULT" || ev.title.startsWith("RESULT:")
            val d = runCatching { LocalDate.parse(ev.date.take(10)) }.getOrNull() ?: return@filter false
            isResult && (ev.id == 8900 || (!d.isBefore(minResultDate) && !d.isAfter(today)))
        }.sortedByDescending { it.date }
        return (results + upcoming).sortedBy { it.date }
    }

    suspend fun fetchEvents(): List<BoxingEvent> = withContext(Dispatchers.IO) {
        val rawList = runCatching {
            val conn = (URL(FEED_URL).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val arr = json.optJSONArray("events") ?: return@runCatching fallbackEvents
            val list = mutableListOf<BoxingEvent>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(BoxingEvent(o.optInt("id", i + 9000), o.optString("title"), o.optString("undercard"), o.optString("date"), o.optString("ukTime", "22:00 GMT"), o.optString("venue"), o.optString("broadcaster", "DAZN"), o.optString("ppvPrice", "PPV")))
            }
            if (list.isEmpty()) fallbackEvents else list
        }.getOrElse { fallbackEvents }
        filterRollingWindow(rawList)
    }

    fun addFightCalendar(c: Context, ev: BoxingEvent) {
        val startMs = runCatching {
            run {
                val parts = ev.ukTime.take(5).split(":")
                val h = parts.getOrNull(0)?.toIntOrNull() ?: 22
                val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
                LocalDate.parse(ev.date).atTime(h, m)
            }.atZone(ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        }.getOrElse { System.currentTimeMillis() }
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, "🥊 ${ev.title} (${ev.broadcaster})")
            putExtra(CalendarContract.Events.DESCRIPTION, "Ring Walk: ${ev.ukTime} • ${ev.ppvPrice}\nUndercard: ${ev.undercard}")
            putExtra(CalendarContract.Events.EVENT_LOCATION, ev.venue)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMs + 3 * 3600 * 1000L)
        }
        c.startActivity(intent)
    }

    fun openPromoTrailer(c: Context, ev: BoxingEvent) {
        val q = URLEncoder.encode("${ev.title} official trailer weigh in", "UTF-8")
        val u = "https://www." + "youtube" + ".com/results?search_query=" + q
        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
    }

    fun shareFight(c: Context, ev: BoxingEvent) {
        val txt = "🥊 ${ev.title}\n📅 ${ev.date} • Ring Walk: ${ev.ukTime}\n📺 ${ev.broadcaster} (${ev.ppvPrice})\n📍 ${ev.venue} (via WatchBeacon)"
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, txt) }
        c.startActivity(Intent.createChooser(send, "Share Boxing PPV"))
    }
}

@Composable
fun BoxingEventCard(
    ev: BoxingEvent,
    onCalendar: () -> Unit,
    onTrailer: () -> Unit,
    onShare: () -> Unit
) {
    val isResult = ev.ukTime == "FINAL RESULT" || ev.title.startsWith("RESULT:")
    val cleanTitle = ev.title.removePrefix("RESULT:").trim()
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = if (isResult) Color(0xFF065F46) else Color(0xFF1E3A8A),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        if (isResult) "FINAL RESULT • ${formatUkDate(ev.date)}" else "MAIN EVENT • ${formatUkDate(ev.date)} • ${ev.ukTime}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isResult) Color(0xFF34D399) else Color(0xFF93C5FD)
                    )
                }
                Surface(color = Color(0xFF7F1D1D), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        ev.broadcaster,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
            Text(
                text = "🥊 $cleanTitle",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
            if (ev.undercard.isNotBlank()) {
                Text(
                    text = if (isResult) "Card Results: ${ev.undercard}" else "Undercard: ${ev.undercard}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("📍 ${ev.venue}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF38BDF8))
                Text(ev.ppvPrice, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color(0xFFFACC15))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onTrailer) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isResult) "Highlights" else "Promo / Weigh-In", style = MaterialTheme.typography.labelSmall)
                }
                if (!isResult) {
                    TextButton(onClick = onCalendar) {
                        Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Remind", style = MaterialTheme.typography.labelSmall)
                    }
                }
                TextButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Share", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
