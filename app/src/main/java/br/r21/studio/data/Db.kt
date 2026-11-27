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

@Entity(tableName = "athlete_refs")
class AthleteRefEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val profileId: Long = 0, val label: String = "",
    val torso: ByteArray = ByteArray(0), val legs: ByteArray = ByteArray(0), val thumbPath: String = "", val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "music")
data class MusicEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val uri: String, val title: String = "", val durationMs: Long = 0,
    val bpm: Float = 0f, val bpmConf: Float = 0f, val analysisPath: String = "", val enabled: Boolean = true, val addedAt: Long = System.currentTimeMillis(), val error: String = "",
)

@Entity(tableName = "auto_projects")
data class AutoProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String = "", val status: String = "IMPORTADO", val stage: String = "", val progress: Float = 0f,
    val message: String = "", val createdAt: Long = System.currentTimeMillis(), val updatedAt: Long = System.currentTimeMillis(), val settingsJson: String = "{}",
    val profileId: Long = 0, val report: String = "",
)

@Entity(tableName = "auto_videos")
data class AutoVideoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val projectId: Long = 0, val uri: String, val name: String = "", val durationUs: Long = 0,
    val width: Int = 0, val height: Int = 0, val fps: Float = 0f, val sizeBytes: Long = 0, val hasAudio: Boolean = false, val status: String = "IMPORTADO",
    val analysisKey: String = "", val error: String = "", val signature: String = "", val momentCount: Int = 0, val athleteCoverage: Float = -1f, val duplicateOf: Long = 0,
)

@Entity(tableName = "auto_outputs")
data class AutoOutputEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val projectId: Long = 0, val kind: String = "SHORT", val title: String = "", val aspect: String = "9:16",
    val durationMs: Long = 0, val planJson: String = "", val outputUri: String = "", val status: String = "PLANEJADO", val validationJson: String = "",
    val approved: Int = 0, val createdAt: Long = System.currentTimeMillis(), val coverUri: String = "", val width: Int = 0, val height: Int = 0, val sizeBytes: Long = 0, val message: String = "",
)

@Dao
interface R21Dao {
    @Query("SELECT * FROM athlete_refs ORDER BY id DESC") fun refs(): Flow<List<AthleteRefEntity>>
    @Query("SELECT * FROM athlete_refs") suspend fun refsOnce(): List<AthleteRefEntity>
    @Insert suspend fun insertRef(r: AthleteRefEntity): Long
    @Query("DELETE FROM athlete_refs WHERE id=:id") suspend fun deleteRef(id: Long)
    @Query("DELETE FROM athlete_refs") suspend fun deleteAllRefs()

    @Query("SELECT * FROM music ORDER BY id DESC") fun music(): Flow<List<MusicEntity>>
    @Query("SELECT * FROM music WHERE enabled=1") suspend fun musicEnabled(): List<MusicEntity>
    @Query("SELECT * FROM music WHERE id=:id") suspend fun musicById(id: Long): MusicEntity?
    @Insert suspend fun insertMusic(m: MusicEntity): Long
    @androidx.room.Update suspend fun updateMusic(m: MusicEntity)
    @Query("DELETE FROM music WHERE id=:id") suspend fun deleteMusic(id: Long)

    @Query("SELECT * FROM auto_projects ORDER BY id DESC") fun autoProjects(): Flow<List<AutoProjectEntity>>
    @Query("SELECT * FROM auto_projects WHERE id=:id") suspend fun autoProject(id: Long): AutoProjectEntity?
    @Query("SELECT * FROM auto_projects WHERE id=:id") fun autoProjectFlow(id: Long): Flow<AutoProjectEntity?>
    @Insert suspend fun insertAutoProject(p: AutoProjectEntity): Long
    @androidx.room.Update suspend fun updateAutoProject(p: AutoProjectEntity)
    @Query("UPDATE auto_projects SET status=:s, stage=:stage, progress=:p, message=:m, updatedAt=:now WHERE id=:id")
    suspend fun setAutoState(id: Long, s: String, stage: String, p: Float, m: String, now: Long = System.currentTimeMillis())
    @Query("DELETE FROM auto_projects WHERE id=:id") suspend fun deleteAutoProject(id: Long)

    @Query("SELECT * FROM auto_videos WHERE id=:id") suspend fun autoVideo(id: Long): AutoVideoEntity?
    @Query("SELECT * FROM auto_videos WHERE projectId=:pid ORDER BY id") fun autoVideosFlow(pid: Long): Flow<List<AutoVideoEntity>>
    @Query("SELECT * FROM auto_videos WHERE projectId=:pid ORDER BY id") suspend fun autoVideos(pid: Long): List<AutoVideoEntity>
    @Insert suspend fun insertAutoVideo(v: AutoVideoEntity): Long
    @androidx.room.Update suspend fun updateAutoVideo(v: AutoVideoEntity)
    @Query("DELETE FROM auto_videos WHERE projectId=:pid") suspend fun deleteAutoVideos(pid: Long)

    @Query("SELECT * FROM auto_outputs WHERE projectId=:pid ORDER BY id") fun autoOutputsFlow(pid: Long): Flow<List<AutoOutputEntity>>
    @Query("SELECT * FROM auto_outputs WHERE projectId=:pid ORDER BY id") suspend fun autoOutputs(pid: Long): List<AutoOutputEntity>
    @Query("SELECT * FROM auto_outputs WHERE id=:id") suspend fun autoOutput(id: Long): AutoOutputEntity?
    @Insert suspend fun insertAutoOutput(o: AutoOutputEntity): Long
    @androidx.room.Update suspend fun updateAutoOutput(o: AutoOutputEntity)
    @Query("DELETE FROM auto_outputs WHERE projectId=:pid") suspend fun deleteAutoOutputs(pid: Long)
    @Query("DELETE FROM auto_outputs WHERE id=:id") suspend fun deleteAutoOutput(id: Long)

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

@Database(entities = [ProfileEntity::class, JobEntity::class, SavedStyleEntity::class, AthleteRefEntity::class, MusicEntity::class, AutoProjectEntity::class, AutoVideoEntity::class, AutoOutputEntity::class], version = 2, exportSchema = true)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): R21Dao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(ctx: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "r21.db").addMigrations(MIGRATION_1_2).build().also { inst = it }
        }
    }
}
