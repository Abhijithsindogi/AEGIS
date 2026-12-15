package org.aegis.mobile

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.*
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point as GeoPoint
import kotlin.math.abs

private fun Point.geo() = GeoPoint.fromLngLat(lon, lat)
private val blankStyle = """{"version":8,"sources":{},"layers":[{"id":"base","type":"background","paint":{"background-color":"#000000"}}]}"""

@Composable
fun FieldMap(region: Region, centre: Point, fix: Point?, destination:Point?, route: Journey?, onSelect: (Point)->Unit) {
    val ctx = LocalContext.current
    val view = remember { MapView(ctx).apply { onCreate(null) } }
    val select by rememberUpdatedState(onSelect)
    var style by remember { mutableStateOf<Style?>(null) }
    var camera by remember { mutableStateOf(centre) }
    DisposableEffect(view) {
        view.onStart(); view.onResume()
        view.getMapAsync { map ->
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(centre.lat,centre.lon),14.0))
            map.addOnCameraIdleListener { map.cameraPosition.target?.let { camera = Point(it.latitude,it.longitude) } }
            map.addOnMapClickListener { select(Point(it.latitude,it.longitude)); true }
            map.setStyle(Style.Builder().fromJson(blankStyle)) { active ->
                active.addSource(GeoJsonSource("coverage"))
                active.addLayer(LineLayer("coverage-line","coverage").withProperties(lineColor("#FF7A1A"),lineWidth(1f),lineOpacity(0.45f)))
                for ((id,color,width) in listOf(Triple("water","#26323A",2f),Triple("roads","#B9B9B9",1.6f),Triple("arterial","#FFFFFF",2.6f),Triple("journey","#FF7A1A",6f))) {
                    active.addSource(GeoJsonSource(id))
                    active.addLayer(LineLayer("$id-line",id).withProperties(lineColor(color),lineWidth(width)))
                }
                active.addSource(GeoJsonSource("fix"))
                active.addLayer(CircleLayer("device","fix").withProperties(circleColor("#FFFFFF"),circleRadius(6f),circleStrokeColor("#FF7A1A"),circleStrokeWidth(3f)))
                active.addSource(GeoJsonSource("goal"))
                active.addLayer(CircleLayer("goal-point","goal").withProperties(circleColor("#FF7A1A"),circleRadius(7f),circleStrokeColor("#FFFFFF"),circleStrokeWidth(2f)))
                style = active
            }
        }
        onDispose { style = null; view.onPause(); view.onStop(); view.onDestroy() }
    }
    LaunchedEffect(style,region,camera) {
        val current = style ?: return@LaunchedEffect
        val geometry = withContext(Dispatchers.Default) {
            val groups = mutableMapOf<String,MutableList<List<GeoPoint>>>()
            region.roads.forEach {
                val a = region.nodes.getValue(it.a)
                if (abs(camera.lat-a.lat) <= .04 && abs(camera.lon-a.lon) <= .04) {
                    val group=when(it.kind) {
                        "river","canal","stream","drain","ditch"->"water"
                        "motorway","trunk","primary","secondary"->"arterial"
                        else->"roads"
                    }
                    groups.getOrPut(group) { mutableListOf() }.add(listOf(a.geo(),region.nodes.getValue(it.b).geo()))
                }
            }
            val boxes = region.cells.map { id ->
                val (r,c) = id.split("_").map { it.toInt()/50.0 }
                listOf(Point(r,c),Point(r+.02,c),Point(r+.02,c+.02),Point(r,c+.02),Point(r,c)).map { it.geo() }
            }
            groups["coverage"]=boxes.toMutableList()
            listOf("roads","arterial","water","coverage").associateWith { MultiLineString.fromLngLats(groups[it].orEmpty()) }
        }
        geometry.forEach {(key,value)->current.getSourceAs<GeoJsonSource>(key)?.setGeoJson(value)}
    }
    LaunchedEffect(route,style) {
        val points = route?.points.orEmpty().map { it.geo() }
        style?.getSourceAs<GeoJsonSource>("journey")?.setGeoJson(
            MultiLineString.fromLngLats(if (points.size >= 2) listOf(points) else emptyList()))
    }
    LaunchedEffect(fix,style) {
        style?.getSourceAs<GeoJsonSource>("fix")?.setGeoJson(fix?.geo()?.toJson() ?: """{"type":"FeatureCollection","features":[]}""")
    }
    LaunchedEffect(destination,style) {
        style?.getSourceAs<GeoJsonSource>("goal")?.setGeoJson(destination?.geo()?.toJson() ?: """{"type":"FeatureCollection","features":[]}""")
    }
    AndroidView(factory = { view }, modifier = Modifier
        .fillMaxWidth()
        .height(330.dp)
        .clip(RoundedCornerShape(18.dp))
        .border(1.dp, AegisLine, RoundedCornerShape(18.dp)))
}
