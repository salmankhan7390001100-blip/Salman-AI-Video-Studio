package com.example.data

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
import com.example.model.VideoProject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val updatedAt: Long,
    val payloadJson: String
)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM projects")
    suspend fun count(): Int
}

@Database(entities = [ProjectEntity::class], version = 1, exportSchema = false)
abstract class StudioDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        @Volatile
        private var INSTANCE: StudioDatabase? = null

        fun getInstance(context: Context): StudioDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StudioDatabase::class.java,
                    "salman_ai_studio.db"
                ).build().also { INSTANCE = it }
            }
    }
}

class StudioRepository(private val projectDao: ProjectDao) {
    val projects: Flow<List<VideoProject>> = projectDao.observeAll().map { entities ->
        entities.mapNotNull { entity ->
            runCatching { ProjectJsonCodec.decodeProject(entity.payloadJson) }.getOrNull()
        }
    }

    suspend fun saveProject(project: VideoProject) {
        val updated = project.copy(updatedAt = System.currentTimeMillis())
        projectDao.upsert(
            ProjectEntity(
                id = updated.id,
                name = updated.name,
                updatedAt = updated.updatedAt,
                payloadJson = ProjectJsonCodec.encodeProject(updated)
            )
        )
    }

    suspend fun deleteProject(projectId: String) {
        projectDao.deleteById(projectId)
    }

    suspend fun countProjects(): Int = projectDao.count()
}
