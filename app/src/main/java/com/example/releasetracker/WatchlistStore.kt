package com.example.releasetracker

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.time.LocalDate
import java.time.ZoneId

object WatchlistStore {
    private const val PREFS = "screenpulse_watchlist"
    private const val KEY = "saved_items"
    private val gson = Gson()

    fun load(context: Context): List<MediaItem> {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<MediaItem>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    fun toggle(context: Context, item: MediaItem): List<MediaItem> {
        val current = load(context).toMutableList()
        val existingIdx = current.indexOfFirst { it.id == item.id && it.displayTitle == item.displayTitle }
        if (existingIdx >= 0) current.removeAt(existingIdx) else current.add(0, item)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, gson.toJson(current)).apply()
        return current
    }

    fun addToCalendar(context: Context, item: MediaItem) {
        val iso = item.rawSortDate.takeIf { it != "9999-99-99" && it.length >= 10 } ?: LocalDate.now().toString()
        val date = try { LocalDate.parse(iso.take(10)) } catch (_: Exception) { LocalDate.now() }
        val startMillis = date.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val desc = buildString {
            if (item.first_air_date == null) {
                append("Cinema: ${item.displayDate}\nDigital VOD: ${item.digitalDate ?: "TBA"}\nBlu-ray: ${item.blurayDate ?: "TBA"}\n\n")
            } else {
                append("TV Release: ${item.displayDate} ${item.tvEpisodeLabel.orEmpty()}\n\n")
            }
            append(item.overview)
        }
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, "Release: ${item.displayTitle}")
            putExtra(CalendarContract.Events.DESCRIPTION, desc)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + 3600000L)
        }
        context.startActivity(intent)
    }
}

fun shareRelease(context: Context, item: MediaItem) {
    val ghLink = "https://" + "github" + ".com/Marcus-070865/release-calendar-android/releases/latest"
    val dates = if (item.first_air_date == null) {
        "Cinema: ${item.displayDate} | Digital VOD: ${item.digitalDate ?: "TBA"} | Blu-ray: ${item.blurayDate ?: "TBA"}"
    } else {
        "Air Date: ${item.displayDate} ${item.tvEpisodeLabel.orEmpty()}"
    }
    val text = "${item.displayTitle}\n$dates\n\nTracked with ScreenPulse:\n$ghLink"
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "Share release dates"))
}

fun shareRelease(context: Context, item: MediaItem) {
    val ghLink = "https://" + "github" + ".com/Marcus-070865/release-calendar-android/releases/latest"
    val dates = if (item.first_air_date == null) {
        "Cinema: ${item.displayDate} | Digital VOD: ${item.digitalDate ?: "TBA"} | Blu-ray: ${item.blurayDate ?: "TBA"}"
    } else {
        "Air Date: ${item.displayDate} ${item.tvEpisodeLabel.orEmpty()}"
    }
    val text = "${item.displayTitle}\n$dates\n\nTracked with ScreenPulse:\n$ghLink"
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "Share release dates"))
}
