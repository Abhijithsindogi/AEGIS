package org.aegis.mobile

import android.content.Context
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable fun Family(ctx:Context,online:Boolean) {
    val base=ctx.getSharedPreferences("settings",0).getString("service","").orEmpty()
    var invite by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    fun request(block:(String)->String) {
        if(!online || base.isBlank()) {message="Connect to the configured private service to manage membership.";return}
        scope.launch {
            busy=true
            try { message=withContext(Dispatchers.IO) {block(deviceToken(ctx,base))} }
            catch(e:Exception) {if(e is CancellationException) throw e; message="Service did not confirm this change: ${e.localizedMessage}"}
            finally {busy=false}
        }
    }
    Text("Creating or joining shares subsequent synchronized check-ins with group members, including coordinates only if attached. There is no continuous location broadcast. Leaving as owner dissolves the group.")
    Button(enabled=!busy,onClick={ request { "One-use invite (valid one hour): "+api(base,"/v1/family/invite","POST",it).getString("invite") } }) { Text("Create group / renew invitation") }
    OutlinedTextField(invite,{invite=it.take(48)},label={Text("One-use family invite")})
    Button(enabled=!busy && invite.length==48,onClick={request {api(base,"/v1/family/join","POST",it,JSONObject().put("invite",invite).toString()); "Membership confirmed"} }) {Text("Join and share future check-ins")}
    Button(enabled=!busy,onClick={ request {
        val members=api(base,"/v1/family/checkins","GET",it).getJSONArray("items")
        (0 until members.length()).joinToString("\n") { i->members.getJSONObject(i).let { a-> "${a.optString("description")} • last reported ${a.optString("observed")} • synced ${a.optString("received")}" } }.ifBlank {"No shared check-ins."}
    } }) {Text("Read last reported check-ins")}
    Button(enabled=!busy,onClick={request {api(base,"/v1/family","DELETE",it); "Membership revoked by server"} }) {Text("Leave group and revoke access")}
    androidx.compose.foundation.text.selection.SelectionContainer {Text(message)}
}
