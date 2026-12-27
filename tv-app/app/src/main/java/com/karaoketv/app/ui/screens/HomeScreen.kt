package com.karaoketv.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.karaoketv.app.data.model.CachedSongItem
import com.karaoketv.app.data.model.SearchResultItem
import com.karaoketv.app.ui.TvUiState
import com.karaoketv.app.ui.components.QrCodeMiniBox
import com.karaoketv.app.ui.components.TvSongCard

@Composable
fun HomeScreen(
    state: TvUiState,
    onOpenNowPlaying: () -> Unit,
    onSearch: (String) -> Unit,
    onAddSearchResult: (SearchResultItem) -> Unit,
    onSelectCached: (CachedSongItem) -> Unit,
    onDeleteCached: (String) -> Unit,
    onUpdateServer: (String, Int) -> Unit,
    onRefresh: () -> Unit
) {
    var showSearchDialog by remember { mutableStateOf(false) }
    var showServerDialog by remember { mutableStateOf(false) }
    var selectedCachedForAction by remember { mutableStateOf<CachedSongItem?>(null) }
    var pendingDeleteSong by remember { mutableStateOf<CachedSongItem?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A0F1D), Color(0xFF050811))
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Header
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "KaraokeTV Hybrid",
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (state.isServerConnected) Color(0xFF10B981)
                                        else Color(0xFFEF4444)
                                    )
                            )
                            Text(
                                text = state.serverBanner,
                                fontSize = 14.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { showSearchDialog = true },
                            colors = ButtonDefaults.colors(
                                containerColor = Color(0xFF4F46E5),
                                focusedContainerColor = Color(0xFF6366F1),
                                contentColor = Color.White,
                                focusedContentColor = Color.White
                            )
                        ) {
                            Text("Cari Lagu")
                        }

                        if (state.currentSong != null) {
                            Button(
                                onClick = onOpenNowPlaying,
                                colors = ButtonDefaults.colors(
                                    containerColor = Color(0xFF059669),
                                    focusedContainerColor = Color(0xFF10B981),
                                    contentColor = Color.White,
                                    focusedContentColor = Color.White
                                )
                            ) {
                                Text("Layar Karaoke")
                            }
                        }

                        Button(onClick = onRefresh) {
                            Text("Refresh")
                        }

                        Button(onClick = { showServerDialog = true }) {
                            Text("IP Server")
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        QrCodeMiniBox(
                            url = state.serverAddress.baseUrl,
                            size = 64.dp
                        )
                    }
                }
            }

            // Carousel 1: Antrean Saat Ini (Up Next)
            item {
                val upNextItems = buildList {
                    state.currentSong?.let { add(it to true) }
                    state.queue.forEach { add(it to false) }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Antrean Saat Ini (Up Next)",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )

                    if (upNextItems.isEmpty()) {
                        Text(
                            text = "Antrean kosong. Cari lagu atau pilih dari Library HD AI, atau scan QR Code di pojok kanan atas.",
                            fontSize = 14.sp,
                            color = Color(0xFF64748B),
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                    } else {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            items(upNextItems, key = { it.first.itemId }) { (song, isCurrent) ->
                                TvSongCard(
                                    title = song.title,
                                    artist = "${song.artist} • ${song.requestedBy}",
                                    thumbnailUrl = song.thumbnailUrl,
                                    badgeText = when {
                                        isCurrent -> "Sedang Diputar"
                                        song.isCached -> "HD AI"
                                        else -> "Antre"
                                    },
                                    badgeColor = when {
                                        isCurrent -> Color(0xFF6366F1)
                                        song.isCached -> Color(0xFF10B981)
                                        else -> Color(0xFFF59E0B)
                                    },
                                    onClick = {
                                        if (isCurrent) onOpenNowPlaying()
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Carousel 2: Library Cached (HD AI)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Library Cached (HD AI) — ${state.cachedSongs.size} Lagu",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )

                    if (state.cachedSongs.isEmpty()) {
                        Text(
                            text = "Belum ada lagu di cache server atau server belum terhubung.",
                            fontSize = 14.sp,
                            color = Color(0xFF64748B),
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                    } else {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            items(state.cachedSongs, key = { it.videoId }) { song ->
                                TvSongCard(
                                    title = song.title,
                                    artist = song.artist,
                                    thumbnailUrl = song.thumbnailUrl,
                                    badgeText = "HD AI",
                                    badgeColor = Color(0xFF10B981),
                                    onClick = { selectedCachedForAction = song }
                                )
                            }
                        }
                    }
                }
            }

            // Carousel 3: Hasil Pencarian YouTube
            if (state.searchResults.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Hasil Pencarian YouTube (${state.searchResults.size})",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            items(state.searchResults, key = { it.videoId }) { item ->
                                TvSongCard(
                                    title = item.title,
                                    artist = item.artist,
                                    thumbnailUrl = item.thumbnailUrl,
                                    badgeText = if (item.isCached) "HD AI" else "YouTube",
                                    badgeColor = if (item.isCached) Color(0xFF10B981) else Color(0xFFEF4444),
                                    onClick = { onAddSearchResult(item) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSearchDialog) {
        SearchSongDialog(
            isSearching = state.isSearching,
            searchError = state.searchError,
            results = state.searchResults,
            onDismiss = { showSearchDialog = false },
            onSearch = onSearch,
            onSelectSong = { item ->
                onAddSearchResult(item)
                showSearchDialog = false
            }
        )
    }

    if (showServerDialog) {
        ServerConfigDialog(
            currentHost = state.serverAddress.host,
            currentPort = state.serverAddress.port,
            onDismiss = { showServerDialog = false },
            onSave = { host, port ->
                onUpdateServer(host, port)
                showServerDialog = false
            }
        )
    }

    selectedCachedForAction?.let { song ->
        AlertDialog(
            onDismissRequest = { selectedCachedForAction = null },
            title = { androidx.compose.material3.Text(song.title) },
            text = { androidx.compose.material3.Text("${song.artist} • Pilih aksi untuk lagu HD AI ini:") },
            confirmButton = {
                TextButton(onClick = {
                    onSelectCached(song)
                    selectedCachedForAction = null
                }) {
                    androidx.compose.material3.Text("Putar Lagu")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        pendingDeleteSong = song
                        selectedCachedForAction = null
                    }) {
                        androidx.compose.material3.Text("Hapus Cache", color = Color(0xFFEF4444))
                    }
                    TextButton(onClick = { selectedCachedForAction = null }) {
                        androidx.compose.material3.Text("Batal")
                    }
                }
            }
        )
    }

    pendingDeleteSong?.let { song ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSong = null },
            title = { androidx.compose.material3.Text("Hapus dari Library HD AI?") },
            text = {
                androidx.compose.material3.Text(
                    "File instrumental, vokal, dan lirik untuk \"${song.title}\" akan dihapus permanen dari laptop."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteCached(song.videoId)
                    pendingDeleteSong = null
                }) {
                    androidx.compose.material3.Text("Ya, Hapus", color = Color(0xFFEF4444))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSong = null }) {
                    androidx.compose.material3.Text("Batal")
                }
            }
        )
    }
}

@Composable
private fun SearchSongDialog(
    isSearching: Boolean,
    searchError: String?,
    results: List<SearchResultItem>,
    onDismiss: () -> Unit,
    onSearch: (String) -> Unit,
    onSelectSong: (SearchResultItem) -> Unit
) {
    var query by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text("Cari Lagu YouTube") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { androidx.compose.material3.Text("Judul lagu / artis") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { onSearch(query) }) {
                        androidx.compose.material3.Text("Cari")
                    }
                }

                if (isSearching) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        androidx.compose.material3.Text("Mencari di YouTube...")
                    }
                } else if (searchError != null) {
                    androidx.compose.material3.Text(searchError, color = Color(0xFFEF4444))
                } else if (results.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(results, key = { it.videoId }) { item ->
                            Button(
                                onClick = { onSelectSong(item) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.colors(
                                    containerColor = Color(0xFF1E293B),
                                    focusedContainerColor = Color(0xFF4F46E5),
                                    contentColor = Color.White,
                                    focusedContentColor = Color.White
                                )
                            ) {
                                Text(
                                    text = "${item.title} — ${item.artist}",
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                androidx.compose.material3.Text("Tutup")
            }
        }
    )
}

@Composable
private fun ServerConfigDialog(
    currentHost: String,
    currentPort: Int,
    onDismiss: () -> Unit,
    onSave: (String, Int) -> Unit
) {
    var host by remember { mutableStateOf(currentHost) }
    var port by remember { mutableStateOf(currentPort.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text("Konfigurasi Server Laptop") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { androidx.compose.material3.Text("IP Address Laptop (Emulator: 10.0.2.2)") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { ch -> ch.isDigit() } },
                    label = { androidx.compose.material3.Text("Port (default: 8000)") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(host, port.toIntOrNull() ?: 8000) }) {
                androidx.compose.material3.Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                androidx.compose.material3.Text("Batal")
            }
        }
    )
}
