package org.aegis.mobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.work.*
import org.json.JSONObject
import java.net.URL
import java.security.KeyStore
import java.time.Instant
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

object Vault {
    @Synchronized private fun key(): SecretKey {
        val alias = "aegis-field-v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun seal(value: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }
    fun open(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return c.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
    }
}

fun Context.secret(key: String) = getSharedPreferences("private",0).getString(key,null)?.let(Vault::open).orEmpty()
fun Context.saveSecret(key: String, value: String) {
    check(getSharedPreferences("private",0).edit().putString(key,Vault.seal(value)).commit())
}

fun saveEvent(ctx: Context, kind: String, description: String, p: Point?, simulation: Boolean) {
    val event = JSONObject().put("kind",kind).put("description",description.take(1600)).put("observed",Instant.now().toString())
    p?.let { event.put("lat",it.lat).put("lon",it.lon) }
    Store(ctx).use { it.writableDatabase.execSQL("INSERT INTO outbox VALUES(?,?,?)",
        arrayOf(UUID.randomUUID().toString(),Vault.seal(event.toString()),if (simulation) "Simulation • local only" else "Pending")) }
    if (!simulation) scheduleSync(ctx)
}

fun scheduleSync(ctx: Context) {
    if (!ctx.getSharedPreferences("settings",0).getBoolean("sync",false)) return
    val work = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    WorkManager.getInstance(ctx).enqueueUniqueWork("private-sync",ExistingWorkPolicy.APPEND_OR_REPLACE,work)
}

fun api(base: String, path: String, method: String, token: String = "", body: String? = null): JSONObject {
    val c = URL(base.trimEnd('/') + path).openConnection() as HttpsURLConnection
    try {
        c.instanceFollowRedirects = false
        c.requestMethod = method
        c.connectTimeout = 12000
        c.readTimeout = 20000
        if (token.isNotBlank()) c.setRequestProperty("Authorization","Bearer $token")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type","application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        check(c.responseCode in 200..299) { "HTTP ${c.responseCode}" }
        if (c.responseCode == 204) return JSONObject()
        val text = c.inputStream.limited(100_000).toString(Charsets.UTF_8)
        return if (text.trimStart().startsWith("[")) JSONObject().put("items",org.json.JSONArray(text)) else JSONObject(text)
    } finally { c.disconnect() }
}

@Synchronized fun deviceToken(ctx:Context, base:String):String = ctx.secret("token:$base").ifBlank {
    api(base,"/v1/devices","POST").getString("token").also { ctx.saveSecret("token:$base",it) }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : Worker(ctx,params) {
    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = ctx.getSharedPreferences("settings",0)
        val base = prefs.getString("service","").orEmpty()
        if (!prefs.getBoolean("sync",false) || !base.startsWith("https://")) return Result.success()
        return try {
            Store(ctx).use { store ->
                store.writableDatabase.rawQuery("SELECT id,payload FROM outbox WHERE state='Pending' ORDER BY rowid",null).use { c ->
                    while (c.moveToNext() && !isStopped && prefs.getBoolean("sync",false) && prefs.getString("service","") == base) {
                        val token = deviceToken(ctx,base)
                        val id = c.getString(0)
                        val receipt = api(base,"/v1/events/$id","PUT",token,Vault.open(c.getString(1)))
                        check(receipt.getString("id") == id && receipt.getString("state") == "stored_by_server")
                        store.writableDatabase.execSQL("UPDATE outbox SET state='Stored by server • delivery unconfirmed' WHERE id=?",arrayOf(id))
                    }
                }
            }
            Result.success()
        } catch (e: Exception) {
            prefs.edit().putString("syncStatus","Pending • ${e.localizedMessage}").apply()
            Result.retry()
        }
    }
}
