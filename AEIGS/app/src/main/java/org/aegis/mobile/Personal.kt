package org.aegis.mobile

import android.content.Context
import androidx.compose.material3.*
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject

@Composable fun Places(ctx:Context,point:Point?,open:(Point)->Unit) {
    var name by remember {mutableStateOf("")}
    var data by remember {mutableStateOf(ctx.secret("places").ifEmpty {"[]"})}
    val places=JSONArray(data)
    Text("Saved on this device. Choose a point on the map first, or use your last GPS fix.")
    OutlinedTextField(name,{name=it.take(70)},label={Text("Place name (e.g. Home or Work)")})
    Button(enabled=name.isNotBlank() && point!=null,onClick={
        val p=point!!
        places.put(JSONObject().put("name",name).put("lat",p.lat).put("lon",p.lon))
        data=places.toString();ctx.saveSecret("places",data);name=""
    }) {Text("Save ${point?.let {"${it.lat}, ${it.lon}"} ?: "location"}")}
    if(places.length()==0) Text("No named locations saved.")
    for(i in 0 until places.length()) {
        val place=places.getJSONObject(i)
        TextButton(onClick={open(Point(place.getDouble("lat"),place.getDouble("lon")))}) {Text("Open ${place.getString("name")}")}
        TextButton(onClick={places.remove(i);data=places.toString();ctx.saveSecret("places",data)}) {Text("Remove ${place.getString("name")}")}
    }
}

@Composable fun Assistant(open:(String)->Unit) {
    var question by remember {mutableStateOf("")}
    var language by remember {mutableIntStateOf(0)}
    val topics=listOf(
        listOf("Flood • do not walk or drive through floodwater.","ಪ್ರವಾಹ • ಪ್ರವಾಹದ ನೀರಿನಲ್ಲಿ ನಡೆಯಬೇಡಿ ಅಥವಾ ವಾಹನ ಚಲಾಯಿಸಬೇಡಿ.","बाढ़ • बाढ़ के पानी में न पैदल चलें और न वाहन चलाएँ।"),
        listOf("Emergency kit • store water, food, a torch and essential medicines.","ತುರ್ತು ಕಿಟ್ • ನೀರು, ಆಹಾರ, ಟಾರ್ಚ್ ಮತ್ತು ಅಗತ್ಯ ಔಷಧಿಗಳನ್ನು ಇಟ್ಟುಕೊಳ್ಳಿ.","आपातकालीन किट • पानी, भोजन, टॉर्च और ज़रूरी दवाएँ रखें।"),
        listOf("Emergency contact • in India, open the dialler for 112 from SOS.","ತುರ್ತು ಸಂಪರ್ಕ • ಭಾರತದಲ್ಲಿ SOS ಮೂಲಕ 112 ಡಯಲರ್ ತೆರೆಯಿರಿ.","आपातकालीन संपर्क • भारत में SOS से 112 का डायलर खोलें।"),
        listOf("Offline map • install the regional package before losing connectivity.","ಆಫ್‌ಲೈನ್ ನಕ್ಷೆ • ಸಂಪರ್ಕ ಕಡಿತಗೊಳ್ಳುವ ಮೊದಲು ಪ್ರದೇಶದ ನಕ್ಷೆ ಸ್ಥಾಪಿಸಿ.","ऑफ़लाइन मानचित्र • इंटरनेट बंद होने से पहले क्षेत्र का नक्शा डाउनलोड करें।"))
    val sources=listOf("Ready.gov/floods","Ready.gov/kit","112.gov.in","AEGIS offline map guide")
    Text("Offline guide search • answers are retrieved from a fixed, attributed collection.")
    TextButton(onClick={language=(language+1)%3}) {Text(listOf("English","ಕನ್ನಡ","हिन्दी")[language])}
    OutlinedTextField(question,{question=it},label={Text("Search / ಹುಡುಕಿ / खोजें")})
    val matches=topics.indices.filter { i->topics[i].any { it.contains(question.trim(),true) } }
    if(matches.isEmpty()) Text("Insufficient information in the downloaded guides.")
    matches.forEach {i->
        Text(topics[i][language]);Text(sources[i],style=MaterialTheme.typography.labelSmall)
        TextButton(onClick={open(listOf("Preparedness","Preparedness","SOS","Offline maps")[i])}) {Text("Open related feature")}
    }
}
