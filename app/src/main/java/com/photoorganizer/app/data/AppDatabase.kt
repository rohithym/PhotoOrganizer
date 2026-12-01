package com.photoorganizer.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

class Converters {
    @TypeConverter fun sourceTo(v: Source) = v.name
    @TypeConverter fun sourceFrom(v: String) = enumValueOf<Source>(v)
    @TypeConverter fun typeTo(v: MediaType) = v.name
    @TypeConverter fun typeFrom(v: String) = enumValueOf<MediaType>(v)
    @TypeConverter fun keepTo(v: KeepState) = v.name
    @TypeConverter fun keepFrom(v: String) = enumValueOf<KeepState>(v)
}

@Dao
interface MediaDao {
    @Query("SELECT * FROM media_item ORDER BY takenAt DESC")
    fun observeAll(): Flow<List<MediaItem>>

    @Query("SELECT * FROM media_item WHERE type = 'PHOTO'")
    suspend fun allPhotos(): List<MediaItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MediaItem>)

    @Update
    suspend fun update(item: MediaItem)

    @Query("DELETE FROM media_item WHERE uri IN (:uris)")
    suspend fun deleteUris(uris: List<String>)

    @Query("SELECT * FROM face_profile WHERE id = 1")
    suspend fun faceProfile(): FaceProfile?

    @Query("SELECT * FROM face_profile WHERE id = 1")
    fun observeFace(): Flow<FaceProfile?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFace(profile: FaceProfile)

    @Query("SELECT * FROM scan_state WHERE id = 1")
    fun observeScan(): Flow<ScanState?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScan(state: ScanState)
}

@Database(
    entities = [MediaItem::class, FaceProfile::class, ScanState::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): MediaDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "photo_organizer.db"
                ).build().also { instance = it }
            }
        }
    }
}
