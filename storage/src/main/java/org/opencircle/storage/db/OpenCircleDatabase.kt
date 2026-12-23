package org.opencircle.storage.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CircleEntity::class,
        MemberEntity::class,
        PlaceEntity::class,
        LocationHistoryEntity::class,
        NotificationEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class OpenCircleDatabase : RoomDatabase() {
    abstract fun circleDao(): CircleDao
    abstract fun memberDao(): MemberDao
    abstract fun placeDao(): PlaceDao
    abstract fun locationHistoryDao(): LocationHistoryDao
    abstract fun notificationDao(): NotificationDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `members_new` (
                        `id` TEXT NOT NULL,
                        `circleId` TEXT NOT NULL,
                        `firstName` TEXT NOT NULL,
                        `lastName` TEXT NOT NULL,
                        `avatarColorHex` TEXT NOT NULL,
                        `avatarUrl` TEXT,
                        `batteryPercent` INTEGER,
                        `isCharging` INTEGER NOT NULL,
                        `isWifiConnected` INTEGER NOT NULL,
                        `locationSharingEnabled` INTEGER NOT NULL,
                        `isAdmin` INTEGER NOT NULL,
                        `deviceDescription` TEXT,
                        `latitude` REAL,
                        `longitude` REAL,
                        `accuracyMeters` REAL NOT NULL,
                        `speedMetersPerSecond` REAL NOT NULL,
                        `addressLine` TEXT,
                        `placeName` TEXT,
                        `isDriving` INTEGER NOT NULL,
                        `isInTransit` INTEGER NOT NULL,
                        `sinceTimestampMillis` INTEGER NOT NULL,
                        `locationTimestampMillis` INTEGER NOT NULL,
                        `lastUpdatedMillis` INTEGER NOT NULL,
                        `isSimulated` INTEGER NOT NULL,
                        PRIMARY KEY(`circleId`, `id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `members_new` (
                        `id`, `circleId`, `firstName`, `lastName`, `avatarColorHex`, `avatarUrl`,
                        `batteryPercent`, `isCharging`, `isWifiConnected`, `locationSharingEnabled`,
                        `isAdmin`, `deviceDescription`, `latitude`, `longitude`, `accuracyMeters`,
                        `speedMetersPerSecond`, `addressLine`, `placeName`, `isDriving`, `isInTransit`,
                        `sinceTimestampMillis`, `locationTimestampMillis`, `lastUpdatedMillis`, `isSimulated`
                    )
                    SELECT
                        `id`, `circleId`, `firstName`, `lastName`, `avatarColorHex`, `avatarUrl`,
                        `batteryPercent`, `isCharging`, `isWifiConnected`, `locationSharingEnabled`,
                        `isAdmin`, `deviceDescription`, `latitude`, `longitude`, `accuracyMeters`,
                        `speedMetersPerSecond`, `addressLine`, `placeName`, `isDriving`, `isInTransit`,
                        `sinceTimestampMillis`, `locationTimestampMillis`, `lastUpdatedMillis`, `isSimulated`
                    FROM `members`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `members`")
                db.execSQL("ALTER TABLE `members_new` RENAME TO `members`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_members_circleId` ON `members` (`circleId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_members_id` ON `members` (`id`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `places_new` (
                        `id` TEXT NOT NULL,
                        `circleId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `latitude` REAL NOT NULL,
                        `longitude` REAL NOT NULL,
                        `radiusMeters` REAL NOT NULL,
                        `address` TEXT,
                        `isLocalOnly` INTEGER NOT NULL,
                        `notifyOnArrival` INTEGER NOT NULL,
                        `notifyOnDeparture` INTEGER NOT NULL,
                        `iconKey` TEXT NOT NULL,
                        PRIMARY KEY(`circleId`, `id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `places_new` (
                        `id`, `circleId`, `name`, `latitude`, `longitude`, `radiusMeters`,
                        `address`, `isLocalOnly`, `notifyOnArrival`, `notifyOnDeparture`, `iconKey`
                    )
                    SELECT
                        `id`, `circleId`, `name`, `latitude`, `longitude`, `radiusMeters`,
                        `address`, `isLocalOnly`, `notifyOnArrival`, `notifyOnDeparture`, `iconKey`
                    FROM `places`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `places`")
                db.execSQL("ALTER TABLE `places_new` RENAME TO `places`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_places_circleId` ON `places` (`circleId`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `members` ADD COLUMN `locationIssueType` TEXT")
                db.execSQL("ALTER TABLE `members` ADD COLUMN `locationIssueTitle` TEXT")
                db.execSQL("ALTER TABLE `members` ADD COLUMN `isDisconnected` INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
