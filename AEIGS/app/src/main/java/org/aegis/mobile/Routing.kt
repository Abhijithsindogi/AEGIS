package org.aegis.mobile

import java.util.PriorityQueue
import kotlin.math.*

data class Point(val lat: Double, val lon: Double) {
    init { require(lat in -90.0..90.0 && lon in -180.0..180.0) }
    val row=floor(lat*50).toInt()
    val column=floor(lon*50).toInt()
    val cell="${row}_${column}"
    fun metres(other: Point): Double {
        val a = sin(Math.toRadians(other.lat - lat) / 2).pow(2) +
            cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) *
            sin(Math.toRadians(other.lon - lon) / 2).pow(2)
        return 12_742_017.6 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}

/** Conservative bounding box enclosing the requested pilot-region circle. */
fun coverage(p: Point, km: Int): Set<String> {
    require(km in 10..15)
    val dy = km / 110.0
    val dx = (dy / cos(Math.toRadians(min(89.0, abs(p.lat) + dy)))).coerceAtMost(180.0)
    return buildSet {
        for (y in floor((p.lat - dy) * 50).toInt()..floor((p.lat + dy) * 50).toInt())
            for (x in floor((p.lon - dx) * 50).toInt()..floor((p.lon + dx) * 50).toInt())
                add("${y}_${x}")
    }
}

enum class Mode { SHORTEST, FASTEST, EXPOSURE }
data class Road(val a: Long, val b: Long, val way: Long, val kind: String, val mask: Int, val name: String)
data class Condition(val verifiedClosed: Boolean, val exposure: Double, val uncertainty: Double, val expires: Long) {
    init { require(exposure in 0.0..1.0 && uncertainty in 0.0..1.0) }
}
data class Journey(val points: List<Point>, val metres: Double, val seconds: Double, val names: List<String>,
                   val instructions:List<String>,val unverifiedMetres:Double,val exposureSeconds:Double,
                   val ways: List<Long> = emptyList())
/** A candidate route together with a plain-language comparison against the primary route. */
data class Alternative(val journey: Journey, val explanation: String)
private data class Step(val to: Long, val road: Road, val metres: Double, val seconds: Double, val cost: Double)

fun route(nodes: Map<Long, Point>, roads: Collection<Road>, start: Point, end: Point, driving: Boolean,
          mode: Mode, conditions: Map<Long, Condition> = emptyMap(), now: Long = System.currentTimeMillis(),
          lambda: Double = 3.0, mu: Double = 0.5, wayPenalty: Map<Long, Double> = emptyMap()): Journey? {
    require(lambda.isFinite() && mu.isFinite() && lambda >= 0 && mu >= 0)
    val graph = HashMap<Long, MutableList<Step>>()
    val eligible = HashSet<Long>()
    for (road in roads) {
        val mask = if (driving) road.mask shr 2 else road.mask
        if (mask and 3 == 0) continue
        val a = nodes.getValue(road.a)
        val b = nodes.getValue(road.b)
        val distance = a.metres(b)
        val speed = if (!driving) 4.5 else when (road.kind) {
            "motorway", "trunk" -> 60.0
            "primary", "secondary" -> 40.0
            "track", "service" -> 12.0
            else -> 25.0
        }
        val time = distance * 3.6 / speed
        eligible.add(road.a); eligible.add(road.b)
        val condition = conditions[road.way]?.takeIf { it.expires > now }
        if (condition?.verifiedClosed == true) continue
        val cost = when (mode) {
            Mode.SHORTEST -> distance
            Mode.FASTEST -> time
            Mode.EXPOSURE -> time * (1 + lambda * (condition?.exposure ?: 0.0) + mu * (condition?.uncertainty ?: 1.0))
        } * (wayPenalty[road.way] ?: 1.0)
        fun link(from: Long, to: Long) {
            graph.getOrPut(from) { mutableListOf() }.add(Step(to, road, distance, time, cost))
        }
        if (mask and 1 != 0) link(road.a, road.b)
        if (mask and 2 != 0) link(road.b, road.a)
    }
    fun snap(p: Point) = eligible.minByOrNull { nodes.getValue(it).metres(p) }
        ?.takeIf { nodes.getValue(it).metres(p) <= 100 }
    val origin = snap(start) ?: return null
    val target = snap(end) ?: return null
    val best = hashMapOf(origin to 0.0)
    val previous = HashMap<Long, Pair<Long, Step>>()
    val queue = PriorityQueue<Pair<Long, Double>>(compareBy { it.second })
    queue.add(origin to 0.0)
    while (queue.isNotEmpty()) {
        val (n, cost) = queue.remove()
        if (cost != best[n]) continue
        if (n == target) break
        for (s in graph[n].orEmpty()) {
            val next = cost + s.cost
            if (next < best.getOrDefault(s.to, Double.POSITIVE_INFINITY)) {
                best[s.to] = next
                previous[s.to] = n to s
                queue.add(s.to to next)
            }
        }
    }
    if (target !in best) return null
    val steps = mutableListOf<Step>()
    var cursor = target
    while (cursor != origin) {
        val (parent, step) = previous.getValue(cursor)
        steps.add(step)
        cursor = parent
    }
    steps.reverse()
    val names = steps.map { it.road.name.ifBlank { it.road.kind } }
    val points=listOf(nodes.getValue(origin)) + steps.map {nodes.getValue(it.to)}
    val instructions=mutableListOf<String>()
    fun bearing(a:Point,b:Point):Double {
        val dLon=Math.toRadians(b.lon-a.lon); val aLat=Math.toRadians(a.lat); val bLat=Math.toRadians(b.lat)
        return Math.toDegrees(atan2(sin(dLon)*cos(bLat),cos(aLat)*sin(bLat)-sin(aLat)*cos(bLat)*cos(dLon)))
    }
    for(i in steps.indices) {
        if(i==0) instructions.add("Start on ${names[i]}")
        else if(steps[i-1].road.way!=steps[i].road.way) {
            val change=(bearing(points[i],points[i+1])-bearing(points[i-1],points[i])+540)%360-180
            val direction=when {abs(change)>150->"Reverse direction onto";change>35->"Turn right onto";change < -35->"Turn left onto";else->"Continue onto"}
            instructions.add("$direction ${names[i]}")
        }
    }
    val unknown=steps.sumOf {if((conditions[it.road.way]?.expires ?: 0)<=now) it.metres else 0.0}
    val exposure=steps.sumOf {s->s.seconds*(conditions[s.road.way]?.takeIf {it.expires>now}?.exposure ?: 0.0)}
    return Journey(points,steps.sumOf { it.metres }, steps.sumOf { it.seconds },
        names.filterIndexed { i, name -> i == 0 || names[i-1] != name },instructions,unknown,exposure,
        steps.map { it.road.way }.distinct())
}

/**
 * Produces up to [limit] distinct routes. Later candidates are found by penalising every
 * way already used, so they are genuine graph paths rather than cosmetic variations.
 * Explanations state measured differences; they never claim a route is safe.
 */
fun routeAlternatives(nodes: Map<Long, Point>, roads: Collection<Road>, start: Point, end: Point,
                      driving: Boolean, mode: Mode, conditions: Map<Long, Condition> = emptyMap(),
                      now: Long = System.currentTimeMillis(), lambda: Double = 3.0, mu: Double = 0.5,
                      limit: Int = 3): List<Alternative> {
    require(limit in 1..4)
    val primary = route(nodes, roads, start, end, driving, mode, conditions, now, lambda, mu)
        ?: return emptyList()
    val options = mutableListOf(Alternative(primary,
        "Primary ${mode.name.lowercase()} route: ${kilometres(primary.metres)}, ${minutes(primary.seconds)}"))
    val penalties = HashMap<Long, Double>()
    var previous = primary
    while (options.size < limit) {
        previous.ways.forEach { penalties[it] = (penalties[it] ?: 1.0) * 8.0 }
        val candidate = route(nodes, roads, start, end, driving, mode, conditions, now, lambda, mu, penalties)
            ?: break
        if (options.any { it.journey.ways.toSet() == candidate.ways.toSet() }) break
        options.add(Alternative(candidate, explain(primary, candidate, options.size + 1)))
        previous = candidate
    }
    return options
}

private fun kilometres(metres: Double) = String.format(java.util.Locale.ROOT, "%.1f km", metres / 1000)
private fun minutes(seconds: Double) = "${(seconds / 60).roundToInt()} min"

private fun explain(primary: Journey, candidate: Journey, position: Int): String {
    val distance = candidate.metres - primary.metres
    val time = candidate.seconds - primary.seconds
    val known = primary.unverifiedMetres - candidate.unverifiedMetres
    val exposure = primary.exposureSeconds - candidate.exposureSeconds
    val parts = mutableListOf<String>()
    parts += "${kilometres(candidate.metres)}, ${minutes(candidate.seconds)}"
    parts += if (distance >= 0) "+${kilometres(distance)}" else "−${kilometres(-distance)}"
    parts += if (time >= 0) "+${(time / 60).roundToInt()} min" else "−${(-time / 60).roundToInt()} min"
    if (abs(known) >= 50) parts += if (known > 0) "${known.roundToInt()} m more current road observations"
        else "${(-known).roundToInt()} m less verified information"
    if (abs(exposure) >= 30) parts += if (exposure > 0) "estimated exposure ${exposure.roundToInt()} s lower"
        else "estimated exposure ${(-exposure).roundToInt()} s higher"
    return "Alternative $position: ${parts.joinToString(", ")}. Conditions still unverified; follow official instructions."
}
