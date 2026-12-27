package com.reanime.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.reanime_core.AnimeSummary
import uniffi.reanime_core.ExtractedItem
import uniffi.reanime_core.HtmlExtractRule
import uniffi.reanime_core.ReanimeClient
import uniffi.reanime_core.openClient
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dbPath = File(filesDir, "reanime.db").absolutePath
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                ReanimeApp(dbPath)
            }
        }
    }
}

@Composable
fun ReanimeApp(dbPath: String) {
    val scope = rememberCoroutineScope()
    var client by remember { mutableStateOf<ReanimeClient?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<List<AnimeSummary>>(emptyList()) }
    var watchlistIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember { mutableStateOf("Loading Rust core...") }
    var loading by remember { mutableStateOf(false) }
    var activeVideoUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val c = withContext(Dispatchers.IO) { openClient(dbPath) }
            client = c
            val cached = withContext(Dispatchers.IO) { c.searchAnime("", 40u) }
            val saved = withContext(Dispatchers.IO) { c.listWatchlist().map { it.animeId }.toSet() }
            catalog = cached
            watchlistIds = saved
            status = if (cached.isEmpty()) "Tap Sync to load catalog" else "${cached.size} titles cached"
            if (cached.isEmpty()) {
                loading = true
                val fetched = withContext(Dispatchers.IO) {
                    c.syncJikanCatalog("", System.currentTimeMillis() / 1000L)
                }
                catalog = fetched
                status = "Loaded ${fetched.size} titles"
                loading = false
            }
        } catch (t: Throwable) {
            loading = false
            status = "Error (${t::class.simpleName}): ${t.message ?: t.toString()}"
        }
    }

    if (activeVideoUrl != null) {
        ReanimePlayerScreen(
            url = activeVideoUrl!!,
            title = "Reanime Player",
            animeId = activeVideoUrl!!.hashCode().toString(),
            episodeNumber = 1u,
            client = client,
            onClose = { activeVideoUrl = null }
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Text("H") },
                    label = { Text("Catalog") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Text("E") },
                    label = { Text("Extract") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Text("W") },
                    label = { Text("Watchlist") }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp)) {
            when (tab) {
                0 -> CatalogTab(
                    catalog = catalog,
                    watchlistIds = watchlistIds,
                    status = status,
                    loading = loading,
                    onSync = { query ->
                        val c = client ?: return@CatalogTab
                        scope.launch {
                            loading = true
                            try {
                                val res = withContext(Dispatchers.IO) {
                                    c.syncJikanCatalog(query, System.currentTimeMillis() / 1000L)
                                }
                                catalog = res
                                status = "Synced ${res.size} titles"
                            } catch (e: Exception) {
                                status = "Sync error: ${e.message}"
                            } finally {
                                loading = false
                            }
                        }
                    },
                    onToggleWatchlist = { animeId ->
                        val c = client ?: return@CatalogTab
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                c.toggleWatchlist(animeId, true, System.currentTimeMillis() / 1000L)
                            }
                            watchlistIds = withContext(Dispatchers.IO) {
                                c.listWatchlist().map { it.animeId }.toSet()
                            }
                        }
                    }
                )
                1 -> ExtractorTab(
                    client = client,
                    onPlayVideo = { url -> activeVideoUrl = url }
                )
                2 -> WatchlistTab(
                    items = catalog.filter { it.id in watchlistIds },
                    onRemove = { animeId ->
                        val c = client ?: return@WatchlistTab
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                c.toggleWatchlist(animeId, true, System.currentTimeMillis() / 1000L)
                            }
                            watchlistIds = withContext(Dispatchers.IO) {
                                c.listWatchlist().map { it.animeId }.toSet()
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun CatalogTab(
    catalog: List<AnimeSummary>,
    watchlistIds: Set<String>,
    status: String,
    loading: Boolean,
    onSync: (String) -> Unit,
    onToggleWatchlist: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search title") },
            modifier = Modifier.weight(1f),
            singleLine = true
        )
        Button(onClick = { onSync(query) }, modifier = Modifier.align(Alignment.CenterVertically)) {
            Text("Sync")
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(status, style = MaterialTheme.typography.bodySmall)
        if (loading) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
    }
    Spacer(modifier = Modifier.height(8.dp))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(catalog, key = { it.id }) { item ->
            val saved = item.id in watchlistIds
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AsyncImage(
                        model = item.coverUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(64.dp, 90.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${item.status} | Ep: ${item.episodeCount} | Rating: ${item.rating ?: "-"}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(onClick = { onToggleWatchlist(item.id) }) {
                            Text(if (saved) "In Watchlist" else "Add Watchlist")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ExtractorTab(
    client: ReanimeClient?,
    onPlayVideo: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var listUrl by remember { mutableStateOf("https://") }
    var itemSel by remember { mutableStateOf(".card") }
    var titleSel by remember { mutableStateOf(".title") }
    var linkSel by remember { mutableStateOf("a") }
    var imgSel by remember { mutableStateOf("img") }
    var videoSel by remember { mutableStateOf("video[src], video source[src], source[src]") }
    var directVideo by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ExtractedItem>>(emptyList()) }
    var videos by remember { mutableStateOf<List<String>>(emptyList()) }
    var sourceUrl by remember { mutableStateOf("https://api.jikan.moe/v4") }
    var msg by remember { mutableStateOf("No WebView: uses Rust reqwest + scraper") }

    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        try {
            sourceUrl = withContext(Dispatchers.IO) { c.getSourceUrl() }
        } catch (_: Throwable) {}
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Catalog API Source", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = sourceUrl,
                onValueChange = { sourceUrl = it },
                label = { Text("Base API URL (https://)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val c = client ?: return@Button
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { c.setSourceUrl(sourceUrl) }
                            msg = "Saved source: $sourceUrl"
                        } catch (t: Throwable) {
                            msg = "Source error: ${t.message}"
                        }
                    }
                }) { Text("Save Source") }
                OutlinedButton(onClick = {
                    val def = "https://api.jikan.moe/v4"
                    sourceUrl = def
                    val c = client ?: return@OutlinedButton
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { c.setSourceUrl(def) }
                            msg = "Reset to default source"
                        } catch (t: Throwable) {
                            msg = "Reset error: ${t.message}"
                        }
                    }
                }) { Text("Default") }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text("Rust HTML / Video Extractor", style = MaterialTheme.typography.titleMedium)
            Text(msg, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(listUrl, { listUrl = it }, label = { Text("Authorized HTTPS URL") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(itemSel, { itemSel = it }, label = { Text("Item CSS selector") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(titleSel, { titleSel = it }, label = { Text("Title CSS selector") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(linkSel, { linkSel = it }, label = { Text("Link CSS selector") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(imgSel, { imgSel = it }, label = { Text("Image CSS selector") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(videoSel, { videoSel = it }, label = { Text("Video CSS selector") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val c = client ?: return@Button
                    scope.launch {
                        try {
                            val rule = HtmlExtractRule("custom", listUrl, itemSel, titleSel, linkSel, imgSel, videoSel)
                            val items = withContext(Dispatchers.IO) { c.extractHtmlList(rule) }
                            results = items
                            msg = "Extracted ${items.size} items"
                        } catch (e: Exception) {
                            msg = "Extract error: ${e.message}"
                        }
                    }
                }) { Text("Extract List") }
                Button(onClick = {
                    val c = client ?: return@Button
                    scope.launch {
                        try {
                            val srcs = withContext(Dispatchers.IO) { c.extractVideoSources(listUrl, videoSel) }
                            videos = srcs
                            msg = "Found ${srcs.size} video URL(s)"
                        } catch (e: Exception) {
                            msg = "Video extract error: ${e.message}"
                        }
                    }
                }) { Text("Extract Video") }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(directVideo, { directVideo = it }, label = { Text("Direct .mp4 / .m3u8 URL") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { if (directVideo.isNotBlank()) onPlayVideo(directVideo.trim()) }) {
                Text("Play with Media3")
            }
        }
        items(videos) { url ->
            Card(modifier = Modifier.fillMaxWidth().clickable { onPlayVideo(url) }) {
                Text("Play: $url", modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        items(results) { item ->
            Card(modifier = Modifier.fillMaxWidth().clickable {
                if (item.linkUrl.isNotBlank()) {
                    listUrl = item.linkUrl
                }
            }) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                    Text(item.linkUrl, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun WatchlistTab(items: List<AnimeSummary>, onRemove: (String) -> Unit) {
    if (items.isEmpty()) {
        Text("Watchlist is empty.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(items, key = { it.id }) { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(10.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(item.title, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { onRemove(item.id) }) { Text("Remove") }
                }
            }
        }
    }
}
