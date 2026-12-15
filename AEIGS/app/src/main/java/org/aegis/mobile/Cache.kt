package org.aegis.mobile

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.work.*
import org.json.JSONObject
import java.io.*
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

class Store(context: Context) : SQLiteOpenHelper(context, "field.db", null, 1), Closeable {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE cell(id TEXT PRIMARY KEY, hash TEXT NOT NULL, observed TEXT NOT NULL, downloaded INTEGER NOT NULL, blob BLOB NOT NULL, pinned INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE outbox(id TEXT PRIMARY KEY, payload TEXT NOT NULL, state TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { error("Unsupported schema $old → $new") }
}

fun InputStream.limited(limit: Int): ByteArray = use { input ->
    val bytes = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    while (true) {
        val count = input.read(chunk)
        if (count < 0) break
        require(bytes.size() + count <= limit) { "Package exceeds size limit" }
        bytes.write(chunk, 0, count)
    }
    bytes.toByteArray()
}

fun download(url: String, limit: Int): ByteArray {
    val conn = URL(url).openConnection() as HttpsURLConnection
    conn.instanceFollowRedirects = false
    conn.connectTimeout = 12000
    conn.readTimeout = 20000
    try {
        val status=conn.responseCode
        if(status==429 || status>=500) throw IOException("Temporary package service error: HTTP $status")
        check(status == 200) { "Server returned $status" }
        return conn.inputStream.limited(limit)
    } finally { conn.disconnect() }
}

data class Facility(val name: String, val type: String, val at: Point, val phone: String, val edited: String)
class Region {
    val nodes = HashMap<Long, Point>()
    val roads = HashSet<Road>()
    val facilities = mutableListOf<Facility>()
    val cells = mutableSetOf<String>()
    val dates = mutableSetOf<String>()
    private var usable:List<Road>?=null
    fun add(blob: ByteArray) {
        usable=null
        val json = JSONObject(GZIPInputStream(blob.inputStream()).limited(12_000_000).toString(Charsets.UTF_8))
        val n = json.getJSONObject("n")
        for (key in n.keys()) {
            val p = n.getJSONArray(key)
            nodes[key.toLong()] = Point(p.getDouble(0), p.getDouble(1))
        }
        val edges = json.getJSONArray("e")
        for (i in 0 until edges.length()) {
            val e = edges.getJSONArray(i)
            require(n.has(e.getString(0)) && n.has(e.getString(1)))
            val mask=e.getInt(4)
            require(mask in 0..15 && e.getLong(0)!=e.getLong(1) && e.getLong(2)>0)
            roads.add(Road(e.getLong(0), e.getLong(1), e.getLong(2), e.getString(3), mask, e.getString(5)))
        }
        val poi = json.getJSONArray("p")
        for (i in 0 until poi.length()) {
            val p = poi.getJSONArray(i)
            facilities.add(Facility(p.getString(4), p.getString(3), Point(p.getDouble(1), p.getDouble(2)), p.getString(5), p.getString(6)))
        }
    }
    fun traversable():List<Road> = usable ?: roads.filter {
        val a = nodes.getValue(it.a); val b = nodes.getValue(it.b)
        // Include all cells of the edge's bounding box, including diagonal crossings.
        a.cell in cells && b.cell in cells && (a.row==b.row || a.column==b.column ||
            ("${a.row}_${b.column}" in cells && "${b.row}_${a.column}" in cells))
    }.also {usable=it}
}

fun readRegion(ctx: Context, centre: Point): Region {
    val result = Region()
    val keys = coverage(centre, 15).toTypedArray()
    Store(ctx).use { store ->
        store.readableDatabase.rawQuery("SELECT id,observed,blob FROM cell WHERE id IN (${keys.joinToString { "?" }})", keys).use { c ->
            while (c.moveToNext()) {
                result.add(c.getBlob(2))
                result.cells.add(c.getString(0))
                result.dates.add(c.getString(1))
            }
        }
    }
    return result
}

class CacheWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val ctx = applicationContext
        val settings = ctx.getSharedPreferences("settings", 0)
        fun status(s: String) { settings.edit().putString("cacheStatus", s).apply() }
        try {
            val centre = Point(inputData.getDouble("lat", Double.NaN), inputData.getDouble("lon", Double.NaN))
            val base = settings.getString("base", "").orEmpty().trimEnd('/')
            fun bytes(file: String, limit: Int) = if (base.isEmpty()) ctx.assets.open("pilot/$file").limited(limit)
                else download("$base/$file", limit)
            val manifest = JSONObject(bytes("manifest.json", 2_000_000).toString(Charsets.UTF_8))
            require(manifest.getInt("version") == 1 && manifest.getString("crs") == "EPSG:4326")
            val observed = manifest.getString("observed")
            java.time.Instant.parse(observed)
            val catalog = manifest.getJSONObject("cells")
            val wanted = inputData.getStringArray("corridor")?.toSet() ?: coverage(centre, settings.getInt("radius", 15))
            var installed = 0
            Store(ctx).use { store ->
                val db = store.writableDatabase
                val limit = settings.getInt("limit", 128) * 1024L * 1024L
                for (id in wanted.filter { catalog.has(it) }) {
                    if (isStopped) return Result.retry()
                    val entry = catalog.getJSONArray(id)
                    val hash = entry.getString(0)
                    val size = entry.getInt(1)
                    require(hash.matches(Regex("[a-f0-9]{64}")) && size in 1..1_500_000)
                    val prior = db.rawQuery("SELECT hash,length(blob) FROM cell WHERE id=?", arrayOf(id)).use {
                        if (it.moveToFirst()) it.getString(0) to it.getLong(1) else null
                    }
                    if (prior?.first != hash) {
                        check(ctx.filesDir.usableSpace > size + 16_000_000L) { "Device storage low; existing cells retained" }
                        // `.bin` (never `.gz`): Android build tools transparently
                        // decompress `.gz` assets and strip the extension, which would
                        // break the content-addressed SHA-256 integrity check.
                        val payload = bytes("$hash.bin", size)
                        require(payload.size == size && MessageDigest.getInstance("SHA-256").digest(payload)
                            .joinToString("") { "%02x".format(it) } == hash) { "Package integrity check failed" }
                        Region().add(payload)
                        db.beginTransaction()
                        try {
                            val retained=db.rawQuery("SELECT COALESCE(SUM(length(blob)),0) FROM cell WHERE id<>?",arrayOf(id)).use {it.moveToFirst();it.getLong(0)}
                            check(retained+size<=limit) {"Storage limit reached; existing cells retained"}
                            db.execSQL("INSERT OR REPLACE INTO cell(id,hash,observed,downloaded,blob,pinned) VALUES(?,?,?,?,?,COALESCE((SELECT pinned FROM cell WHERE id=?),0))",
                                arrayOf(id, hash, observed, System.currentTimeMillis(), payload, id))
                            db.setTransactionSuccessful()
                        } finally {db.endTransaction()}
                    } else db.execSQL("UPDATE cell SET observed=? WHERE id=?", arrayOf(observed,id))
                    installed++
                    if (installed % 10 == 0) status("$installed / ${wanted.size} cells")
                }
            }
            status("$installed / ${wanted.size} cells available • ${if (installed == wanted.size) "complete requested area" else "partial or outside published coverage"}")
            return Result.success()
        } catch (ex: Exception) {
            status("Cache: ${ex.localizedMessage ?: "unavailable"}")
            return if (ex is IOException && runAttemptCount < 4) Result.retry() else Result.failure()
        }
    }
}

fun scheduleCache(ctx: Context, p: Point, corridor: Set<String>?=null) {
    val prefs = ctx.getSharedPreferences("settings", 0)
    val network = when {
        prefs.getString("base", "").isNullOrBlank() -> NetworkType.NOT_REQUIRED
        prefs.getBoolean("wifi", true) -> NetworkType.UNMETERED
        else -> NetworkType.CONNECTED
    }
    val manager=WorkManager.getInstance(ctx)
    val constraints=Constraints.Builder().setRequiredNetworkType(network).setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build()
    val batches=corridor?.chunked(120) ?: listOf(null)
    batches.forEach { batch->
        val data=Data.Builder().putDouble("lat",p.lat).putDouble("lon",p.lon)
        if(batch!=null) data.putStringArray("corridor",batch.toTypedArray())
        val request=OneTimeWorkRequestBuilder<CacheWorker>().setInputData(data.build()).setConstraints(constraints).build()
        manager.enqueueUniqueWork("regional-cache",if(corridor==null) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE,request)
    }
}
