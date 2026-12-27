@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package com.photoorganizer.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.photoorganizer.app.data.DuplicateGroup
import com.photoorganizer.app.data.KeepState
import com.photoorganizer.app.data.MediaItem
import com.photoorganizer.app.data.MediaType
import com.photoorganizer.app.data.Source
import com.photoorganizer.app.viewmodel.MainViewModel
import java.io.File

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7CDEFF),
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E)
)

@Composable
fun PhotoOrganizerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}

@Composable
fun AppRoot(vm: MainViewModel) {
    val context = LocalContext.current
    var hasPerm by remember { mutableStateOf(hasImagePermission(context)) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { hasPerm = hasImagePermission(context) }

    if (!hasPerm) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text("Need photo access to index your gallery.")
            Button(
                onClick = { permLauncher.launch(imagePermissions()) },
                modifier = Modifier.padding(top = 16.dp)
            ) { Text("Grant photos") }
        }
        return
    }

    val items by vm.items.collectAsStateWithLifecycle()
    val trips by vm.trips.collectAsStateWithLifecycle()
    val scan by vm.scan.collectAsStateWithLifecycle()
    val face by vm.face.collectAsStateWithLifecycle()
    val dupes by vm.duplicates.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var openTrip by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var status by remember { mutableStateOf("") }

    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            vm.removeFromIndex(selected.toList())
            selected = emptySet()
            status = "Deleted"
        }
    }

    fun requestDelete() {
        val uris = selected.map { Uri.parse(it) }
        if (uris.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 30) {
            val pi = MediaStore.createDeleteRequest(context.contentResolver, uris)
            deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } else {
            uris.forEach { context.contentResolver.delete(it, null, null) }
            vm.removeFromIndex(selected.toList())
            selected = emptySet()
        }
    }

    val enrollPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris -> if (uris.isNotEmpty()) vm.enroll(uris) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (openTrip != null) "Trip" else "Photo Organizer") },
                actions = {
                    IconButton(onClick = { vm.startScan() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Scan")
                    }
                }
            )
        },
        bottomBar = {
            if (openTrip == null) {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        icon = { Icon(Icons.Default.PhotoLibrary, null) },
                        label = { Text("Trips") }
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = { Icon(Icons.Default.Face, null) },
                        label = { Text("Me") }
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        icon = { Icon(Icons.Default.ContentCopy, null) },
                        label = { Text("Dupes") }
                    )
                    NavigationBarItem(
                        selected = tab == 3,
                        onClick = { tab = 3 },
                        icon = { Icon(Icons.Default.Description, null) },
                        label = { Text("Docs") }
                    )
                    NavigationBarItem(
                        selected = tab == 4,
                        onClick = { tab = 4 },
                        icon = { Icon(Icons.Default.Folder, null) },
                        label = { Text("Junk") }
                    )
                }
            }
        },
        floatingActionButton = {
            if (selected.isNotEmpty()) {
                FloatingActionButton(onClick = { requestDelete() }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete")
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (scan?.running == true) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp))
                    Text(scan?.message ?: "Scanning", modifier = Modifier.padding(start = 12.dp))
                }
            }
            if (status.isNotBlank()) {
                Text(status, Modifier.padding(horizontal = 12.dp))
            }

            when {
                openTrip != null -> {
                    TextButton(onClick = { openTrip = null; selected = emptySet() }) {
                        Text("Back")
                    }
                    PhotoGrid(
                        items = items.filter { it.tripId == openTrip },
                        selected = selected,
                        onToggle = { uri ->
                            selected = if (uri in selected) selected - uri else selected + uri
                        }
                    )
                }
                tab == 0 -> {
    val photos = items.filter { it.type == MediaType.PHOTO }
    if (photos.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(scan?.message ?: "No photos yet")
                Button(onClick = { vm.startScan() }, modifier = Modifier.padding(top = 12.dp)) {
                    Text(if (scan?.running == true) "Scanning…" else "Scan photos")
                }
            }
        }
                    } else {
                        LazyColumn(contentPadding = PaddingValues(12.dp)) {
                            items(trips, key = { it.tripId }) { album ->
                                Card(
                                    onClick = { openTrip = album.tripId; selected = emptySet() },
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                ) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        AsyncImage(
                                            model = thumb(context, album.coverUri),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(64.dp)
                                        )
                                        Column(Modifier.padding(start = 12.dp)) {
                                            Text(album.title, style = MaterialTheme.typography.titleMedium)
                                            Text("${album.count} photos")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                tab == 1 -> {
                    if (face == null) {
                        Column(Modifier.padding(24.dp)) {
                            Text("Pick 5-10 clear photos of you. Stored once on this phone.")
                            Button(
                                onClick = {
                                    enrollPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier.padding(top = 12.dp)
                            ) { Text("Enroll my face") }
                        }
                    } else {
                        Text("Enrolled ${face!!.enrolledCount} faces", Modifier.padding(12.dp))
                        PhotoGrid(
                            items = items.filter { it.hasMyFace },
                            selected = selected,
                            onToggle = { uri ->
                                selected = if (uri in selected) selected - uri else selected + uri
                            }
                        )
                    }
                }
                tab == 2 -> DuplicatesTab(
                    vm = vm,
                    groups = dupes,
                    selected = selected,
                    onSelect = { selected = it },
                    onStatus = { status = it }
                )
                tab == 3 -> DocsTab(vm, items, statusSetter = { status = it })
                tab == 4 -> {
                    val junk = items.filter {
                        it.type == MediaType.PHOTO &&
                            it.keep == KeepState.UNKNOWN &&
                            it.source in setOf(Source.WHATSAPP, Source.SHAREIT, Source.SCREENSHOT, Source.DOWNLOAD)
                    }
                    PhotoGrid(
                        items = junk,
                        selected = selected,
                        onToggle = { uri ->
                            selected = if (uri in selected) selected - uri else selected + uri
                        },
                        onKeep = { item -> vm.setKeep(item, KeepState.KEEP) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DuplicatesTab(
    vm: MainViewModel,
    groups: List<DuplicateGroup>,
    selected: Set<String>,
    onSelect: (Set<String>) -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var onlyExact by remember { mutableStateOf(false) }
    val shown = if (onlyExact) groups.filter { it.exact } else groups
    val wasted = shown.sumOf { it.wastedBytes }

    Column(Modifier.fillMaxSize()) {
        Text("Extra copies: ${bytes(wasted)}", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        Row(
            Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = onlyExact,
                onClick = { onlyExact = !onlyExact },
                label = { Text("Exact only") }
            )
            TextButton(onClick = {
                onSelect(shown.flatMap { vm.extraUris(it) }.toSet())
            }) { Text("Select extras") }
            Button(onClick = { vm.collectDuplicates { onStatus("Copied to $it") } }) {
                Text("Copy extras to folder")
            }
        }
        if (shown.isEmpty()) {
            Text("No duplicates. Run scan first.", Modifier.padding(24.dp))
            return
        }
        LazyColumn {
            items(shown, key = { it.id }) { g ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Column(Modifier.padding(8.dp)) {
                        Text(
                            (if (g.exact) "Exact" else "Similar") + " · extras " + bytes(g.wastedBytes)
                        )
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp)) {
                            g.items.forEach { item ->
                                val isKeep = item.uri == g.keepUri
                                Box(
                                    Modifier
                                        .padding(end = 6.dp)
                                        .size(96.dp)
                                        .then(
                                            when {
                                                item.uri in selected -> Modifier.border(2.dp, Color(0xFFFF6B6B))
                                                isKeep -> Modifier.border(2.dp, Color(0xFF7CDEFF))
                                                else -> Modifier
                                            }
                                        )
                                ) {
                                    AsyncImage(
                                        model = thumb(context, item.uri),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .combinedClickable(
                                                onClick = {
                                                    if (isKeep) return@combinedClickable
                                                    onSelect(
                                                        if (item.uri in selected) selected - item.uri
                                                        else selected + item.uri
                                                    )
                                                },
                                                onLongClick = {
                                                    onSelect(
                                                        (selected - item.uri) + vm.extraUris(
                                                            g.copy(keepUri = item.uri)
                                                        )
                                                    )
                                                }
                                            )
                                    )
                                    Text(
                                        if (isKeep) "KEEP" else item.source.name,
                                        color = Color.White,
                                        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocsTab(vm: MainViewModel, items: List<MediaItem>, statusSetter: (String) -> Unit) {
    val context = LocalContext.current
    val docs = items.filter { it.type == MediaType.DOC }
    val allFiles = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!allFiles) {
                Button(onClick = {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                    intent.data = Uri.parse("package:" + context.packageName)
                    context.startActivity(intent)
                }) { Text("All files access") }
            }
            Button(onClick = { vm.collectDocs { statusSetter("Copied to $it") } }) {
                Text("Copy to Documents/PhotoOrganizerDocs")
            }
        }
        LazyColumn {
            items(docs, key = { it.uri }) { doc ->
                Card(
                    onClick = { openDoc(context, doc) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(doc.name ?: doc.uri)
                        Text(doc.source.name + "  " + doc.mime, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoGrid(
    items: List<MediaItem>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onKeep: ((MediaItem) -> Unit)? = null
) {
    val context = LocalContext.current
    LazyVerticalGrid(columns = GridCells.Fixed(3), contentPadding = PaddingValues(2.dp)) {
        items(items, key = { it.uri }) { item ->
            Box(
                Modifier
                    .aspectRatio(1f)
                    .padding(1.dp)
                    .then(
                        if (item.uri in selected) Modifier.border(2.dp, Color(0xFF7CDEFF))
                        else Modifier
                    )
                    .combinedClickable(
                        onClick = { onToggle(item.uri) },
                        onLongClick = { onKeep?.invoke(item) }
                    )
            ) {
                AsyncImage(
                    model = thumb(context, item.uri),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

private fun thumb(context: android.content.Context, uri: String?) =
    ImageRequest.Builder(context).data(uri).size(256).crossfade(true).build()

private fun imagePermissions(): Array<String> {
    return if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun hasImagePermission(context: android.content.Context): Boolean {
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE
    return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
}

private fun openDoc(context: android.content.Context, item: MediaItem) {
    val parsed = Uri.parse(item.uri)
    val uri = if (parsed.scheme == "file") {
        FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            File(parsed.path ?: return)
        )
    } else parsed
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, item.mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, "Open"))
}

private fun bytes(n: Long): String {
    if (n < 1024) return "$n B"
    if (n < 1024 * 1024) return "${n / 1024} KB"
    return "%.1f MB".format(n / (1024.0 * 1024))
}
