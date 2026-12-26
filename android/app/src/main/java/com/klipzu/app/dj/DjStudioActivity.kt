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
import com.klipzu.app.R
import com.klipzu.app.data.ThemeMode
import com.klipzu.app.library.LocalMedia
import com.klipzu.app.library.MediaRepo
import com.klipzu.app.music.MusicPlayer
import com.klipzu.app.ui.theme.KlipzuTheme
import kotlinx.coroutines.launch

/**
 * The screen of Klipzu DJ Party Studio: [DjConsole], permissions and picking files. The music itself belongs to
 * [DjSession], and goes on without this screen.
 */
class DjStudioActivity : ComponentActivity() {
    private lateinit var dj: DjSession
    private val mixer get() = dj.mixer
    private val online get() = dj.online

    private var stage by mutableStateOf(false)
    private var library by mutableStateOf<List<LocalMedia>>(emptyList())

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

    @Composable
    private fun Screen() {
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
            ),
        ) { stage(true) }

        picking?.let { p ->
            DjSongPicker(
                deck = p.deck, queued = mixer.queue, library = library,
                canSeeAll = { MediaRepo.canReadAll(this, kind(it)) },
                onAllow = { askMusic.launch(MediaRepo.permissionsFor(setOf(kind(it)))) },
                onBrowse = { browse.launch(arrayOf("audio/*", "video/*")) },
                onPick = { m ->
                    val track = DjTrack(m)
                    if (p.deck != null) { mixer.load(p.deck, track); picking = null }
                    else if (!mixer.queue.removeAll { it.uri == m.uri }) mixer.enqueue(track)
                },
                online = online,
                onPickOnline = { song, video ->
                    val failed = { why: String -> Toast.makeText(this, "${song.title}: $why", Toast.LENGTH_LONG).show() }
                    if (p.deck != null) { online.load(p.deck, song, video, failed); picking = null } else online.toggleNext(song, video, failed)
                },
                onDismiss = { picking = null },
            )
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
