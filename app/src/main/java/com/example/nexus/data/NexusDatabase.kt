package com.example.nexus.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "games")
data class GameEntry(
  @PrimaryKey val titleId: String,
  val title: String,
  val publisher: String,
  val version: String,
  val format: String, // NRO, NSO, NSP, XCI, BUILTIN
  val uriString: String,
  val fileSizeBytes: Long,
  val lastPlayedMs: Long = 0L,
  val playTimeSeconds: Long = 0L,
  val isBuiltInProbe: Boolean = false,
)

@Entity(tableName = "per_game_configs")
data class PerGameConfig(
  @PrimaryKey val titleId: String,
  val resolutionScale: Float = 0.75f, // 0.5f, 0.75f, 1.0f
  val asyncShaderCompile: Boolean = true,
  val shaderDiskCache: Boolean = true,
  val pipelineCacheEnabled: Boolean = true,
  val framePacingMode: String = "Adaptive VSync", // Adaptive VSync, 30 FPS Cap, 60 FPS Cap
  val cpuAccuracy: String = "Fast Block", // Fast Block, Accurate
  val audioEnabled: Boolean = true,
  val thermalThrottleAware: Boolean = true,
  val gpuPreference: String = "Vulkan (Mali/Adreno)",
)

@Dao
interface GameDao {
  @Query("SELECT * FROM games ORDER BY isBuiltInProbe DESC, lastPlayedMs DESC, title ASC")
  fun observeGames(): Flow<List<GameEntry>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertGame(game: GameEntry)

  @Query("DELETE FROM games WHERE titleId = :titleId")
  suspend fun deleteGame(titleId: String)

  @Query("UPDATE games SET lastPlayedMs = :timestampMs WHERE titleId = :titleId")
  suspend fun markPlayed(titleId: String, timestampMs: Long)

  @Query("SELECT * FROM per_game_configs WHERE titleId = :titleId")
  fun observeConfig(titleId: String): Flow<PerGameConfig?>

  @Query("SELECT * FROM per_game_configs WHERE titleId = :titleId")
  suspend fun getConfigOnce(titleId: String): PerGameConfig?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConfig(config: PerGameConfig)
}

@Database(
  entities = [GameEntry::class, PerGameConfig::class],
  version = 1,
  exportSchema = false,
)
abstract class NexusDatabase : RoomDatabase() {
  abstract fun gameDao(): GameDao

  companion object {
    @Volatile private var instance: NexusDatabase? = null

    fun getInstance(context: Context): NexusDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          NexusDatabase::class.java,
          "nexus_switch.db",
        ).build().also { instance = it }
      }
    }
  }
}

class LibraryRepository(private val dao: GameDao) {
  val games: Flow<List<GameEntry>> = dao.observeGames()

  fun observeConfig(titleId: String): Flow<PerGameConfig?> = dao.observeConfig(titleId)

  suspend fun ensureBuiltInEntry() {
    dao.upsertGame(
      GameEntry(
        titleId = "0100000000009001",
        title = "Nexus AArch64 Probe",
        publisher = "Nexus Clean-Room",
        version = "1.0.0",
        format = "NRO",
        uriString = "builtin://aarch64_probe.nro",
        fileSizeBytes = 16384L,
        isBuiltInProbe = true,
      ),
    )
    if (dao.getConfigOnce("0100000000009001") == null) {
      dao.upsertConfig(PerGameConfig(titleId = "0100000000009001", resolutionScale = 1.0f))
    }
  }

  suspend fun saveGame(game: GameEntry) {
    dao.upsertGame(game)
    if (dao.getConfigOnce(game.titleId) == null) {
      dao.upsertConfig(PerGameConfig(titleId = game.titleId))
    }
  }

  suspend fun deleteGame(titleId: String) = dao.deleteGame(titleId)

  suspend fun markPlayed(titleId: String) = dao.markPlayed(titleId, System.currentTimeMillis())

  suspend fun saveConfig(config: PerGameConfig) = dao.upsertConfig(config)
}
