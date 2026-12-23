package org.opencircle.storage.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import org.opencircle.storage.db.CircleDao
import org.opencircle.storage.db.LocationHistoryDao
import org.opencircle.storage.db.MemberDao
import org.opencircle.storage.db.NotificationDao
import org.opencircle.storage.db.OpenCircleDatabase
import org.opencircle.storage.db.PlaceDao
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): OpenCircleDatabase =
        Room.databaseBuilder(
            context,
            OpenCircleDatabase::class.java,
            "opencircle.db"
        )
            .addMigrations(OpenCircleDatabase.MIGRATION_1_2, OpenCircleDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideCircleDao(db: OpenCircleDatabase): CircleDao = db.circleDao()

    @Provides
    fun provideMemberDao(db: OpenCircleDatabase): MemberDao = db.memberDao()

    @Provides
    fun providePlaceDao(db: OpenCircleDatabase): PlaceDao = db.placeDao()

    @Provides
    fun provideLocationHistoryDao(db: OpenCircleDatabase): LocationHistoryDao = db.locationHistoryDao()

    @Provides
    fun provideNotificationDao(db: OpenCircleDatabase): NotificationDao = db.notificationDao()
}
