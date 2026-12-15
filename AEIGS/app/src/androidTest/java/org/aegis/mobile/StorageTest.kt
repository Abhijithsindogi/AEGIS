package org.aegis.mobile

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class StorageTest {
    @Test fun simulationSurvivesDatabaseReopenWithoutContactingNetwork() {
        val ctx:Context=InstrumentationRegistry.getInstrumentation().targetContext
        val marker="Simulation test ${java.util.UUID.randomUUID()}"
        saveEvent(ctx,"assistance",marker,null,true)
        Store(ctx).use { store ->
            store.readableDatabase.rawQuery("SELECT payload,state FROM outbox ORDER BY rowid DESC LIMIT 1",null).use {
                assertTrue(it.moveToFirst())
                assertFalse(it.getString(0).contains(marker))
                assertTrue(Vault.open(it.getString(0)).contains(marker))
                assertEquals("Simulation • local only",it.getString(1))
            }
        }
    }
}
