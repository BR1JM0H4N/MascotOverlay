@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.brijmohan.overlays

import android.content.*
import android.graphics.Bitmap
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File

class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 0)
        setContent {
            val dark = isSystemInDarkTheme()
            val c = LocalContext.current
            val colors = if (Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(c) else dynamicLightColorScheme(c)
            } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colors) { Screen(tick) }
        }
    }

    override fun onResume() { super.onResume(); tick++ }
}

@Composable
private fun Screen(tick: Int) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("m", Context.MODE_PRIVATE) }
    val dir = remember { File(ctx.filesDir, "clips").apply { mkdirs() } }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var running by remember(tick) { mutableStateOf(OverlayService.running) }
    var moving by remember(tick) { mutableStateOf(OverlayService.moving) }
    val clips = remember(version) { dir.listFiles().orEmpty().sortedBy { it.name.lowercase() } }
    var selected by remember(tick, version) { mutableStateOf(prefs.getString("clip", null)) }
    var size by remember { mutableFloatStateOf(prefs.getInt("size", 35).toFloat()) }
    var px by remember(tick) { mutableFloatStateOf(prefs.getFloat("px", 0f)) }
    var py by remember(tick) { mutableFloatStateOf(prefs.getFloat("py", 0.7f)) }
    var doomed by remember { mutableStateOf<File?>(null) }

    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()
    fun send(action: String? = null) {
        if (running) ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(action))
    }
    fun place(x: Float, y: Float) {
        px = x; py = y
        prefs.edit().putFloat("px", x).putFloat("py", y).apply()
        send("place")
    }
    var full by remember { mutableStateOf(prefs.getBoolean("full", false)) }
    val granted = remember(tick) { FullOpacityService.instance != null }
    fun openAccessibility() = ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    fun toggle() {
        if (running) {
            ctx.stopService(Intent(ctx, OverlayService::class.java)); running = false; moving = false
        } else if (!(full && FullOpacityService.instance != null) && !Settings.canDrawOverlays(ctx)) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
        } else if (clips.isEmpty()) toast("Import a clip first")
        else { running = true; send() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val shown = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "mascot.mp4"
                    val base = shown.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "_").take(60)
                    var f = File(dir, "$base.mp4")
                    var n = 2
                    while (f.exists()) f = File(dir, "$base ${n++}.mp4")
                    val tmp = File(ctx.cacheDir, "import.mp4")
                    ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                    check(thumbnail(tmp) != null && tmp.renameTo(f))
                    prefs.edit().putString("clip", f.name).apply()
                }.isSuccess
            }
            if (ok) { version++; send() } else toast("Couldn't read that video")
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Overlays") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { picker.launch(arrayOf("video/mp4")) },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Import") })
        }
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Section(if (running) "Overlay is on" else "Overlay is off") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { toggle() }) { Text(if (running) "Stop" else "Start") }
                        FilledTonalButton(enabled = running, onClick = { moving = !moving; send("move") }) {
                            Text(if (moving) "Lock" else "Drag to move")
                        }
                    }
                }
            }
            item {
                Section("Opacity") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Full opacity", Modifier.weight(1f))
                        Switch(full, onCheckedChange = {
                            full = it
                            prefs.edit().putBoolean("full", it).apply()
                            send()
                            if (it && !granted) openAccessibility()
                        })
                    }
                    Text(
                        "Uses an accessibility service only to draw the mascot. It reads nothing on your screen. " +
                            "Off: 80% opacity so touches pass through.",
                        style = MaterialTheme.typography.bodySmall)
                    if (full && !granted) TextButton(onClick = { openAccessibility() }) {
                        Text("Turn on Overlays in Accessibility settings")
                    }
                }
            }
            item {
                Section("Size and position") {
                    Text("Size " + size.toInt() + "% of screen width")
                    Slider(size, { size = it }, valueRange = 10f..100f, onValueChangeFinished = {
                        prefs.edit().putInt("size", size.toInt()).apply(); send("place")
                    })
                    Text("Horizontal")
                    Slider(px, { px = it }, onValueChangeFinished = { place(px, py) })
                    Text("Vertical")
                    Slider(py, { py = it }, onValueChangeFinished = { place(px, py) })
                    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        listOf("Top left" to (0f to 0f), "Top right" to (1f to 0f), "Center" to (.5f to .5f),
                            "Bottom left" to (0f to 1f), "Bottom right" to (1f to 1f)).forEach { (label, p) ->
                            AssistChip(onClick = { place(p.first, p.second) }, label = { Text(label) })
                        }
                    }
                }
            }
            item { Text("Mascots", style = MaterialTheme.typography.titleLarge) }
            if (clips.isEmpty()) item { Text("No mascots yet. Tap Import to add one.") }
            items(clips, key = { it.name }) { f ->
                val image by produceState<Bitmap?>(null, f) { value = withContext(Dispatchers.IO) { thumbnail(f) } }
                Card(onClick = { selected = f.name; prefs.edit().putString("clip", f.name).apply(); send() }) {
                    ListItem(
                        headlineContent = { Text(f.nameWithoutExtension) },
                        supportingContent = { Text(if (selected == f.name) "Selected" else "${f.length() / 1024} KB") },
                        leadingContent = {
                            Box(Modifier.size(64.dp), Alignment.Center) {
                                image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                            }
                        },
                        trailingContent = {
                            IconButton(onClick = { doomed = f }) { Icon(Icons.Default.Delete, "Delete") }
                        })
                }
            }
            item {
                ElevatedCard(Modifier.fillMaxWidth(), colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(24.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Favorite, null)
                        Text("About Overlays", style = MaterialTheme.typography.titleLarge)
                        Text("Made by BR1JM0H4N")
                        Text("No internet access. Your clips stay on this device.", style = MaterialTheme.typography.bodySmall)
                        FilledTonalButton(onClick = {
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/BR1JM0H4N"))) }
                        }) { Text("github.com/BR1JM0H4N") }
                    }
                }
            }
        }
    }

    doomed?.let { f ->
        AlertDialog(
            onDismissRequest = { doomed = null },
            title = { Text("Delete " + f.nameWithoutExtension + "?") },
            confirmButton = {
                TextButton(onClick = {
                    f.delete(); doomed = null; version++
                    if (dir.listFiles().isNullOrEmpty()) { if (running) toggle() } else send()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { doomed = null }) { Text("Cancel") } })
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
