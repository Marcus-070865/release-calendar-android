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

    private val fallbackEvents = listOf(
        BoxingEvent(9001, "Daniel Dubois vs Joseph Parker", "Artur Beterbiev vs Dmitry Bivol 2 • Shakur Stevenson vs Floyd Schofield", "2027-02-22", "22:30 GMT", "Kingdom Arena, Riyadh", "DAZN PPV / Sky Sports Box Office", "£19.99 UK / $69.99 US"),
        BoxingEvent(9004, "Moses Itauma vs Arslanbek Makhmudov", "Nick Ball vs TJ Doheny • Heavyweight Contender Clash", "2027-03-15", "22:15 GMT", "Co-op Live, Manchester", "TNT Sports Box Office", "£19.99 UK"),
        BoxingEvent(9003, "Chris Eubank Jr vs Kell Brook", "Liam Smith vs Josh Kelly • Ben Whittaker", "2027-04-26", "22:00 BST", "Tottenham Hotspur Stadium, London", "Sky Sports Box Office", "£19.95 UK"),
        BoxingEvent(9002, "Ryan Garcia vs Teofimo Lopez", "Devin Haney vs Jose Ramirez • Arnold Barboza Jr", "2027-05-02", "04:00 BST", "Times Square, New York", "DAZN PPV", "£19.99 UK / $59.99 US")
    )

    suspend fun fetchEvents(): List<BoxingEvent> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(FEED_URL).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val arr = json.optJSONArray("events") ?: return@runCatching fallbackEvents
            val list = mutableListOf<BoxingEvent>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    BoxingEvent(
                        id = o.optInt("id", i + 9000),
                        title = o.optString("title"),
                        undercard = o.optString("undercard"),
                        date = o.optString("date"),
                        ukTime = o.optString("ukTime", "22:00 GMT"),
                        venue = o.optString("venue"),
                        broadcaster = o.optString("broadcaster", "DAZN PPV"),
                        ppvPrice = o.optString("ppvPrice", "PPV")
                    )
                )
            }
            if (list.isEmpty()) fallbackEvents else list.sortedBy { it.date }
        }.getOrElse { fallbackEvents }
    }

    fun addFightCalendar(c: Context, ev: BoxingEvent) {
        val startMs = runCatching {
            LocalDate.parse(ev.date).atTime(22, 0).atZone(ZoneId.of("Europe/London")).toInstant().toEpochMilli()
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
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${ev.date} • ${ev.ukTime}", style = MaterialTheme.typography.labelMedium, color = Color(0xFF94A3B8))
                Surface(color = Color(0xFF7F1D1D), shape = RoundedCornerShape(6.dp)) {
                    Text(ev.broadcaster, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            Text("🥊 ${ev.title}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = Color.White)
            if (ev.undercard.isNotBlank()) {
                Text("Undercard: ${ev.undercard}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFCBD5E1))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("📍 ${ev.venue}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF38BDF8))
                Text(ev.ppvPrice, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color(0xFFFACC15))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onTrailer) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Promo / Weigh-In", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onCalendar) {
                    Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Remind", style = MaterialTheme.typography.labelSmall)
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
