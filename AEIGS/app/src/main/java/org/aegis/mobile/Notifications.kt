package org.aegis.mobile

import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant

/**
 * Notification centre. Every entry is derived from local state that the app can
 * actually observe. Nothing is invented, and this pilot has no push channel, so
 * the screen never pretends a message was delivered.
 */
@Composable
fun NotificationCentre(ctx: Context, online: Boolean, hasFix: Boolean, cacheStatus: String,
                       hazards: Observations?, open: (String) -> Unit) {
    val prefs = ctx.getSharedPreferences("settings", 0)
    var counts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var refresh by remember { mutableStateOf(0) }
    LaunchedEffect(refresh) {
        counts = withContext(Dispatchers.IO) {
            Store(ctx).use { store ->
                store.readableDatabase.rawQuery("SELECT state,count(*) FROM outbox GROUP BY state", null).use { c ->
                    buildMap { while (c.moveToNext()) put(c.getString(0), c.getInt(1)) }
                }
            }
        }
    }
    val bulletinFile = remember { AtomicFile(File(ctx.filesDir, "karnataka-cap.json")) }
    val bulletins = remember { runCatching { JSONObject(bulletinFile.readFully().toString(Charsets.UTF_8)) }.getOrNull() }
    val activeAlerts = runCatching {
        val items = bulletins?.optJSONArray("items") ?: return@runCatching 0
        (0 until items.length()).count { i ->
            val expiry = runCatching { Instant.parse(items.getJSONObject(i).getString("expires")) }.getOrNull()
            expiry != null && expiry > Instant.now()
        }
    }.getOrDefault(0)

    Text("System notices derived from this phone's own state. AEGIS has no push-notification channel in this pilot, so a notice here never confirms delivery to anybody.")
    Notice("Satellite fix",
        if (hasFix) "A foreground location fix is available. It is used for map centring, facility distance and optional cache requests."
        else "No fix. Offline browsing, routing and checklists still work; distances fall back to the selected map centre.")
    Notice("Connectivity", if (online) "Validated internet connection. Official bulletins, operator road observations and optional private sync can be requested."
        else "Offline. Cached maps, records and bulletins remain readable; network requests are disabled or deferred.")
    Notice("Official alerts",
        when {
            bulletins == null -> "No official SACHET snapshot has been downloaded on this phone. Current conditions unknown."
            activeAlerts == 0 -> "Latest snapshot ${bulletins.optString("checked")} has no unexpired bulletins. This is not an all-clear."
            else -> "$activeAlerts unexpired bulletin(s) in the snapshot checked ${bulletins.optString("checked")}. Read the issuing authority's instructions."
        })
    Notice("Road observations",
        hazards?.let { "Operator snapshot checked ${it.checked}; ${it.records.values.count { c -> c.expires > System.currentTimeMillis() }} unexpired way record(s). Unrecorded roads stay unknown." }
            ?: "No readable operator observation snapshot. Routing reports unknown conditions without inventing closures.")
    Notice("Map cache", cacheStatus.ifBlank { "No cache task has reported on this device yet." })
    val pending = counts["Pending"] ?: 0
    val simulation = counts.keys.firstOrNull { it.startsWith("Simulation") }?.let { counts[it] } ?: 0
    val stored = counts.keys.firstOrNull { it.startsWith("Stored by server") }?.let { counts[it] } ?: 0
    Notice("Private records", buildString {
        append("$pending pending on this device")
        if (simulation > 0) append(" • $simulation simulation record(s), never synchronized")
        if (stored > 0) append(" • $stored stored by the configured server (delivery unconfirmed)")
        if (pending == 0 && simulation == 0 && stored == 0) append(" • no local records")
        val sync = prefs.getString("syncStatus", "").orEmpty()
        if (sync.isNotBlank()) append(" • last sync: $sync")
    })
    TextButton(onClick = { open("Alerts") }) { Text("Open official bulletins") }
    TextButton(onClick = { open("Records") }) { Text("Open saved records") }
    TextButton(onClick = { open("Map") }) { Text("Open map") }
    TextButton(onClick = { refresh++ }) { Text("Refresh local notices") }
}

@Composable
private fun Notice(title: String, detail: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(AegisSurface, RoundedCornerShape(16.dp))
            .border(1.dp, AegisLine, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(AegisOrange, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, color = AegisOrange)
        }
        Text(detail, style = MaterialTheme.typography.bodySmall, color = AegisMuted)
    }
}
