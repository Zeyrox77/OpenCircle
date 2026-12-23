package org.opencircle.storage.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CircleDao {
    @Query("SELECT * FROM circles ORDER BY name ASC")
    fun observeAll(): Flow<List<CircleEntity>>

    @Query("SELECT * FROM circles ORDER BY name ASC")
    suspend fun getAll(): List<CircleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CircleEntity>)

    @Query("DELETE FROM circles WHERE isSimulated = :simulated")
    suspend fun deleteBySimulated(simulated: Boolean)

    @Query("DELETE FROM circles WHERE id NOT IN (:keepIds)")
    suspend fun deleteNotIn(keepIds: List<String>)

    @Query("DELETE FROM circles")
    suspend fun clearAll()
}

@Dao
interface MemberDao {
    @Query("SELECT * FROM members ORDER BY firstName ASC")
    fun observeAll(): Flow<List<MemberEntity>>

    @Query("SELECT * FROM members WHERE circleId = :circleId ORDER BY firstName ASC")
    fun observeByCircle(circleId: String): Flow<List<MemberEntity>>

    @Query("SELECT * FROM members WHERE circleId = :circleId ORDER BY firstName ASC")
    suspend fun getByCircle(circleId: String): List<MemberEntity>

    @Query("SELECT * FROM members WHERE circleId = :circleId AND id = :memberId LIMIT 1")
    fun observeByCircleAndId(circleId: String, memberId: String): Flow<MemberEntity?>

    @Query("SELECT * FROM members WHERE id = :memberId LIMIT 1")
    fun observeById(memberId: String): Flow<MemberEntity?>

    @Query("SELECT * FROM members WHERE id = :memberId LIMIT 1")
    suspend fun getById(memberId: String): MemberEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MemberEntity>)

    @Query("DELETE FROM members WHERE circleId = :circleId")
    suspend fun deleteByCircle(circleId: String)

    @Query("DELETE FROM members WHERE isSimulated = :simulated")
    suspend fun deleteBySimulated(simulated: Boolean)

    @Query("DELETE FROM members WHERE circleId = :circleId AND id NOT IN (:keepIds)")
    suspend fun deleteStaleInCircle(circleId: String, keepIds: List<String>)

    @Query("DELETE FROM members WHERE circleId NOT IN (:keepCircleIds)")
    suspend fun deleteNotInCircles(keepCircleIds: List<String>)

    @Query("DELETE FROM members")
    suspend fun clearAll()
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places ORDER BY isLocalOnly ASC, name ASC")
    fun observeAll(): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places WHERE circleId = :circleId ORDER BY isLocalOnly ASC, name ASC")
    fun observeByCircle(circleId: String): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places WHERE circleId = :circleId")
    suspend fun getByCircle(circleId: String): List<PlaceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PlaceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PlaceEntity>)

    @Query("DELETE FROM places WHERE circleId = :circleId AND isLocalOnly = 0")
    suspend fun deleteSyncedByCircle(circleId: String)

    @Query("DELETE FROM places WHERE id = :placeId AND isLocalOnly = 1")
    suspend fun deleteLocalPlace(placeId: String)

    @Query("DELETE FROM places WHERE circleId LIKE 'demo-%'")
    suspend fun deleteDemoPlaces()

    @Query("DELETE FROM places")
    suspend fun clearAll()
}

@Dao
interface LocationHistoryDao {
    @Query("SELECT * FROM location_history WHERE memberId = :memberId AND timestampMillis >= :sinceMillis ORDER BY timestampMillis DESC")
    fun observeForMember(memberId: String, sinceMillis: Long): Flow<List<LocationHistoryEntity>>

    @Query("SELECT * FROM location_history WHERE memberId = :memberId AND timestampMillis >= :sinceMillis ORDER BY timestampMillis ASC")
    suspend fun getForMemberAsc(memberId: String, sinceMillis: Long): List<LocationHistoryEntity>

    @Query("SELECT * FROM location_history WHERE memberId = :memberId ORDER BY timestampMillis DESC LIMIT 1")
    suspend fun getLatestForMember(memberId: String): LocationHistoryEntity?

    @Query("SELECT COUNT(*) FROM location_history WHERE memberId = :memberId")
    suspend fun countForMember(memberId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(point: LocationHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(points: List<LocationHistoryEntity>)

    @Query("DELETE FROM location_history WHERE timestampMillis < :olderThanMillis")
    suspend fun pruneOlderThan(olderThanMillis: Long)

    @Query("DELETE FROM location_history WHERE memberId = :memberId")
    suspend fun deleteForMember(memberId: String)

    @Query("DELETE FROM location_history WHERE circleId LIKE 'demo-%'")
    suspend fun deleteDemoHistory()

    @Query("DELETE FROM location_history")
    suspend fun clearAll()
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY timestampMillis DESC LIMIT 200")
    fun observeAll(): Flow<List<NotificationEntity>>

    @Query("SELECT COUNT(*) FROM notifications WHERE isRead = 0")
    fun observeUnreadCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(notification: NotificationEntity): Long

    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id")
    suspend fun markRead(id: Long)

    @Query("UPDATE notifications SET isRead = 1")
    suspend fun markAllRead()

    @Query("DELETE FROM notifications WHERE circleId LIKE 'demo-%'")
    suspend fun deleteDemoNotifications()

    @Query("DELETE FROM notifications")
    suspend fun clearAll()
}
