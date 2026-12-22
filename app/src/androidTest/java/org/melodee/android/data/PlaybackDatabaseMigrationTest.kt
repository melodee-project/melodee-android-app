package org.melodee.android.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.melodee.android.MIGRATION_1_2
import org.melodee.android.MIGRATION_2_3
import org.melodee.android.MIGRATION_3_4

@RunWith(AndroidJUnit4::class)
class PlaybackDatabaseMigrationTest {
    private val databaseName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PlaybackDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test fun migrationOneToThreeKeepsTheQueueAndAddsThePlayOutbox() {
        helper.createDatabase(databaseName, 1).apply {
            execSQL(
                "INSERT INTO playback_bookmark (id, trackIds, currentIndex, positionMs, shuffle, repeatMode, shuffleOrder) " +
                    "VALUES (1, 'first-light|open-road', 1, 1200, 0, 0, '')",
            )
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            databaseName, 3, true, MIGRATION_1_2, MIGRATION_2_3,
        )
        upgraded.query("SELECT trackIds, currentIndex FROM playback_bookmark WHERE id = 1").use { cursor ->
            cursor.moveToFirst()
            assertEquals("first-light|open-road", cursor.getString(0))
            assertEquals(1, cursor.getInt(1))
        }
        upgraded.execSQL(
            "INSERT INTO queue_snapshot (accountKey, payload, updatedAt) VALUES ('s|a', '{}', 1)",
        )
        upgraded.execSQL(
            "INSERT INTO play_outbox (eventId, accountKey, trackId, playedMs, completion, " +
                "occurredAtMillis, attempts, lastAttemptAtMillis) " +
                "VALUES ('event-1', 's|a', 'track-1', 30000, 'completed', 1, 0, 0)",
        )
        upgraded.query("SELECT eventId FROM play_outbox").use { cursor ->
            cursor.moveToFirst()
            assertEquals("event-1", cursor.getString(0))
        }
        // The legacy metadata mirror is gone: the catalog is server-cursor paged and
        // must not masquerade as an offline library.
        upgraded.query("SELECT name FROM sqlite_master WHERE type='table' AND name='cached_catalog'").use {
            assertEquals(0, it.count)
        }
        upgraded.close()
    }

    @Test fun migrationThreeToFourAddsNormalizedQueueRowsAndPreservesLegacyReads() {
        helper.createDatabase(databaseName, 3).apply {
            execSQL(
                "INSERT INTO queue_snapshot (accountKey, payload, updatedAt) VALUES ('s|a', 'legacy-json', 1)",
            )
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            databaseName, 4, true, MIGRATION_3_4,
        )
        upgraded.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('queue_state','queue_item')",
        ).use { cursor ->
            assertEquals(2, cursor.count)
        }
        upgraded.query("SELECT payload FROM queue_snapshot WHERE accountKey = 's|a'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("legacy-json", cursor.getString(0))
        }
        upgraded.execSQL(
            "INSERT INTO queue_state (accountKey, currentIndex, positionMs, shuffle, repeatMode, " +
                "shuffleOrder, context, contextId, mix, updatedAt) " +
                "VALUES ('s|a', 0, 10, 0, 0, '[]', 'RADIO', 'shuffle', NULL, 1)",
        )
        upgraded.execSQL(
            "INSERT INTO queue_item (accountKey, ordinal, entryId, track) VALUES ('s|a', 0, 'e', '{}')",
        )
        upgraded.query("SELECT COUNT(*) FROM queue_item").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
        upgraded.close()
    }

    @Test fun migrationTwoToThreeDropsTheMetadataMirror() {
        helper.createDatabase(databaseName, 2).apply {
            execSQL("INSERT INTO cached_catalog (accountKey, kind, id, payload, updatedAt) VALUES ('s|a', 'album', 'x', '{}', 1)")
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(databaseName, 3, true, MIGRATION_2_3)
        upgraded.query("SELECT name FROM sqlite_master WHERE type='table' AND name='cached_catalog'").use {
            assertEquals(0, it.count)
        }
        upgraded.query("SELECT name FROM sqlite_master WHERE type='table' AND name='play_outbox'").use {
            assertEquals(1, it.count)
        }
        upgraded.close()
    }
}
