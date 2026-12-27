package com.karaoketv.app

import android.app.Application
import com.karaoketv.app.data.remote.KaraokeWebSocketClient
import com.karaoketv.app.data.remote.ServerConfigManager
import com.karaoketv.app.data.repository.KaraokeRepository
import com.karaoketv.app.player.KaraokeAudioPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class KaraokeTvApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

class AppContainer(application: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val serverConfigManager = ServerConfigManager(application)
    val repository = KaraokeRepository(serverConfigManager)
    val webSocketClient = KaraokeWebSocketClient(appScope)
    val audioPlayer = KaraokeAudioPlayer(application)
}
