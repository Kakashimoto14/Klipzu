package com.klipzu.app.dj

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.klipzu.app.R
import com.klipzu.app.data.ThemeMode
import com.klipzu.app.dj.midi.DjMidiManager
import com.klipzu.app.dj.midi.MidiControl
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.MediaRepo
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.ui.theme.KlipzuTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The screen of Klipzu DJ Party Studio: [DjConsole], permissions and picking files. The music itself belongs to
 * [DjSession], and goes on without this screen.
 */
class DjStudioActivity : ComponentActivity() {
    private lateinit var dj: DjSession
    private lateinit var midi: DjMidiManager
    private val mixer get() = dj.mixer
    private val online get() = dj.online

    private var stage by mutableStateOf(false)
    private var library by mutableStateOf<List<LocalMedia>>(emptyList())
    private var showMixExport by mutableStateOf(false)
    private var exportingVideo by mutableStateOf(false)
    private var exportProgress by mutableStateOf(0f)
    private var midiLearnActive by mutableStateOf(false)

    /** The open song picker: for a deck, or for Up next when [deck] is null. */
    private class Picking(val deck: Deck?)
    private var picking by mutableStateOf<Picking?>(null)

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.RECORD_AUDIO] == true || has(Manifest.permission.RECORD_AUDIO)) startMic() else say(R.string.dj_mic_permission)
    }
    private val askMusic = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { scanLibrary() }
    private val browse = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = picking ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val track = DjTrack(uri, nameOf(uri), null, contentResolver.getType(uri)?.startsWith("video/", true) == true)
        if (target.deck != null) { mixer.load(target.deck, track); picking = null } else mixer.enqueue(track)
    }

    private val bringSounds = registerForActivityResult(object : ActivityResultContracts.OpenMultipleDocuments() {
        // "Recent" has no sound files, so it begins where downloads are.
        override fun createIntent(context: Context, input: Array<String>) = super.createIntent(context, input).apply {
            if (Build.VERSION.SDK_INT >= 26) putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"))
        }
    }) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val mine = mixer.pads.mine
        val app = applicationContext
        // Goes on when the screen turns.
        dj.bringing++
        dj.scope.launch {
            var failed = 0
            try { for (uri in uris) if (!mine.add(app, uri, nameOf(uri))) failed++ } finally { dj.bringing-- }
            mixer.pads.prepare(PartySfxBoard.Group.MINE)
            val text = if (failed == 0) app.getString(R.string.dj_mine_added) else app.getString(R.string.dj_mine_failed, failed)
            Toast.makeText(app, text, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark behind both system bars whatever the theme, so their icons must be light.
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }

        runCatching { if (MusicPlayer.state.value.isPlaying) MusicPlayer.toggle() }

        dj = DjSession.open(this)
        dj.screens++
        midi = DjMidiManager(
            context = applicationContext,
            mapper = com.klipzu.app.dj.midi.MidiMapper(java.io.File(filesDir, "dj/midi_map.tsv")),
            onAction = { action -> runOnUiThread { mixer.applyMidiAction(action) } },
        ).also { it.start() }
        com.klipzu.app.engine.Engine.warmUpSongs()

        // Not again when Android only makes the screen anew.
        if (savedInstanceState == null) loadFromIntent(intent)
        scanLibrary()

        setContent { KlipzuTheme(ThemeMode.DARK, dynamic = false) { Screen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadFromIntent(intent)
    }

    private fun loadFromIntent(intent: Intent) {
        intent.data?.let { uri ->
            val mime = intent.getStringExtra(EXTRA_MIME) ?: contentResolver.getType(uri) ?: "audio/*"
            // Never over a song that plays.
            val deck = if (dj.playing) mixer.other(mixer.leading()) else mixer.a
            mixer.load(deck, DjTrack(uri, intent.getStringExtra(EXTRA_TITLE) ?: nameOf(uri), null, mime.startsWith("video/", true)))
        }
    }

    private var askedBluetooth = false

    override fun onResume() {
        super.onResume()
        if (::dj.isInitialized) online.refreshYouTubeSession()
    }

    private fun openYouTubeSignIn() {
        startActivity(
            Intent(this, com.klipzu.app.ui.browser.BrowserActivity::class.java)
                .putExtra("url", "https://m.youtube.com")
                .putExtra("sign_in", "youtube.com"),
        )
    }

    @Composable
    private fun Screen() {
        val midiDevice by midi.connectedDeviceName.collectAsState()
        BackHandler(stage) { stage(false) }
        if (stage) PartyStage(mixer, ::turn) { stage(false) }
        else DjConsole(
            mixer, online,
            DjActions(
                back = ::finish,
                pick = { picking = Picking(it) },
                addToQueue = { picking = Picking(null) },
                toggleMic = ::toggleMic,
                toggleRecord = ::toggleRecord,
                say = ::say,
                bringSounds = { bringSounds.launch(arrayOf("audio/*", "video/*", "application/ogg")) },
                bringing = dj.bringing > 0,
                exportMixVideo = { showMixExport = true },
                midiDevice = midiDevice,
                midiLearn = midiLearnActive,
                toggleMidiLearn = {
                    midiLearnActive = !midiLearnActive
                    if (midiLearnActive) midi.mapper.startLearn(MidiControl.CROSSFADER) else midi.mapper.cancelLearn()
                },
                openYouTubeSignIn = ::openYouTubeSignIn,
            ),
        ) { stage(true) }

        if (showMixExport) {
            val savedMix = mixer.lastRecordedMix
            val chapters = mixer.lastRecordedChapters
            val chaptersText = YouTubeChapters.format(chapters)
            AlertDialog(
                onDismissRequest = { if (!exportingVideo) showMixExport = false },
                title = { Text(stringResource(R.string.dj_export_mix_video)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.dj_export_mix_desc))
                        if (chaptersText.isNotEmpty()) {
                            Text(chaptersText)
                            TextButton(onClick = {
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("YouTube Chapters", chaptersText))
                                Toast.makeText(this@DjStudioActivity, R.string.dj_chapters_copied, Toast.LENGTH_SHORT).show()
                            }) { Text(stringResource(R.string.dj_copy_chapters)) }
                        }
                        if (exportingVideo) {
                            LinearProgressIndicator(progress = { exportProgress }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(enabled = !exportingVideo && savedMix != null, onClick = {
                            savedMix?.let { startMixVideoExport(Uri.parse(it.file.uri), chapters, aspect9x16 = true) }
                        }) { Text("9:16") }
                        TextButton(enabled = !exportingVideo && savedMix != null, onClick = {
                            savedMix?.let { startMixVideoExport(Uri.parse(it.file.uri), chapters, aspect9x16 = false) }
                        }) { Text("16:9") }
                    }
                },
                dismissButton = {
                    TextButton(enabled = !exportingVideo, onClick = { showMixExport = false }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }

        picking?.let { p ->
            UnifiedSongChooserSheet(
                targetDeck = p.deck,
                mixer = mixer,
                online = online,
                library = library,
                canSeeAll = { MediaRepo.canReadAll(this, kind(it)) },
                onAllow = { askMusic.launch(MediaRepo.permissionsFor(setOf(kind(it)))) },
                onBrowse = { browse.launch(arrayOf("audio/*", "video/*")) },
                onLoadLocalDeck = { deck, m ->
                    mixer.load(deck, DjTrack(m))
                    picking = null
                },
                onToggleLocalQueue = { m ->
                    if (!mixer.queue.removeAll { it.uri == m.uri }) mixer.enqueue(DjTrack(m))
                },
                onBatchQueueLocal = { items ->
                    items.forEach { m ->
                        if (mixer.queue.none { it.uri == m.uri }) mixer.enqueue(DjTrack(m))
                    }
                    picking = null
                },
                onLoadOnlineDeck = { deck, song, video ->
                    val failed = { why: String -> Toast.makeText(this, "${song.title}: $why", Toast.LENGTH_LONG).show() }
                    online.load(deck, song, video, failed)
                    picking = null
                },
                onToggleOnlineQueue = { song, video ->
                    val failed = { why: String -> Toast.makeText(this, "${song.title}: $why", Toast.LENGTH_LONG).show() }
                    online.toggleNext(song, video, failed)
                },
                onStartVibeRadio = { words, video ->
                    online.start(words, video)
                    picking = null
                },
                onSignInYouTube = ::openYouTubeSignIn,
                onDismiss = { picking = null },
            )
        }
    }

    private fun startMixVideoExport(audioUri: Uri, chapters: List<TrackChapter>, aspect9x16: Boolean) {
        exportingVideo = true
        exportProgress = 0f
        val app = applicationContext
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                DjVideoExporter.exportMixVideo(
                    context = app,
                    audioUri = audioUri,
                    chapters = chapters,
                    aspect9x16 = aspect9x16,
                    onProgress = { pct -> runOnUiThread { exportProgress = pct } },
                )
            }
            exportingVideo = false
            showMixExport = false
            Toast.makeText(
                app,
                if (saved != null) R.string.dj_export_mix_done else R.string.dj_export_mix_failed,
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun stage(on: Boolean) {
        stage = on
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        if (!on) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun turn() {
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun kind(video: Boolean) = if (video) LocalMedia.Kind.VIDEO else LocalMedia.Kind.AUDIO

    private fun say(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun nameOf(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.substringBeforeLast('.')?.ifBlank { null } ?: getString(R.string.dj_local_track)

    private fun scanLibrary() {
        lifecycleScope.launch {
            val kinds = setOf(LocalMedia.Kind.AUDIO, LocalMedia.Kind.VIDEO)
            val klipzu = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = true) }.getOrDefault(emptyList())
            val all = runCatching { MediaRepo.scan(applicationContext, kinds, klipzuOnly = false) }.getOrDefault(emptyList())
            library = (klipzu + all).distinctBy { it.uri }
            mixer.library = library
        }
    }

    private fun toggleMic() {
        if (mixer.mic.active.value) { mixer.mic.stopMic(); return }
        val needed = buildList {
            if (!has(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 31 && !has(Manifest.permission.BLUETOOTH_CONNECT) && !askedBluetooth) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (needed.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= 31 && Manifest.permission.BLUETOOTH_CONNECT in needed) askedBluetooth = true
            askMic.launch(needed.toTypedArray())
        } else startMic()
    }

    private fun startMic() {
        mixer.mic.refreshDevices()
        if (!dj.requestFocus() || !mixer.mic.startMic()) say(R.string.dj_mic_failed)
    }

    private fun toggleRecord() {
        if (mixer.recording) { mixer.stopRecording(); return }
        val app = applicationContext
        mixer.startRecording { saved -> Toast.makeText(app, if (saved != null) R.string.dj_record_saved else R.string.dj_record_failed, Toast.LENGTH_LONG).show() }
    }

    /** The decks may go on playing, but never leave a live microphone behind. */
    override fun onStop() {
        super.onStop()
        mixer.mic.stopMic()
    }

    override fun onDestroy() {
        if (::midi.isInitialized) midi.stop()
        dj.screens--
        // The music goes on while you use the rest of Klipzu; its bar there brings you back, or stops it.
        if (isFinishing && !dj.busy) dj.close()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, uri: Uri? = null, mime: String? = null, title: String? = null) {
            val intent = Intent(context, DjStudioActivity::class.java).apply {
                if (uri != null) {
                    data = uri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (!mime.isNullOrBlank()) putExtra(EXTRA_MIME, mime)
                if (!title.isNullOrBlank()) putExtra(EXTRA_TITLE, title)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
