package com.karaoketv.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.karaoketv.app.ui.MainViewModel
import com.karaoketv.app.ui.TvScreen
import com.karaoketv.app.ui.screens.HomeScreen
import com.karaoketv.app.ui.screens.NowPlayingScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appContainer = (application as KaraokeTvApp).container

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val vm: MainViewModel = viewModel(factory = MainViewModel.Factory(appContainer))
                val state by vm.uiState.collectAsStateWithLifecycle()

                when (state.activeScreen) {
                    TvScreen.HOME -> {
                        HomeScreen(
                            state = state,
                            onOpenNowPlaying = { vm.openNowPlaying() },
                            onSearch = { query -> vm.searchYouTube(query) },
                            onAddSearchResult = { item -> vm.addSearchResultToQueue(item) },
                            onSelectCached = { item -> vm.playCachedSong(item) },
                            onDeleteCached = { videoId -> vm.deleteCachedSong(videoId) },
                            onUpdateServer = { host, port -> vm.updateServerAddress(host, port) },
                            onRefresh = { vm.refreshFromServer() }
                        )
                    }

                    TvScreen.NOW_PLAYING -> {
                        NowPlayingScreen(
                            state = state,
                            positionMsFlow = vm.positionMsFlow,
                            onControl = { action, value -> vm.sendControl(action, value) },
                            onSeekRelative = { deltaMs -> vm.seekRelative(deltaMs) },
                            onAdjustLyricOffset = { deltaMs -> vm.adjustLyricOffset(deltaMs) },
                            onResetLyricOffset = { vm.resetLyricOffset() },
                            onSelectLyricMode = { mode -> vm.setLyricMode(mode) },
                            onBackToHome = { vm.navigateHome() }
                        )
                    }
                }
            }
        }
    }
}
