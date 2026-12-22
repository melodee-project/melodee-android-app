package org.melodee.android

import android.app.Application
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import org.melodee.android.artwork.buildArtworkImageLoader
import org.melodee.android.data.PlaybackDatabase
import org.melodee.android.data.UserPreferences

class MelodeeApplication : Application(), SingletonImageLoader.Factory {
    val container by lazy { MelodeeContainer(this) }
    val database by lazy {
        Room.databaseBuilder(this, PlaybackDatabase::class.java, "melodee.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .build()
    }
    val preferences by lazy { UserPreferences(this) }

    /**
     * One bounded artwork loader shared by every `AsyncImage` in the app, so list
     * images reuse memory/disk entries instead of refetching per screen.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        buildArtworkImageLoader(
            context = this,
            session = container.session,
            allowInsecureLoopback = BuildConfig.DEBUG,
        )
}

/** Adds account-scoped live queue storage. Retained so existing installs upgrade. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `cached_catalog` (`accountKey` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `id` TEXT NOT NULL, `payload` TEXT NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`accountKey`, `kind`, `id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `queue_snapshot` (`accountKey` TEXT NOT NULL, " +
                "`payload` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`accountKey`))",
        )
    }
}

/**
 * Drops the legacy metadata mirror and adds the durable play outbox.
 *
 * The catalog is server-cursor paged and is no longer mirrored into SQLite: only the
 * authoritative queue snapshot and unsent play events are durable client state. That
 * keeps the app from looking like an offline library it must not provide.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `cached_catalog`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `play_outbox` (`eventId` TEXT NOT NULL, " +
                "`accountKey` TEXT NOT NULL, `trackId` TEXT NOT NULL, `playedMs` INTEGER NOT NULL, " +
                "`completion` TEXT NOT NULL, `occurredAtMillis` INTEGER NOT NULL, " +
                "`attempts` INTEGER NOT NULL, `lastAttemptAtMillis` INTEGER NOT NULL, " +
                "PRIMARY KEY(`eventId`))",
        )
    }
}

/**
 * Adds normalized live-queue rows. The legacy queue_snapshot row stays readable so an
 * existing installation migrates on its next queue write without losing continuation
 * state or risking a large-blob rewrite during the Room migration itself.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `queue_state` (`accountKey` TEXT NOT NULL, " +
                "`currentIndex` INTEGER NOT NULL, `positionMs` INTEGER NOT NULL, " +
                "`shuffle` INTEGER NOT NULL, `repeatMode` INTEGER NOT NULL, " +
                "`shuffleOrder` TEXT NOT NULL, `context` TEXT NOT NULL, `contextId` TEXT, " +
                "`mix` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`accountKey`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `queue_item` (`accountKey` TEXT NOT NULL, " +
                "`ordinal` INTEGER NOT NULL, `entryId` TEXT NOT NULL, `track` TEXT NOT NULL, " +
                "PRIMARY KEY(`accountKey`, `ordinal`))",
        )
    }
}
