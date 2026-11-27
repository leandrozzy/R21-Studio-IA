package br.r21.studio

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import br.r21.studio.data.AppDb
import br.r21.studio.data.R21Dao
import br.r21.studio.data.Prefs
import br.r21.studio.data.ProfileEntity
import br.r21.studio.graphics.Fonts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class R21App : Application() {
    lateinit var db: AppDb; private set
    lateinit var prefs: Prefs; private set
    lateinit var autoPrefs: br.r21.studio.auto.AutoPrefs; private set
    val dao: R21Dao get() = db.dao()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        Fonts.init(this)
        db = AppDb.get(this)
        prefs = Prefs(this)
        autoPrefs = br.r21.studio.auto.AutoPrefs(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Fila de renderização", NotificationManager.IMPORTANCE_LOW)
        )
        scope.launch {
            if (dao.profileCount() == 0) {
                // perfil inicial editável (dados só aparecem na arte quando o usuário os seleciona)
                dao.upsertProfile(ProfileEntity(
                    fullName = "Rodrigo Ribeiro", sportName = "Rodrigo R21", number = "21", position = "", foot = "Canhoto",
                    club = "Escola Flamengo Miramar-PB", modality = "CAMPO",
                    socials = "@escolaflamengopb\nYouTube @Rodrigo_Football_R21\nInstagram @rodrigo_football_r21",
                ))
                dao.upsertProfile(ProfileEntity(
                    fullName = "Rodrigo Ribeiro", sportName = "Rodrigo R21", number = "21", foot = "Canhoto",
                    club = "CFC Meninos da Paraíba", modality = "FUTSAL",
                    socials = "@cfcmeninosdapb\nYouTube @Rodrigo_Football_R21\nInstagram @rodrigo_football_r21",
                ))
            }
        }
    }

    companion object {
        const val CHANNEL = "r21_queue"
        lateinit var instance: R21App; private set
    }
}
