package org.aegis.mobile

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.time.Instant

data class Observations(val records:Map<Long,Condition>,val checked:String)
fun observations(ctx: Context, refresh:Boolean=false):Observations {
    val file=AtomicFile(File(ctx.filesDir,"verified-roads.json"))
    if(!refresh && !file.baseFile.exists()) return Observations(emptyMap(),"never")
    val bytes=if(refresh) {
        val base=ctx.getSharedPreferences("settings",0).getString("service","").orEmpty()
        require(base.startsWith("https://")) {"Configure a trusted HTTPS operator service first"}
        download("$base/v1/roads",1_000_000)
    } else file.readFully()
    val json=JSONObject(bytes.toString(Charsets.UTF_8))
    val items=json.getJSONArray("observations")
    val checked=json.getString("checked")
    Instant.parse(checked)
    val records=buildMap {
        for(i in 0 until items.length()) {
            val item=items.getJSONObject(i)
            require(item.getString("source").isNotBlank())
            val expiry=Instant.parse(item.getString("expires")).toEpochMilli()
            put(item.getLong("osm_way"),Condition(item.getBoolean("verified_closed"),item.getDouble("exposure"),item.getDouble("uncertainty"),expiry))
        }
    }
    if(refresh) {
        val stream=file.startWrite()
        try { stream.write(bytes);file.finishWrite(stream) } catch(e:Exception) {file.failWrite(stream);throw e}
    }
    return Observations(records,checked)
}
