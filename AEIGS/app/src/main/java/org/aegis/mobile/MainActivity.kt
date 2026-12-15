package org.aegis.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.*
import android.content.pm.PackageManager
import android.location.*
import android.net.*
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.WorkManager
import kotlinx.coroutines.*
import org.maplibre.android.MapLibre
import java.time.Instant
import kotlin.math.roundToInt

private val mangaluru = Point(12.87,74.85)
private val moodbidri = Point(13.07,74.995)
private val tabs = listOf("Home","Map","SOS","Alerts","Profile")

class MainActivity : ComponentActivity(), LocationListener {
    private val prefs by lazy { getSharedPreferences("settings",0) }
    private var gps by mutableStateOf<Location?>(null)
    private var online by mutableStateOf(false)
    private var locationStatus by mutableStateOf("Location permission not granted")
    private var lastCentre: Point? = null
    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { track() }
    private val net by lazy { getSystemService(ConnectivityManager::class.java) }
    private val listener = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network,c: NetworkCapabilities) { runOnUiThread { online = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) } }
        override fun onLost(n: Network) { runOnUiThread { online = net.getNetworkCapabilities(net.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true } }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        MapLibre.getInstance(this)
        net.registerDefaultNetworkCallback(listener)
        setContent { FieldApp() }
    }
    override fun onStart() { super.onStart(); track() }
    override fun onStop() { getSystemService(LocationManager::class.java).removeUpdates(this); super.onStop() }
    override fun onDestroy() { net.unregisterNetworkCallback(listener); super.onDestroy() }
    @SuppressLint("MissingPermission")
    private fun track() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            gps = null; locationStatus = "Precise GPS permission unavailable"; return
        }
        val lm = getSystemService(LocationManager::class.java)
        if (gps == null) gps = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        locationStatus = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) "Waiting for satellite fix" else "GPS disabled"
        if (LocationManager.GPS_PROVIDER in lm.allProviders) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,8000,10f,this)
    }
    override fun onProviderDisabled(provider: String) { locationStatus = "GPS unavailable • previous fix may be stale" }
    override fun onProviderEnabled(provider: String) { locationStatus = "Waiting for satellite fix" }
    @Deprecated("Android legacy callback")
    override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?) {}
    override fun onLocationChanged(loc: Location) {
        gps = loc; locationStatus = "GPS fix"
        val p = Point(loc.latitude,loc.longitude)
        if (prefs.getBoolean("auto",true) && (lastCentre?.metres(p) ?: Double.MAX_VALUE) >= prefs.getInt("movement",3)*1000) {
            lastCentre = p; scheduleCache(this,p)
        }
    }
    private fun external(intent: Intent, notice: (String)->Unit) {
        try { startActivity(intent) } catch (_: ActivityNotFoundException) { notice("No compatible application installed") }
    }
    @Composable private fun FieldApp() {
        var screen by rememberSaveable { mutableStateOf(if(prefs.getBoolean("onboarded",false)) "Home" else "Welcome") }
        var msg by remember { mutableStateOf("") }
        var rev by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        var cacheState by remember { mutableStateOf(prefs.getString("cacheStatus","No regional package installed").orEmpty()) }
        DisposableEffect(Unit) {
            val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == "cacheStatus") { cacheState = prefs.getString(key,"").orEmpty(); if (!cacheState.endsWith(" cells")) rev++ }
            }
            prefs.registerOnSharedPreferenceChangeListener(l)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(l) }
        }
        val fix = gps?.let { Point(it.latitude,it.longitude) }
        var manual by remember { mutableStateOf<Point?>(null) }
        val centre = manual ?: fix ?: mangaluru
        var region by remember { mutableStateOf(Region()) }
        var loading by remember { mutableStateOf(false) }
        LaunchedEffect(centre.cell,rev) {
            loading = true
            try { region = withContext(Dispatchers.IO) { readRegion(this@MainActivity,centre) } }
            catch (e: Exception) { if (e is CancellationException) throw e; region = Region(); msg = "Cannot read cached geography: ${e.message}" }
            finally { loading = false }
        }
        val report: (String)->Unit = { msg = it }
        fun go(s: String) { msg = ""; screen = s }
        BackHandler(screen != "Home") { go("Home") }
        var dest by remember { mutableStateOf<Point?>(null) }
        var start by remember { mutableStateOf<Point?>(null) }
        var pickStart by remember { mutableStateOf(false) }
        var homeTools by rememberSaveable { mutableStateOf(false) }
        var mapAdvanced by rememberSaveable { mutableStateOf(false) }
        var drive by rememberSaveable { mutableStateOf(false) }
        var mode by remember { mutableStateOf(Mode.SHORTEST) }
        var journey by remember { mutableStateOf<Journey?>(null) }
        var hazards by remember { mutableStateOf<Observations?>(null) }
        LaunchedEffect(Unit) { runCatching { withContext(Dispatchers.IO) { observations(this@MainActivity) } }.onSuccess { hazards=it }.onFailure { msg="Road observations unreadable; routing unavailable." } }
        var hazardClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(hazards) {
            hazardClock=System.currentTimeMillis()
            for(expiry in hazards?.records.orEmpty().values.map {it.expires}.distinct().sorted()) {
                if(expiry>System.currentTimeMillis()) {delay(expiry-System.currentTimeMillis()); hazardClock=System.currentTimeMillis()}
            }
        }
        var routeText by remember { mutableStateOf("Tap a cached road or select a facility.") }
        val origin = start ?: fix
        LaunchedEffect(region,origin,dest,drive,mode,hazards,hazardClock) {
            journey = null
            val a = origin; val b = dest
            if (a == null || b == null) { routeText = "Choose both endpoints, or use GPS for the start."; return@LaunchedEffect }
            if (a.cell !in region.cells || b.cell !in region.cells || region.dates.size != 1) {
                routeText = "Insufficient data: endpoints need coverage from one consistent extract."; return@LaunchedEffect
            }
            routeText = "Calculating on device…"
            val conditions=hazards ?: run {routeText="Waiting for cached road observations";return@LaunchedEffect}
            journey = withContext(Dispatchers.Default) { route(region.nodes,region.traversable(),a,b,drive,mode,conditions.records) }
            routeText = journey?.let { "${it.metres.roundToInt()} m by road • ~${(it.seconds/60).roundToInt()} min • conditions unverified. Endpoints snapped within 100 m." }
                ?: "No traversable route found in the cached graph and selected access profile."
        }
        var simulation by remember { mutableStateOf(prefs.getBoolean("simulation",true)) }
        AegisTheme {
            Scaffold(
                containerColor = AegisBlack,
                bottomBar = {
                    Column {
                        HorizontalDivider(color = AegisLine)
                        NavigationBar(containerColor = AegisBlack, tonalElevation = 0.dp) { tabs.forEach { tab ->
                            val glyph = when(tab) { "Home"->"⌂"; "Map"->"◎"; "SOS"->"SOS"; "Alerts"->"!"; else->"●" }
                            NavigationBarItem(
                                selected = screen == tab,
                                onClick = { go(tab) },
                                icon = { Text(glyph, fontWeight = FontWeight.Bold, fontSize = if (glyph == "SOS") 11.sp else 18.sp) },
                                label = { Text(tab) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AegisBlack,
                                    selectedTextColor = AegisOrange,
                                    indicatorColor = AegisOrange,
                                    unselectedIconColor = AegisMuted,
                                    unselectedTextColor = AegisMuted
                                )
                            )
                        } }
                    }
                }
            ) { padding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .background(Brush.verticalGradient(listOf(Color(0xFF0C0C0C), AegisBlack)))
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    BrandBar()
                    PageTitle(screen)
                    StatusPill(online, locationStatus)
                    if (msg.isNotBlank()) {
                        AegisPanel {
                            Text(msg, color = AegisOrange, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    when(screen) {
                        "Welcome"-> {
                            AegisPanel {
                                SectionLabel("OFFLINE-FIRST PILOT")
                                Text("From Disaster Awareness to Intelligent Survival.",style=MaterialTheme.typography.titleLarge,color=AegisWhite)
                                Text("AEGIS stores real road data on your phone. Allow precise location to prepare nearby maps as you move while the app is open. You may browse the pilot area manually instead. Private records stay on this device unless you enable sync.",color=AegisMuted)
                            }
                            PrimaryAction("Continue with foreground GPS", "Recommended for live map centring and distance") {
                                prefs.edit().putBoolean("onboarded",true).apply();go("Home")
                                permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))
                            }
                            Action("Continue without location") {prefs.edit().putBoolean("onboarded",true).apply();go("Home")}
                        }
                        "Home" -> {
                            AegisPanel {
                                Text("From Disaster Awareness to Intelligent Survival.",style=MaterialTheme.typography.titleMedium,color=AegisWhite)
                                Text("Karnataka pilot • Mangaluru and Moodbidri",style=MaterialTheme.typography.bodyMedium,color=AegisOrange)
                                Text(gps?.let { "${it.latitude}, ${it.longitude} • ±${it.accuracy.roundToInt()} m\nLast fix: ${Instant.ofEpochMilli(it.time)}" } ?: "Coordinates unavailable. You can browse a pilot region without sharing your location.",style=MaterialTheme.typography.bodySmall,color=AegisMuted)
                            }
                            val facility = remember(region, fix, centre) {
                                region.facilities.filter { it.type == "hospital" || it.type == "clinic" }
                                    .minByOrNull { it.at.metres(fix ?: centre) }
                            }
                            if (gps == null) PrimaryAction("Use my location", "Enables precise GPS while the app is open") {
                                permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))
                            }
                            if (facility != null) {
                                PrimaryAction("Route to nearest hospital",
                                    "${facility.name.ifBlank { "Mapped facility" }} • ${facility.at.metres(fix ?: centre).roundToInt()} m straight-line") {
                                    dest = facility.at; manual = facility.at; start = null; go("Map")
                                }
                            } else if (region.cells.isEmpty()) {
                                PrimaryAction("Install offline map", "Load the bundled Mangaluru pilot") { go("Offline maps") }
                            }
                            PrimaryAction("Open map", "Tap any road to choose a destination") { go("Map") }
                            Action(if (homeTools) "Hide extra tools" else "More tools") { homeTools = !homeTools }
                            if (homeTools) {
                                SectionLabel("ALL TOOLS")
                                listOf("Offline maps","Facilities","Preparedness","Preparedness assistant","Community report","Family check-in","Records","Notification centre","Saved locations").forEach { Action(it) { go(it) } }
                            }
                        }
                        "Map" -> {
                            Text("© OpenStreetMap contributors • ODbL • ${region.dates.sorted().joinToString().ifBlank { "No extract loaded" }}")
                            region.dates.minOrNull()?.let {
                                val age=java.time.Duration.between(Instant.parse(it),Instant.now()).toDays()
                                Text("Oldest loaded map: $age days${if(age>30) " • outdated snapshot" else ""}. Current road conditions are separate.")
                            }
                            if (loading) LinearProgressIndicator()
                            if (centre.cell !in region.cells) Text("Outside loaded coverage. Roads and routing may be unavailable here.")
                            key(centre.cell,manual) { FieldMap(region,centre,fix,dest,journey) { if (pickStart) { start=it; pickStart=false } else dest=it } }
                            dest?.let { Text("Selected destination: ${it.lat}, ${it.lon}") }
                            Text("Orange grid: cached cells • tap for ${if (pickStart) "origin" else "destination"}",style=MaterialTheme.typography.bodySmall,color=AegisMuted)
                            Text(routeText,style=MaterialTheme.typography.bodyMedium)
                            SectionLabel("ROUTE")
                            if (dest == null) Text("Tap any road on the map to choose a destination. Use “Set start on map” only if you are not starting from your GPS fix.",style=MaterialTheme.typography.bodySmall,color=AegisMuted)
                            Action("Set start on map") { pickStart=true }
                            if (start != null) Action("Use last GPS fix as start") { start=null; pickStart=false }
                            Action(if(drive) "Travel: driving" else "Travel: walking") { drive=!drive }
                            Action(if (mapAdvanced) "Hide options" else "More options") { mapAdvanced = !mapAdvanced }
                            if (mapAdvanced) {
                                Action("Compare: ${mode.name.lowercase()}") { mode=Mode.entries[(mode.ordinal+1)%3] }
                                if (mode==Mode.EXPOSURE) Text("Verified closures excluded. Exposure and unknown conditions add time-proportional penalties. Alternatives can coincide.")
                                Text("Road observation sync: ${hazards?.checked ?: "unknown"} • ${hazards?.records?.values?.count { it.expires>hazardClock } ?: 0} unexpired way records",style=MaterialTheme.typography.bodySmall,color=AegisMuted)
                                if(online) Action("Refresh operator road observations") {scope.launch {
                                    try { hazards=withContext(Dispatchers.IO) { observations(this@MainActivity,true) } }
                                    catch(e:Exception) {msg="Refresh unavailable: ${e.localizedMessage}"}
                                }}
                            }
                            journey?.let { path->
                                var alternativeText by remember(path,mode) { mutableStateOf("") }
                                PrimaryAction("Show route alternatives", "${path.metres.roundToInt()} m • ${(path.seconds/60).roundToInt()} min • compare real paths") {scope.launch {
                                    val a=origin ?: return@launch; val b=dest ?: return@launch
                                    alternativeText=withContext(Dispatchers.Default) {
                                        routeAlternatives(region.nodes,region.traversable(),a,b,drive,mode,
                                            hazards?.records.orEmpty(),hazardClock)
                                            .joinToString("\n\n"){it.explanation}
                                            .ifBlank{"No distinct alternative exists in the cached graph for these criteria."}
                                    }
                                }}
                                if(alternativeText.isNotBlank()) Text(alternativeText,style=MaterialTheme.typography.bodySmall)
                                if (mapAdvanced) {
                                    Text("${path.unverifiedMetres.roundToInt()} m without current observations • estimated weighted exposure ${path.exposureSeconds.roundToInt()} s",style=MaterialTheme.typography.bodySmall,color=AegisMuted)
                                    var showSteps by remember {mutableStateOf(false)}
                                    Action(if(showSteps) "Hide manoeuvres" else "Show graph-derived manoeuvres") {showSteps=!showSteps}
                                    if(showSteps) path.instructions.forEachIndexed {i,line->Text("${i+1}. $line")}
                                    var comparison by remember(path,mode) { mutableStateOf("") }
                                    Action("Compare all route criteria") {scope.launch {
                                        val a=origin ?: return@launch; val b=dest ?: return@launch
                                        comparison=withContext(Dispatchers.Default) {
                                            val roads=region.traversable()
                                            Mode.entries.joinToString("\n") { criterion->
                                                val candidate=route(region.nodes,roads,a,b,drive,criterion,hazards?.records.orEmpty())
                                                "${criterion.name.lowercase()}: "+(candidate?.let {"${it.metres.roundToInt()} m, ${(it.seconds/60).roundToInt()} min, ${it.unverifiedMetres.roundToInt()} m unverified"} ?: "no route")
                                            }
                                        }
                                    }}
                                    if(comparison.isNotBlank()) Text(comparison)
                                }
                            }
                            if (mapAdvanced) {
                                journey?.let { planned->Action("Prefetch cells beside this route") {
                                    val corridor=buildSet { planned.points.map {it.cell}.distinct().forEach { id->
                                        val (row,col)=id.split("_").map(String::toInt)
                                        for(y in row-1..row+1) for(x in col-1..col+1) add("${y}_${x}")
                                    } }
                                    scheduleCache(this@MainActivity,centre,corridor); msg="Route corridor queued: ${corridor.size} cells"
                                } }
                                dest?.let { Action("Save destination") { saveSecret("destination","${it.lat},${it.lon}"); msg="Destination saved locally" } }
                                Action("Offline maps") { go("Offline maps") }
                            }
                        }
                        "Offline maps" -> {
                            Text(cacheState); Text("Map window: ${region.cells.size} cached cells. ${if (loading) "Reading…" else ""}")
                            Text("Bundled pilot cells can be installed offline. New provider data needs internet. Auto-cache uses foreground GPS only.")
                            fun request(p: Point) { manual=p; scheduleCache(this@MainActivity,p); msg="Cache work queued (battery, storage and network constraints apply)." }
                            Action("Install around Mangaluru") { request(mangaluru) }; Action("Install around Moodbidri") { request(moodbidri) }
                            fix?.let { Action("Cache around my GPS fix") { request(it); manual=null } }
                            Action("View coverage map") { go("Map") }
                            Action("Pin loaded cells") {
                                Store(this@MainActivity).use { s -> region.cells.forEach { s.writableDatabase.execSQL("UPDATE cell SET pinned=1 WHERE id=?",arrayOf(it)) } }; msg="Loaded cells pinned"
                            }
                            Action("Delete unpinned map cells") {
                                Store(this@MainActivity).use { msg="${it.writableDatabase.delete("cell","pinned=0",null)} unpinned cells removed" }; rev++
                            }
                            Action("Unpin all cells") { Store(this@MainActivity).use { it.writableDatabase.execSQL("UPDATE cell SET pinned=0") }; msg="Pins cleared" }
                            Action("Cache settings") { go("Settings") }
                        }
                        "Facilities" -> {
                            Text("OSM mapped facilities • operational status and capacity unverified. Distances are straight-line from ${if(fix==null) "selected map centre" else "last GPS fix"}.")
                            val nearby = remember(region,fix,centre) { region.facilities.sortedBy { it.at.metres(fix ?: centre) }.take(35) }
                            if (nearby.isEmpty()) Text("No mapped facilities in the loaded cells.")
                            nearby.forEach { f -> Action("${f.name.ifBlank { f.type }} • ${f.type} • ${f.at.metres(fix ?: centre).roundToInt()} m\nOSM edit ${f.edited} ${f.phone}") { dest=f.at; go("Map") } }
                        }
                        "SOS","Community report","Family check-in" -> key(screen) {
                            var detail by rememberSaveable { mutableStateOf("") }
                            var include by remember { mutableStateOf(false) }
                            Text(if(simulation) "SIMULATION • local records only. Calling and SMS disabled." else "Private record. Saving does not dispatch assistance. Calls and SMS need compatible network service.")
                            TextButton(onClick={ simulation=!simulation; prefs.edit().putBoolean("simulation",simulation).apply() }) { Text(if(simulation) "Switch to real workflow" else "Use simulation") }
                            Input("Emergency type / check-in / observation",detail) { detail=it.take(1200) }
                            Action("Include last GPS fix: ${if(include) "yes" else "no"}") { include=!include }
                            val description = detail + if(include) gps?.let { "\nGPS ${it.latitude}, ${it.longitude} ±${it.accuracy} m at ${Instant.ofEpochMilli(it.time)}" } ?: "\nGPS unavailable" else ""
                            PrimaryAction("Save ${if(simulation) "simulation" else "private record"} locally",
                                "Stored on this phone • delivery is not confirmed") {
                                if(detail.isBlank()) msg="Enter an emergency type, observation or check-in first."
                                else { saveEvent(this@MainActivity,when(screen){"SOS"->"assistance"; "Community report"->"report"; else->"checkin"},description,if(include) fix else null,simulation); msg="Saved locally • delivery unconfirmed"; detail="" }
                            }
                            if(!simulation && screen=="SOS") {
                                Action("Open 112 dialler") { external(Intent(Intent.ACTION_DIAL,Uri.parse("tel:112")),report) }
                                val number=secret("contact")
                                if(number.isNotBlank()) {
                                    Action("Dial trusted contact") { external(Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",number,null)),report) }
                                    Action("Compose SMS to trusted contact") { external(Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",number,null)).putExtra("sms_body",description),report) }
                                } else Action("Set trusted contact") { go("Profile") }
                            }
                            if(screen=="Family check-in" && !simulation) Family(this@MainActivity,online)
                            Action("View saved records") { go("Records") }
                        }
                        "Records" -> {
                            var records by remember { mutableStateOf(emptyList<String>()) }
                            LaunchedEffect(rev) { records=withContext(Dispatchers.IO) {
                                Store(this@MainActivity).use { it.readableDatabase.rawQuery("SELECT payload,state FROM outbox ORDER BY rowid DESC",null).use { c ->
                                    buildList { while(c.moveToNext()) { val item=org.json.JSONObject(Vault.open(c.getString(0))); add("${item.getString("kind")} • ${c.getString(1)}\n${item.getString("description")}\n${item.getString("observed")}") } }
                                } }
                            } }
                            Text("Pending records remain on this device until private sync is enabled.")
                            if(records.isEmpty()) Text("No local records.")
                            records.forEach { Text(it); HorizontalDivider() }
                            Action("Refresh records") { rev++ }
                        }
                        "Alerts" -> {
                            Bulletins(this@MainActivity,online) { external(Intent(Intent.ACTION_VIEW,Uri.parse(it)),report) }
                            Text("During an emergency, follow the issuing authority’s evacuation instructions.")
                            Action("Open NDMA SACHET") { external(Intent(Intent.ACTION_VIEW,Uri.parse("https://sachet.ndma.gov.in/")),report) }
                        }
                        "Profile" -> {
                            var contact by remember { mutableStateOf(secret("contact")) }
                            var profile by remember { mutableStateOf(secret("profile")) }
                            Input("Trusted emergency phone",contact) { contact=it }
                            Input("Household, accessibility and personal needs (optional)",profile) { profile=it }
                            Action("Save on device") {
                                if(contact.isNotBlank() && !contact.matches(Regex("\\+?[0-9 -]{3,20}"))) msg="Check telephone number"
                                else { saveSecret("contact",contact); saveSecret("profile",profile); msg="Profile saved on device" }
                            }
                            Action("Open saved destination") {
                                val pair=secret("destination").split(",")
                                if(pair.size==2) { dest=Point(pair[0].toDouble(),pair[1].toDouble()); manual=dest; go("Map") } else msg="No saved destination"
                            }
                            Action("Settings") { go("Settings") }; Action("Data sources") { go("Sources") }
                            Action("Notification centre") {go("Notification centre")}
                            Action("Saved locations") {go("Saved locations")}
                            Action("Privacy and permissions") {go("Privacy")}
                        }
                        "Privacy" -> {
                            Text("AEGIS does not continuously transmit GPS. Regional downloads disclose the selected cells to your provider. Each private report includes coordinates only when you select that option.")
                            Text("The profile, contact and saved locations stay encrypted on this phone. WorkManager can retain requested cache centres in its app-private database.")
                            Action("Android app permission controls") { external(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")),report) }
                            Action("Sharing and account settings") {go("Settings")}
                        }
                        "Preparedness assistant"->Assistant {go(it)}
                        "Notification centre"->NotificationCentre(this@MainActivity,online,fix!=null,cacheState,hazards) {go(it)}
                        "Saved locations"->Places(this@MainActivity,dest ?: fix) {dest=it;manual=it;go("Map")}
                        "Settings" -> Settings(report)
                        "Sources" -> Text("Roads, mapped waterways and point facilities: © OpenStreetMap contributors, ODbL 1.0; Geofabrik Southern Zone extract (WGS84). Coverage is not verification of road condition. No verified shelter, elevation, live flood or satellite feed installed. No flood prediction model is active.")
                        "Preparedness" -> Preparedness()
                    }
                }
            }
        }
    }
    @Composable private fun Settings(notice:(String)->Unit) {
        val scope=rememberCoroutineScope()
        var deletePrompt by remember { mutableStateOf(false) }
        var base by remember { mutableStateOf(prefs.getString("base","").orEmpty()) }
        var service by remember { mutableStateOf(prefs.getString("service","").orEmpty()) }
        var radius by remember { mutableIntStateOf(prefs.getInt("radius",15)) }
        var movement by remember { mutableIntStateOf(prefs.getInt("movement",3)) }
        var limit by remember { mutableIntStateOf(prefs.getInt("limit",128)) }
        var wifi by remember { mutableStateOf(prefs.getBoolean("wifi",true)) }
        var auto by remember { mutableStateOf(prefs.getBoolean("auto",true)) }
        var sync by remember { mutableStateOf(prefs.getBoolean("sync",false)) }
        Text("Location is used while AEGIS is visible. Download requests reveal selected cells to the configured provider. Private sync sends pending non-simulation records to the selected service.")
        Input("HTTPS regional package directory (blank: bundled pilot)",base) {base=it}
        Input("HTTPS private service origin",service) {service=it}
        Action("Radius: $radius km") {radius=if(radius==15) 10 else radius+1}
        Action("Movement threshold: $movement km") {movement=if(movement==3) 2 else 3}
        Action("Cache limit: $limit MiB") {limit=if(limit>=256) 32 else limit*2}
        Action("Unmetered downloads: $wifi") {wifi=!wifi}
        Action("Automatic foreground cache: $auto") {auto=!auto}
        Action("Consent to private synchronization: $sync") {sync=!sync}
        Action("Apply settings") {
            fun valid(url:String)=runCatching { val uri=java.net.URI(url); uri.scheme=="https" && uri.host!=null && uri.userInfo==null && uri.query==null && uri.fragment==null }.getOrDefault(false)
            if((base.isNotBlank() && !valid(base)) || (service.isNotBlank() && !valid(service)) || (sync && service.isBlank())) notice("Use valid HTTPS endpoints before enabling network features.")
            else {
                prefs.edit().putString("base",base.trimEnd('/')).putString("service",service.trimEnd('/')).putInt("radius",radius)
                    .putInt("movement",movement).putInt("limit",limit).putBoolean("wifi",wifi).putBoolean("auto",auto).putBoolean("sync",sync).commit()
                WorkManager.getInstance(this).cancelUniqueWork("regional-cache")
                if(sync) scheduleSync(this) else WorkManager.getInstance(this).cancelUniqueWork("private-sync")
                lastCentre=null; notice("Settings saved")
            }
        }
        Action("Delete server account and server records") { deletePrompt=true }
        if(deletePrompt) AlertDialog(onDismissRequest={deletePrompt=false},title={Text("Delete remote account?")},
            text={Text("The configured service will delete the device identity, its private records and any group it owns. Local records remain on this phone.")},
            confirmButton={TextButton(onClick={
                deletePrompt=false
                val origin=prefs.getString("service","").orEmpty()
                scope.launch {
                    try {
                        val token=secret("token:$origin")
                        require(token.isNotBlank()) {"No registered account for the saved service"}
                        sync=false; prefs.edit().putBoolean("sync",false).commit()
                        WorkManager.getInstance(this@MainActivity).cancelUniqueWork("private-sync")
                        withContext(Dispatchers.IO) {api(origin,"/v1/device","DELETE",token)}
                        saveSecret("token:$origin",""); notice("Account deletion confirmed")
                    } catch(e:Exception) {notice("Deletion unconfirmed: ${e.localizedMessage}")}
                }
            }){Text("Delete remote account")}},dismissButton={TextButton(onClick={deletePrompt=false}){Text("Cancel")}})
    }
    @Composable private fun Preparedness() {
        var query by remember { mutableStateOf("") }
        var lang by remember { mutableIntStateOf(0) }
        Text("Offline preparedness checklist • based on Ready.gov/kit and Ready.gov/floods")
        Action(listOf("English","ಕನ್ನಡ","हिन्दी")[lang]) { lang=(lang+1)%3 }
        Input("Search checklist",query) {query=it}
        val checklist=listOf("Pack drinking water and non-perishable food","Keep a torch, batteries and a radio ready",
            "Pack essential medications and copies of documents","Agree on a family meeting point and contact",
            "Follow official evacuation instructions","Never walk or drive through floodwater")
        val translated=when(lang) {
            1->listOf("ಕುಡಿಯುವ ನೀರು ಮತ್ತು ಕೆಡದ ಆಹಾರ ಸಿದ್ಧವಾಗಿಡಿ","ಟಾರ್ಚ್, ಬ್ಯಾಟರಿ ಮತ್ತು ರೇಡಿಯೊ ಸಿದ್ಧವಾಗಿಡಿ","ಅಗತ್ಯ ಔಷಧಿ ಮತ್ತು ದಾಖಲೆಗಳ ಪ್ರತಿಗಳನ್ನು ಇಟ್ಟುಕೊಳ್ಳಿ","ಕುಟುಂಬದವರು ಸೇರುವ ಸ್ಥಳ ಮತ್ತು ಸಂಪರ್ಕ ವ್ಯಕ್ತಿಯನ್ನು ನಿಗದಿಪಡಿಸಿ","ಸ್ಥಳಾಂತರದ ಅಧಿಕೃತ ಸೂಚನೆಗಳನ್ನು ಅನುಸರಿಸಿ","ಪ್ರವಾಹದ ನೀರಿನಲ್ಲಿ ನಡೆಯಬೇಡಿ ಅಥವಾ ವಾಹನ ಚಲಾಯಿಸಬೇಡಿ")
            2->listOf("पीने का पानी और लंबे समय तक टिकने वाला भोजन रखें","टॉर्च, बैटरी और रेडियो तैयार रखें","ज़रूरी दवाएँ और दस्तावेज़ों की प्रतियाँ रखें","परिवार के मिलने की जगह और संपर्क व्यक्ति तय करें","निकासी के आधिकारिक निर्देशों का पालन करें","बाढ़ के पानी में न पैदल चलें और न वाहन चलाएँ")
            else->checklist
        }
        checklist.forEachIndexed {index,line ->
            if(!translated[index].contains(query,true)) return@forEachIndexed
            var checked by remember(line) { mutableStateOf(prefs.getBoolean(line,false)) }
            Action("${if(checked) "Done" else "To do"} • ${translated[index]}") {checked=!checked; prefs.edit().putBoolean(line,checked).apply()}
        }
    }
}

@Composable private fun Action(label:String,onClick:()->Unit) {
    val lines = label.split("\n", limit = 2)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AegisSurface)
            .border(1.dp, AegisLine, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(18.dp)
                .background(AegisOrange, RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(lines[0], style = MaterialTheme.typography.bodyLarge, color = AegisWhite)
            if (lines.size > 1) Text(lines[1], style = MaterialTheme.typography.bodySmall, color = AegisMuted)
        }
        Spacer(Modifier.width(10.dp))
        Text("›", color = AegisOrange, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    }
}
@Composable private fun Input(label:String,value:String,change:(String)->Unit) {
    OutlinedTextField(
        value, change,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AegisOrange,
            unfocusedBorderColor = AegisLine,
            focusedLabelColor = AegisOrange,
            unfocusedLabelColor = AegisMuted,
            cursorColor = AegisOrange,
            focusedContainerColor = AegisSurface,
            unfocusedContainerColor = AegisSurface,
            focusedTextColor = AegisWhite,
            unfocusedTextColor = AegisWhite
        )
    )
}
