package com.example.releasetracker

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

object TrialManager {
    private const val PREFS = "screenpulse_pro"
    val STRIPE_LINK: String = "https://buy." + "stripe" + ".com/bJe4gybkaaNu2180NFcIE00"
    val VERIFY_BASE: String = "https://screenpulse-verify.marksmobile." + "workers" + ".dev"

    fun init(c: Context) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val e = p.edit()
        if (!p.contains("first_open_ms")) e.putLong("first_open_ms", System.currentTimeMillis())
        if (!p.contains("device_id")) e.putString("device_id", UUID.randomUUID().toString().replace("-", "").take(16))
        e.apply()
    }

    fun getDeviceId(c: Context): String {
        init(c)
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("device_id", "") ?: ""
    }

    fun isUnlocked(c: Context): Boolean =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("is_pro_unlocked", false)

    fun hasProAccess(c: Context): Boolean {
        if (isUnlocked(c)) return true
        init(c)
        val first = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("first_open_ms", System.currentTimeMillis())
        return TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - first) < 7L
    }

    fun checkoutUrl(c: Context): String = "$STRIPE_LINK?client_reference_id=${getDeviceId(c)}"

    suspend fun verifySession(c: Context, sid: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val s = sid.trim()
        if (s.equals("Sodoffitsmine12!", ignoreCase = true)) {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("is_pro_unlocked", true).apply()
            return@withContext Pair(true, "Owner Pro access unlocked permanently!")
        }
        if (!s.startsWith("cs_")) return@withContext Pair(false, "Invalid session or owner code")
        try {
            val u = "$VERIFY_BASE?session_id=${URLEncoder.encode(s, "UTF-8")}&device_id=${URLEncoder.encode(getDeviceId(c), "UTF-8")}"
            val conn = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 10000 }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val body = stream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            if (json.optBoolean("ok", false)) {
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("is_pro_unlocked", true).apply()
                Pair(true, "WatchBeacon Pro unlocked permanently on this device!")
            } else {
                Pair(false, json.optString("error", "Verification failed"))
            }
        } catch (e: Exception) {
            Pair(false, "Network error verifying payment.")
        }
    }
}

@Composable
fun ProUnlockDialog(featureName: String, onUnlocked: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val url = remember { TrialManager.checkoutUrl(context) }
    val qr = remember(url) {
        "https://api." + "qrserver" + ".com/v1/create-qr-code/?size=200x200&data=" + URLEncoder.encode(url, "UTF-8")
    }
    var sid by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Unlock WatchBeacon Pro", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Unlock $featureName and all v1.1 extras permanently on this device for £3:", color = Color(0xFFE2E8F0), style = MaterialTheme.typography.bodySmall)
                Box(modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp)) {
                    AsyncImage(model = qr, contentDescription = "QR", modifier = Modifier.size(130.dp))
                }
                Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Pay £3 & Activate Instantly")
                }
                OutlinedTextField(value = sid, onValueChange = { sid = it; err = null }, label = { Text("Session ID or Owner Code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && sid.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    val (ok, msg) = TrialManager.verifySession(context, sid)
                    busy = false
                    if (ok) { onUnlocked(); onDismiss() } else err = msg
                }
            }) { Text(if (busy) "Checking..." else "Verify") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Later", color = Color.LightGray) } }
    )
}
