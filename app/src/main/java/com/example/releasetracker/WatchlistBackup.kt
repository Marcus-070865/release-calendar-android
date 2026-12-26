import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
package com.example.releasetracker

import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.gson.GsonBuilder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class WatchBeaconBackupV1(
    val app: String = "WatchBeacon",
    val schema_version: Int = 1,
    val exported_at: String = Instant.now().toString(),
    val watchlist: List<MediaItem> = emptyList()
)

object WatchlistBackupManager {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun exportToUri(context: Context, uri: Uri, items: List<MediaItem>): Result<Int> = runCatching {
        val payload = WatchBeaconBackupV1(watchlist = items)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(gson.toJson(payload).toByteArray(Charsets.UTF_8))
        } ?: error("Unable to open output stream")
        items.size
    }

    fun importAndMergeFromUri(context: Context, uri: Uri): Result<Pair<List<MediaItem>, List<MediaItem>>> = runCatching {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
            ?: error("Unable to read backup file")
        val backup = gson.fromJson(raw, WatchBeaconBackupV1::class.java)
            ?: error("Invalid WatchBeacon backup format")
        require(backup.app == "WatchBeacon") { "File is not a valid WatchBeacon backup" }

        val existing = WatchlistStore.load(context).toMutableList()
        val newlyAdded = mutableListOf<MediaItem>()
        for (item in backup.watchlist) {
            val dup = existing.any { it.id == item.id && it.displayTitle == item.displayTitle }
            if (!dup) {
                existing.add(item)
                newlyAdded.add(item)
            }
        }
        val sorted = existing.sortedBy { it.rawSortDate }
        context.getSharedPreferences("screenpulse_watchlist", Context.MODE_PRIVATE)
            .edit()
            .putString("saved_items", gson.toJson(sorted))
            .apply()
        sorted to newlyAdded
    }

    fun addUpcomingToCalendar(context: Context, upcoming: List<MediaItem>) {
        val first = upcoming.firstOrNull() ?: return
        if (upcoming.size == 1) {
            WatchlistStore.addToCalendar(context, first)
            return
        }
        val iso = first.rawSortDate.takeIf { it != "9999-99-99" && it.length >= 10 } ?: LocalDate.now().toString()
        val date = runCatching { LocalDate.parse(iso.take(10)) }.getOrElse { LocalDate.now() }
        val startMs = date.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val summary = upcoming.take(15).joinToString("\n") { "• ${it.displayDate}: ${it.displayTitle}" }
        context.startActivity(Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, "WatchBeacon: ${upcoming.size} Upcoming Watchlist Releases")
            putExtra(CalendarContract.Events.DESCRIPTION, "Imported Watchlist Releases:\n\n$summary")
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMs + 3600000L)
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupAndSettingsSheet(
    watchlist: List<MediaItem>,
    isPro: Boolean,
    onWatchlistUpdated: (List<MediaItem>) -> Unit,
    onRequestPro: (String, () -> Unit) -> Unit,
    onOpenRestorePurchase: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var alertsEnabled by remember { mutableStateOf(WatchlistNotificationPrefs.isEnabled(context)) }
    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            WatchlistNotificationPrefs.setEnabled(context, true)
            alertsEnabled = true
            statusMsg = "On-device release & fight night alerts enabled (zero data collected)."
        } else {
            statusMsg = "Notification permission denied in Android settings."
        }
    }

    var upcomingPromptItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            WatchlistBackupManager.exportToUri(context, uri, watchlist)
                .onSuccess { count -> statusMsg = "Exported $count watchlist items cleanly." }
                .onFailure { statusMsg = "Export failed: ${it.localizedMessage}" }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            WatchlistBackupManager.importAndMergeFromUri(context, uri)
                .onSuccess { (merged, newlyAdded) ->
                    onWatchlistUpdated(merged)
                    val todayIso = LocalDate.now().toString()
                    val upcoming = newlyAdded.filter { it.rawSortDate >= todayIso && it.rawSortDate != "9999-99-99" }
                    statusMsg = if (newlyAdded.isEmpty()) {
                        "Backup imported — all items were already in your watchlist."
                    } else {
                        "Merged ${newlyAdded.size} new item(s) into your watchlist (${merged.size} total)."
                    }
                    if (upcoming.isNotEmpty()) {
                        upcomingPromptItems = upcoming
                    }
                }
                .onFailure { statusMsg = "Import failed: ${it.localizedMessage}" }
        }
    }

    if (upcomingPromptItems.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { upcomingPromptItems = emptyList() },
            title = { Text("Add Calendar Alerts?") },
            text = { Text("Add ${upcomingPromptItems.size} upcoming imported item(s) to your system calendar?") },
            confirmButton = {
                TextButton(onClick = {
                    val toAdd = upcomingPromptItems
                    upcomingPromptItems = emptyList()
                    WatchlistBackupManager.addUpcomingToCalendar(context, toAdd)
                }) { Text("Add to Calendar") }
            },
            dismissButton = {
                TextButton(onClick = { upcomingPromptItems = emptyList() }) { Text("Not Now") }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Watchlist Backup & Pro Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
            Text(
                "Zero-account local backup: save your watchlist to Google Drive, Proton Drive, or Downloads as JSON. Pro status stays verified via your purchase token.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF94A3B8)
            )

            statusMsg?.let { msg ->
                Surface(color = Color(0xFF1E293B), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(msg, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFF38BDF8))
                }
            }

            Surface(color = Color(0xFF1E293B), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Release & Fight Night Alerts", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("100% on-device notifications when Watchlist or Boxing PPV items drop", style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                    }
                    Switch(
                        checked = alertsEnabled,
                        onCheckedChange = { wantEnable ->
                            onRequestPro("Release Alerts") {
                                if (!wantEnable) {
                                    WatchlistNotificationPrefs.setEnabled(context, false)
                                    alertsEnabled = false
                                    statusMsg = "On-device alerts turned off."
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    WatchlistNotificationPrefs.setEnabled(context, true)
                                    alertsEnabled = true
                                    statusMsg = "On-device release & fight night alerts enabled."
                                }
                            }
                        }
                    )
                }
            }

            Button(
                onClick = {
                    onRequestPro("Watchlist Backup") {
                        exportLauncher.launch("watchbeacon_backup_v1.json")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Export Watchlist (JSON)")
            }

            OutlinedButton(
                onClick = {
                    onRequestPro("Watchlist Restore") {
                        importLauncher.launch(arrayOf("application/json", "*/*"))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Import & Merge Watchlist (JSON)")
            }

            HorizontalDivider(color = Color(0xFF1E293B))

            TextButton(
                onClick = {
                    onDismiss()
                    onOpenRestorePurchase()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isPro) "Pro Active — Re-verify / Restore Purchase" else "Restore Pro Purchase")
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
