package br.r21.studio.data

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

object JobStatus {
    const val AGUARDANDO_SELECAO = "AGUARDANDO_SELECAO"
    const val PRONTO = "PRONTO"
    const val ANALISANDO = "ANALISANDO"
    const val RASTREANDO = "RASTREANDO"
    const val REVISAO = "REVISAO"
    const val RENDERIZANDO = "RENDERIZANDO"
    const val FINALIZANDO = "FINALIZANDO"
    const val CONCLUIDO = "CONCLUIDO"
    const val PAUSADO = "PAUSADO"
    const val CANCELADO = "CANCELADO"
    const val ERRO = "ERRO"
    val ACTIVE = setOf(ANALISANDO, RASTREANDO, RENDERIZANDO, FINALIZANDO)
    fun label(s: String) = when (s) {
        AGUARDANDO_SELECAO -> "Aguardando seleção"; PRONTO -> "Pronto na fila"; ANALISANDO -> "Analisando"; RASTREANDO -> "Rastreando"
        REVISAO -> "Revisão necessária"; RENDERIZANDO -> "Renderizando"; FINALIZANDO -> "Finalizando"; CONCLUIDO -> "Concluído"
        PAUSADO -> "Pausado"; CANCELADO -> "Cancelado"; ERRO -> "Erro"; else -> s
    }
}

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fullName: String = "", val sportName: String = "", val number: String = "", val position: String = "",
    val foot: String = "", val age: String = "", val club: String = "", val modality: String = "CAMPO",
    val socials: String = "", val primaryColor: Int = 0xFFE10B1F.toInt(), val notes: String = "",
)

@Entity(tableName = "jobs")
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceUri: String, val displayName: String = "",
    val durationUs: Long = 0, val width: Int = 0, val height: Int = 0,
    val selTimeUs: Long = -1, val selL: Float = 0f, val selT: Float = 0f, val selR: Float = 0f, val selB: Float = 0f,
    val configJson: String = "{}",
    val status: String = JobStatus.AGUARDANDO_SELECAO, val progress: Float = 0f, val stage: String = "",
    val message: String = "", val outputUri: String = "", val coverUri: String = "",
    val coverage: Float = -1f, val orderIndex: Int = 0, val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(), val profileId: Long = 0, val outW: Int = 0, val outH: Int = 0,
    val outSize: Long = 0, val trackKey: String = "", val note: String = "",
)

@Entity(tableName = "saved_styles")
data class SavedStyleEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val configJson: String, val favorite: Boolean = true)

@Dao
interface R21Dao {
    @Query("SELECT * FROM jobs ORDER BY orderIndex ASC, id DESC") fun jobs(): Flow<List<JobEntity>>
    @Query("SELECT * FROM jobs WHERE id = :id") suspend fun job(id: Long): JobEntity?
    @Query("SELECT * FROM jobs WHERE id = :id") fun jobFlow(id: Long): Flow<JobEntity?>
    @Insert suspend fun insertJob(j: JobEntity): Long
    @androidx.room.Update suspend fun updateJob(j: JobEntity)
    @Query("DELETE FROM jobs WHERE id = :id") suspend fun deleteJob(id: Long)
    @Query("UPDATE jobs SET status=:s, progress=:p, stage=:stage, message=:m, updatedAt=:now WHERE id=:id")
    suspend fun setState(id: Long, s: String, p: Float, stage: String, m: String, now: Long = System.currentTimeMillis())
    @Query("UPDATE jobs SET progress=:p, stage=:stage, updatedAt=:now WHERE id=:id")
    suspend fun setProgress(id: Long, p: Float, stage: String, now: Long = System.currentTimeMillis())
    @Query("UPDATE jobs SET orderIndex=:o WHERE id=:id") suspend fun setOrder(id: Long, o: Int)
    @Query("SELECT COALESCE(MAX(orderIndex),0) FROM jobs") suspend fun maxOrder(): Int
    @Query("SELECT * FROM jobs WHERE status IN ('ANALISANDO','RASTREANDO','RENDERIZANDO','FINALIZANDO','PRONTO') ORDER BY orderIndex ASC, id ASC")
    suspend fun pendingJobs(): List<JobEntity>

    @Query("SELECT * FROM profiles ORDER BY id ASC") fun profiles(): Flow<List<ProfileEntity>>
    @Query("SELECT * FROM profiles ORDER BY id ASC") suspend fun profilesOnce(): List<ProfileEntity>
    @Query("SELECT * FROM profiles WHERE id=:id") suspend fun profile(id: Long): ProfileEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertProfile(p: ProfileEntity): Long
    @Query("DELETE FROM profiles WHERE id=:id") suspend fun deleteProfile(id: Long)
    @Query("SELECT COUNT(*) FROM profiles") suspend fun profileCount(): Int

    @Query("SELECT * FROM saved_styles ORDER BY id DESC") fun styles(): Flow<List<SavedStyleEntity>>
    @Query("SELECT * FROM saved_styles") suspend fun stylesOnce(): List<SavedStyleEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertStyle(s: SavedStyleEntity): Long
    @Query("DELETE FROM saved_styles WHERE id=:id") suspend fun deleteStyle(id: Long)
}

@Database(entities = [ProfileEntity::class, JobEntity::class, SavedStyleEntity::class], version = 1, exportSchema = true)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): R21Dao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(ctx: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "r21.db").fallbackToDestructiveMigration().build().also { inst = it }
        }
    }
}
