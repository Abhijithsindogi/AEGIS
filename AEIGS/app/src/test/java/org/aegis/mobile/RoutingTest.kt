package org.aegis.mobile

import org.junit.Assert.*
import org.junit.Test

class RoutingTest {
    // Synthetic square solely for reference tests, never packaged as application data.
    private val n = mapOf(1L to Point(0.0,0.0),2L to Point(.001,0.0),3L to Point(.001,.001))
    private val edges = listOf(Road(1,2,11,"primary",15,"A"),Road(2,3,12,"primary",15,"B"),Road(1,3,13,"track",7,"C"))
    private fun find(mode:Mode,conditions: Map<Long,Condition> = emptyMap()) =
        route(n,edges,n.getValue(1),n.getValue(3),true,mode,conditions,now=100)
    @Test fun referenceShortest() { assertEquals(listOf("C"),find(Mode.SHORTEST)!!.names) }
    @Test fun estimatedFastest() { assertEquals(listOf("A","B"),find(Mode.FASTEST)!!.names) }
    @Test fun verifiedClosure() { assertEquals(listOf("C"),find(Mode.FASTEST,mapOf(11L to Condition(true,0.0,0.0,101)))!!.names) }
    @Test fun expiredClosure() { assertEquals(find(Mode.FASTEST),find(Mode.FASTEST,mapOf(11L to Condition(true,1.0,0.0,99)))) }
    @Test fun noTraversableRoute() { assertNull(find(Mode.SHORTEST,edges.associate { it.way to Condition(true,0.0,0.0,101) })) }
    @Test fun susceptibilityDoesNotCloseRoad() { assertNotNull(find(Mode.EXPOSURE,edges.associate { it.way to Condition(false,1.0,1.0,101) })) }
    @Test fun directionAndProfile() {
        assertNull(route(n,edges.takeLast(1),n.getValue(3),n.getValue(1),true,Mode.SHORTEST))
        assertNotNull(route(n,edges.takeLast(1),n.getValue(3),n.getValue(1),false,Mode.SHORTEST))
    }
    @Test fun noDistantSnap() { assertNull(route(n,edges,Point(50.0,1.0),n.getValue(1),false,Mode.SHORTEST)) }
    @Test fun movementIsIncremental() {
        val first=coverage(Point(12.87,74.85),15); val next=coverage(Point(12.897,74.85),15)
        assertTrue((next-first).isNotEmpty()); assertTrue((next-first).size < next.size/2)
    }
    @Test fun invalidGeo() { assertThrows(IllegalArgumentException::class.java) { Point(Double.NaN,0.0) } }
    @Test fun alternativesAreDistinctGraphPathsWithExplanations() {
        val nodes=mapOf(1L to Point(0.0,0.0),2L to Point(0.0,.001),3L to Point(.001,0.0),4L to Point(.001,.001))
        val roads=listOf(Road(1,2,21,"primary",15,"Top"),Road(2,4,22,"primary",15,"Right"),
            Road(1,3,23,"track",15,"Left"),Road(3,4,24,"track",15,"Bottom"))
        val options=routeAlternatives(nodes,roads,nodes.getValue(1),nodes.getValue(4),true,Mode.FASTEST,limit=3)
        assertTrue(options.size>=2)
        assertEquals(setOf("Top","Right"),options[0].journey.names.toSet())
        assertNotEquals(options[0].journey.ways.toSet(),options[1].journey.ways.toSet())
        assertTrue(options[1].explanation.startsWith("Alternative 2:"))
        assertTrue(options[1].explanation.contains("unverified"))
        assertEquals(options.size,options.map { it.journey.ways.toSet() }.toSet().size)
    }
    @Test fun alternativesPreserveClosureExclusion() {
        val nodes=mapOf(1L to Point(0.0,0.0),2L to Point(0.0,.001),3L to Point(.001,0.0),4L to Point(.001,.001))
        val roads=listOf(Road(1,2,21,"primary",15,"Top"),Road(2,4,22,"primary",15,"Right"),
            Road(1,3,23,"track",15,"Left"),Road(3,4,24,"track",15,"Bottom"))
        val options=routeAlternatives(nodes,roads,nodes.getValue(1),nodes.getValue(4),true,Mode.FASTEST,
            mapOf(21L to Condition(true,0.0,0.0,101)),now=100,limit=3)
        assertTrue(options.isNotEmpty())
        assertTrue(options.none { 21L in it.journey.ways })
    }
}
