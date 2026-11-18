package com.example.npucourse.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ParcelV11MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java,
        emptyList(), FrameworkSQLiteOpenHelperFactory()
    )

    @Test fun migratesV9AndV10AndKeepsOlderRecords() {
        helper.createDatabase("parcel-from-v9", 9).close()
        helper.runMigrationsAndValidate("parcel-from-v9", 11, true, MIGRATION_9_10, MIGRATION_10_11).close()

        helper.createDatabase("parcel-from-v10", 10).apply {
            execSQL("""
                INSERT INTO parcels
                (id, trackingNumber, carrierCode, carrierName, source, lastSource, status,
                 pickupCode, stationName, arrivedAtMillis, pickedAtMillis, updatedAtMillis, isArchived)
                VALUES (42,'YT987654321','YTO','圆通','CAINIAO','CAINIAO','已到站','2-3-008','海天苑',10,0,10,0)
            """.trimIndent())
            execSQL("INSERT INTO parcel_events (trackingNumber,happenedAtMillis,remark,source) VALUES ('YT987654321',10,'到站','CAINIAO')")
            close()
        }
        helper.runMigrationsAndValidate("parcel-from-v10", 11, true, MIGRATION_10_11).use { database ->
            database.query("SELECT id,pickupCode,stationName FROM parcels WHERE trackingNumber='YT987654321'").use {
                assertTrue(it.moveToFirst())
                assertEquals(42, it.getInt(0))
                assertEquals("2-3-008", it.getString(1))
                assertEquals("海天苑", it.getString(2))
            }
            database.query("SELECT COUNT(*) FROM parcel_events WHERE trackingNumber='YT987654321'").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
            database.execSQL("""
                INSERT INTO parcels
                (trackingNumber, carrierCode, carrierName, source, lastSource, status,
                 pickupCode, stationName, arrivedAtMillis, pickedAtMillis, updatedAtMillis, isArchived)
                VALUES (NULL,'UNKNOWN','','IMPORT','IMPORT','已到站','1234','丰巢',12,0,12,0),
                       (NULL,'UNKNOWN','','IMPORT','IMPORT','已到站','5678','星天苑邮政',12,0,12,0)
            """.trimIndent())
            database.query("SELECT COUNT(*) FROM parcels WHERE trackingNumber IS NULL").use {
                assertTrue(it.moveToFirst())
                assertEquals(2, it.getInt(0))
            }
        }
    }
}
