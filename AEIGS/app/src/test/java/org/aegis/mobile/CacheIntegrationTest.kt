package org.aegis.mobile

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.testing.TestWorkerBuilder
import androidx.work.workDataOf
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import javax.net.ssl.HttpsURLConnection
import okhttp3.mockwebserver.*
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import java.util.concurrent.atomic.AtomicInteger

/** Exercises the actual SQLite file, bundled OSM packages and the production Worker without internet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class CacheIntegrationTest {
    private val ctx:Context get()=RuntimeEnvironment.getApplication()
    private val city=Point(12.87,74.85)
    private fun install(p:Point):ListenableWorker.Result {
        val builder=TestWorkerBuilder<CacheWorker>(ctx, Executor { it.run() },workDataOf("lat" to p.lat,"lon" to p.lon))
        return builder.build().doWork()
    }
    @Test fun persistentIncrementalCacheAndRecovery() {
        val needed=coverage(city,15)
        assertTrue(readRegion(ctx,city).cells.isEmpty())
        assertEquals(ListenableWorker.Result.success(),install(city))
        val loadStart=System.nanoTime()
        val before=readRegion(ctx,city)
        println("Host cache decode: ${(System.nanoTime()-loadStart)/1_000_000} ms; ${before.nodes.size} nodes; ${before.roads.size} segments")
        assertEquals(needed,before.cells)
        assertTrue(before.facilities.isNotEmpty())
        val edge=before.traversable().first { it.mask and 3==3 && before.nodes.getValue(it.a).metres(before.nodes.getValue(it.b))>10 }
        val routeStart=System.nanoTime()
        assertNotNull(route(before.nodes,before.traversable(),before.nodes.getValue(edge.a),before.nodes.getValue(edge.b),false,Mode.SHORTEST))
        println("Host adjacent-node route including graph preparation: ${(System.nanoTime()-routeStart)/1_000_000} ms")
        val kept=needed.first()
        fun timestamp()=Store(ctx).use {it.readableDatabase.rawQuery("SELECT downloaded FROM cell WHERE id=?",arrayOf(kept)).use {c->c.moveToFirst();c.getLong(0)}}
        val original=timestamp()
        Store(ctx).use {it.writableDatabase.delete("cell","id=?",arrayOf(needed.last()))}
        assertEquals(ListenableWorker.Result.success(),install(city))
        assertEquals(original,timestamp())
        val moved=Point(12.897,74.85)
        assertEquals(ListenableWorker.Result.success(),install(moved))
        assertEquals(coverage(moved,15),readRegion(ctx,moved).cells)
        assertTrue(readRegion(ctx,Point(20.0,74.0)).cells.isEmpty())
    }
    @Test fun storagePolicyPreservesPriorData() {
        ctx.getSharedPreferences("settings",0).edit().putInt("limit",0).commit()
        assertEquals(ListenableWorker.Result.failure(),install(city))
        assertTrue(readRegion(ctx,city).cells.isEmpty())
    }
    @Test fun firstLaunchWithoutProviderOrGps() {
        assertTrue(readRegion(ctx,city).nodes.isEmpty())
        Store(ctx).use { store ->
            store.readableDatabase.rawQuery("SELECT count(*) FROM outbox",null).use { cursor ->
                assertTrue(cursor.moveToFirst()); assertEquals(0,cursor.getInt(0))
            }
        }
    }
    @Test fun httpsInterruptRetryIncrementalAndServerUnavailable() {
        val identity=HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls=HandshakeCertificates.Builder().heldCertificate(identity).build()
        val clientTls=HandshakeCertificates.Builder().addTrustedCertificate(identity.certificate).build()
        val previous=HttpsURLConnection.getDefaultSSLSocketFactory()
        val blobs=AtomicInteger()
        val server=MockWebServer()
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(clientTls.sslSocketFactory())
            server.useHttps(serverTls.sslSocketFactory(),false)
            server.dispatcher=object:Dispatcher() {
                override fun dispatch(request:RecordedRequest):MockResponse {
                    val name=request.path!!.removePrefix("/")
                    if(name!="manifest.json" && blobs.incrementAndGet()==4) return MockResponse().setResponseCode(503)
                    val bytes=ctx.assets.open("pilot/$name").use {it.readBytes()}
                    return MockResponse().setBody(Buffer().write(bytes))
                }
            }
            server.start()
            ctx.getSharedPreferences("settings",0).edit().putString("base",server.url("/").toString().replace("127.0.0.1","localhost").trimEnd('/')).commit()
            assertNotEquals(ListenableWorker.Result.success(),install(city))
            assertEquals(3,readRegion(ctx,city).cells.size)
            assertEquals(ListenableWorker.Result.success(),install(city))
            assertEquals(coverage(city,15).size+1,blobs.get())
            val moved=Point(12.897,74.85)
            val before=blobs.get()
            assertEquals(ListenableWorker.Result.success(),install(moved))
            assertEquals((coverage(moved,15)-coverage(city,15)).size,blobs.get()-before)
        } finally {
            server.shutdown()
            HttpsURLConnection.setDefaultSSLSocketFactory(previous)
        }
        assertNotEquals(ListenableWorker.Result.success(),install(city))
        assertEquals(coverage(city,15),readRegion(ctx,city).cells)
    }
}
