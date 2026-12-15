package org.aegis.mobile

import android.content.Context
import android.util.AtomicFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.File
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory

private const val feed = "https://sachet.ndma.gov.in/cap_public_website/rss/rss_karnataka.xml"
private val bulletinLink = Regex("""https://sachet\.ndma\.gov\.in/cap_public_website/FetchXMLFile\?identifier=[0-9]+""")
private const val cap = "urn:oasis:names:tc:emergency:cap:1.2"
private fun Element.text(tag:String) = getElementsByTagNameNS(cap,tag).item(0)?.textContent.orEmpty().trim()

private fun refreshBulletins(): JSONObject {
    val index = download(feed,800_000).toString(Charsets.UTF_8)
    require(index.contains("CAP Disaster Alert Feeds") || index.contains("<rss")) { "Unrecognized source index" }
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware=true
        setFeature("http://xml.org/sax/features/external-general-entities",false)
        setFeature("http://xml.org/sax/features/external-parameter-entities",false)
    }
    val list=JSONArray()
    for(link in bulletinLink.findAll(index).map { it.value }.distinct().take(6)) {
        val xml=download(link,1_500_000)
        require(!xml.toString(Charsets.UTF_8).contains("<!DOCTYPE",true))
        val root=factory.newDocumentBuilder().parse(xml.inputStream()).documentElement
        require(root.namespaceURI==cap && root.localName=="alert")
        if(root.text("status")!="Actual" || root.text("scope")!="Public") continue
        val info=root.getElementsByTagNameNS(cap,"info").item(0) as? Element
        list.put(JSONObject().put("link",link).put("authority",root.text("sender")).put("sent",root.text("sent"))
            .put("type",root.text("msgType")).put("expires",info?.text("expires").orEmpty())
            .put("event",info?.text("event").orEmpty()).put("severity",info?.text("severity").orEmpty())
            .put("area",info?.text("areaDesc").orEmpty()).put("instructions",info?.text("instruction").orEmpty()))
    }
    return JSONObject().put("checked",Instant.now().toString()).put("items",list)
}

@Composable fun Bulletins(ctx: Context,online:Boolean,open:(String)->Unit) {
    val file=remember { AtomicFile(File(ctx.filesDir,"karnataka-cap.json")) }
    var cache by remember { mutableStateOf(runCatching { JSONObject(file.readFully().toString(Charsets.UTF_8)) }.getOrNull()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    Text("NDMA SACHET • Karnataka bulletin history. Follow current official evacuation orders. This limited feed is not an all-clear or a road-condition service.")
    Button(enabled=online && !busy,onClick={ scope.launch {
        busy=true
        try {
            cache=withContext(Dispatchers.IO) {
                val updated=refreshBulletins()
                val out=file.startWrite()
                try { out.write(updated.toString().toByteArray()); file.finishWrite(out) }
                catch(e:Exception) { file.failWrite(out); throw e }
                updated
            }
            error=""
        } catch(e:Exception) { if(e is CancellationException) throw e; error="Refresh failed: ${e.localizedMessage}. Previous snapshot retained." }
        finally {busy=false}
    } }) { Text(if(busy) "Retrieving official bulletins…" else "Refresh latest six listed bulletins") }
    if(error.isNotBlank()) Text(error)
    Text("Last successful synchronization: ${cache?.optString("checked") ?: "never"}")
    val items=cache?.optJSONArray("items")
    if(items==null || items.length()==0) Text("No cached bulletins. Current conditions unknown.")
    for(i in 0 until (items?.length() ?: 0)) {
        val a=items!!.getJSONObject(i)
        val expiry=runCatching { Instant.parse(a.getString("expires")) }.getOrNull()
        val state=when { expiry==null -> "Expiry unknown"; expiry < Instant.now() -> "Expired"; else -> "Check latest authority updates" }
        Text("${a.getString("type")} • ${a.getString("severity")} • $state",style=MaterialTheme.typography.labelLarge)
        Text("${a.getString("event")} — ${a.getString("authority")}\n${a.getString("area")}\nIssued ${a.getString("sent")}\nExpires ${a.getString("expires")}\n${a.getString("instructions")}")
        TextButton(onClick={open(a.getString("link"))}) {Text("Official CAP document")}
        HorizontalDivider()
    }
}
