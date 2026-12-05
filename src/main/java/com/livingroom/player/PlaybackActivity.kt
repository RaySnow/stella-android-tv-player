package com.livingroom.player

import android.app.Activity
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import com.livingroom.player.VideoPlaybackControls.Option
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
open class PlaybackActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val files = Executors.newSingleThreadExecutor()
    private lateinit var library: MediaLibrary
    private var filmArtwork: LibraryArtwork? = null
    private lateinit var item: LibraryItem
    private lateinit var root: FrameLayout
    private lateinit var controls: View
    private var videoControls: VideoPlaybackControls? = null
    private val playing get() = mediaPlayer?.isPlaying == true
    private lateinit var status: TextView
    private lateinit var timeline: SeekBar
    private lateinit var clock: TextView
    private var engine: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
    private var mediaDescriptor: AssetFileDescriptor? = null
    private var videoView: VLCVideoLayout? = null
    private var session: MediaSession? = null
    private lateinit var audioManager: AudioManager
    private lateinit var audioRequest: AudioFocusRequest
    private var started = false
    private var hasPlayed = false
    private var soft = false
    private var ended = false
    private var stoppedByBackground = false
    private var scrubbing = false
    private var pendingSeek = 0L
    private var time = 0L
    private var length = 0L
    private var subtitle: Uri? = null
    private var subtitleDelay = 0L
    private val hideVideoControls = Runnable {
        if (mediaPlayer?.isPlaying == true && seekKey == null && videoControls?.inPanel != true) hideControls()
    }
    private var seekKey: Int? = null
    private var holdStartedAt = 0L
    private var seekPreview: Long? = null
    private var lastRemoteSeekAt = 0L
    private var lastRemoteTarget = 0L
    private var confirmKey: Int? = null
    private var speed = 1f
    private var videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
    private val repeatSeek = object : Runnable {
        override fun run() {
            val key = seekKey ?: return
            val elapsed = SystemClock.uptimeMillis() - holdStartedAt
            val increment = when {
                elapsed >= 2_500 -> 60_000L
                elapsed >= 1_200 -> 30_000L
                else -> 10_000L
            }
            previewSeek(if (key == KeyEvent.KEYCODE_DPAD_LEFT) -increment else increment)
            handler.postDelayed(this, 300)
        }
    }

    private var replacingHomeRequest = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        library = MediaLibrary(this)
        val requested = intent.data
        val fromChannel = this is HomePlaybackActivity && requested?.scheme == RecentImportsChannel.SCHEME
        if (this is HomePlaybackActivity && !fromChannel) {
            finish()
            return
        }
        val channelItem = if (fromChannel) RecentImportsChannel.resolve(library, requireNotNull(requested)) else null
        val savedUri = saved?.getString("item")?.let(Uri::parse)
        if (fromChannel && channelItem == null && savedUri == null) {
            toast("影片已移除或暂时无法打开")
            finish()
            return
        }
        val uri = savedUri ?: channelItem?.uri ?: requested
        if (uri == null || uri.scheme !in listOf("file", "content", "smb") ||
            (uri.scheme == "smb" && ((!fromChannel && intent.action == Intent.ACTION_VIEW) || uri.userInfo != null))) {
            finish()
            return
        }
        if (uri.scheme == "file") {
            val path = uri.path?.let(::File)
            if (!uri.authority.isNullOrEmpty() || path == null || !playableExtension(path.name) ||
                LocalMediaFiles(this).location(path) == null) {
                finish()
                return
            }
        }
        immersive()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        item = channelItem?.takeIf { it.uri == uri } ?: library.describe(uri, intent.type)
        if (uri.scheme == "smb" && item.source.isBlank()) {
            finish()
            return
        }
        if (item.audio) {
            toast("请用 Stella 音乐打开音频")
            finish()
            return
        }
        audioManager = getSystemService(AudioManager::class.java)
        audioRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener({ focus ->
                if (focus == AudioManager.AUDIOFOCUS_LOSS || focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                    focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) pause()
            }, handler).build()
        session = MediaSession(this, "StellaPlayer").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { play() }
                override fun onPause() { pause() }
                override fun onSeekTo(pos: Long) { seek(pos) }
            }, handler)
            isActive = true
        }
        draw()
        openItem(when {
            savedUri != null -> saved.getLong("time")
            else -> library.progress(item.id).time
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (this is HomePlaybackActivity) {
            setIntent(intent)
            replacingHomeRequest = true
            recreate()
        }
    }

    private fun draw() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        videoView = null
        videoControls = null
        status = label("", 16, MINT).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = border(0xdc202020.toInt(), Color.TRANSPARENT)
        }
        videoView = VLCVideoLayout(this).also { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        root.setOnClickListener { showControls() }
        root.isFocusable = false
        val overlay = VideoPlaybackControls(this, item.videoInfo)
        videoControls = overlay
        controls = overlay
        timeline = overlay.timeline
        clock = overlay.clock
        configureTimeline()
        if (item.videoInfo.kind == VideoKind.SERIES) overlay.addShortcut("选集") { showEpisodes() }
        overlay.addShortcut("倍速") { showSpeed() }
        overlay.addShortcut("字幕") { showSubtitles() }
        overlay.addShortcut("音轨") { showAudioTracks() }
        overlay.addShortcut("影片信息") { showFilmInformation() }
        overlay.addShortcut("更多") { showVideoOptions() }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(11) })
        setContentView(root)
        timeline.requestFocus()
    }

    private fun configureTimeline() {
        timeline.apply {
            max = 1000
            contentDescription = "播放进度"
            keyProgressIncrement = 25
            progressTintList = actionColor()
            isFocusable = true
            splitTrack = false
            progressBackgroundTintList = ColorStateList.valueOf(0xff63716b.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    scrubbing = true
                    handler.removeCallbacks(hideVideoControls)
                }
                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    scrubbing = false
                    seek(length * seekBar.progress / seekBar.max)
                    showControls()
                }
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser && !scrubbing) seek(length * progress / seekBar.max)
                }
            })
        }
    }

    private fun openItem(resume: Long) {
        finishRemoteSeek(commit = false)
        lastRemoteSeekAt = 0
        hasPlayed = false
        ended = false
        stoppedByBackground = false
        soft = false
        subtitleDelay = 0
        subtitle = library.subtitleFor(item) ?: adjacentFile(item.uri, "srt") ?: adjacentFile(item.uri, "ass")
        playFrom(resume)
    }

    private fun playFrom(resume: Long, autoplay: Boolean = true) {
        disposePlayer()
        time = resume
        length = item.duration
        pendingSeek = resume
        started = false
        setStatus(if (soft) "尝试软件解码…" else "正在打开…")
        if (audioManager.requestAudioFocus(audioRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            setStatus("音频输出当前不可用")
            return
        }
        try {
            val vlc = engine ?: LibVLC(this).also { engine = it }
            val player = MediaPlayer(vlc).also { mediaPlayer = it }
            videoView?.let {
                player.attachViews(it, null, true, false)
                player.videoScale = videoScale
            }
            val media = when (item.uri.scheme) {
                "content" -> {
                    val descriptor = contentResolver.openAssetFileDescriptor(item.uri, "r") ?: error("媒体文件不可读")
                    mediaDescriptor = descriptor
                    Media(vlc, descriptor)
                }
                else -> Media(vlc, item.uri)
            }
            try {
                media.setHWDecoderEnabled(!soft, false)
                if (item.uri.scheme == "smb") SmbCredentials(this).apply(Uri.parse(item.source), media)
                player.media = media
            } finally {
                media.release()
            }
            player.setEventListener { event ->
                if (player === mediaPlayer && !isFinishing) {
                    onPlayerEvent(player, event)
                    if (!autoplay && event.type == MediaPlayer.Event.Playing && player.volume == 0) {
                        player.pause()
                        player.volume = 100
                    }
                }
            }
            if (!autoplay) player.volume = 0
            player.play()
        } catch (_: Exception) {
            disposePlayer()
            setStatus("无法打开文件，请检查文件和访问权限")
            showControls()
        } catch (_: LinkageError) {
            disposePlayer()
            setStatus("此设备无法加载 LibVLC")
        }
        updateControls()
    }

    private fun onPlayerEvent(player: MediaPlayer, event: MediaPlayer.Event) {
        when (event.type) {
            MediaPlayer.Event.Playing -> {
                val first = !started
                started = true
                hasPlayed = true
                setStatus("")
                if (first) {
                    if (speed != 1f) player.rate = speed
                    player.spuDelay = subtitleDelay
                    subtitle?.let { attachSubtitle(it, announce = false) }
                }
                applyResume(player)
                showControls()
            }
            MediaPlayer.Event.SeekableChanged, MediaPlayer.Event.LengthChanged -> {
                length = player.length.takeIf { it > 0 } ?: length
                applyResume(player)
            }
            MediaPlayer.Event.TimeChanged -> time = event.timeChanged.coerceAtLeast(0)
            MediaPlayer.Event.Paused -> {
                savePosition()
                if (hasWindowFocus()) showControls()
            }
            MediaPlayer.Event.EndReached -> {
                playbackEnded()
                return
            }
            MediaPlayer.Event.EncounteredError -> {
                if (!soft && item.uri.scheme != "smb") {
                    soft = true
                    playFrom(time)
                    return
                }
                setStatus("播放失败。请检查片源、格式或网络连接")
                showControls()
            }
        }
        updateControls()
    }

    private fun playbackEnded() {
        ended = true
        finishRemoteSeek(commit = false)
        pendingSeek = 0
        savePosition()
        setStatus("播放结束")
        showControls()
        updateControls()
    }

    private fun applyResume(player: MediaPlayer) {
        if (started && pendingSeek > 0 && player.isSeekable && length > 0) {
            seek(pendingSeek)
            pendingSeek = 0
        }
    }

    private fun setStatus(message: String) {
        status.text = message
        status.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showControls() {
        val hidden = controls.visibility != View.VISIBLE
        controls.visibility = View.VISIBLE
        if (hidden) videoControls?.timeline?.requestFocus()
        handler.removeCallbacks(hideVideoControls)
        if (seekKey == null && !scrubbing && mediaPlayer?.isPlaying == true) {
            handler.postDelayed(hideVideoControls, 5_000)
        }
    }

    private fun hideControls() {
        controls.visibility = View.GONE
        videoControls?.resetPanel()
        handler.removeCallbacks(hideVideoControls)
    }

    private fun updateControls() {
        val overlay = videoControls
        if (overlay != null) overlay.renderPauseIndicator(!playing && (hasPlayed || ended), ended)
        val displayedTime = seekPreview ?: time
        if (!scrubbing) timeline.progress = if (length <= 0) 0
            else (displayedTime.coerceIn(0, length).toDouble() / length * timeline.max).toInt()
        val timing = "${formatTime(displayedTime)} / ${formatTime(length)}"
        if (clock.text != timing) clock.text = timing
        session?.setPlaybackState(PlaybackState.Builder().setActions(
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_SEEK_TO)
            .setState(if (ended) PlaybackState.STATE_STOPPED else if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
            time, if (playing) mediaPlayer?.rate ?: 1f else 0f).build())
    }

    private fun seek(position: Long) {
        val player = mediaPlayer ?: return
        if (!started || !player.isSeekable || length <= 0 || ended) return
        time = position.coerceIn(0, (length - 500).coerceAtLeast(0))
        player.setTime(time, false)
        updateControls()
    }

    private fun play() {
        if (playing) return
        if (ended || mediaPlayer == null) {
            openItem(if (ended) 0 else time)
        } else if (audioManager.requestAudioFocus(audioRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            mediaPlayer?.play()
        }
    }

    private fun toggle() {
        if (playing) pause() else play()
    }

    private fun pause() {
        mediaPlayer?.pause()
    }
    private fun showEpisodes() {
        val info = item.videoInfo
        val episodes = orderedSeriesEpisodes((library.indexed().filter {
            !it.audio && it.videoInfo.kind == VideoKind.SERIES && it.videoInfo.seriesKey == info.seriesKey
        } + item).distinctBy(LibraryItem::id))
        videoControls?.showPanel("选集", episodes.map { episode ->
            val metadata = episode.videoInfo
            val name = listOfNotNull(metadata.season?.let { "第 ${it} 季" },
                metadata.episode?.let { "第 ${it} 集" }, metadata.episodeTitle)
                .ifEmpty { listOf(episode.name) }.joinToString(" · ")
            Option(name, selected = episode.id == item.id) {
                if (episode.id == item.id) {
                    videoControls?.dismissPanel()
                } else {
                    savePosition()
                    disposePlayer()
                    item = episode
                    draw()
                    openItem(library.progress(episode.id).time)
                }
            }
        })
    }

    private fun showSpeed() {
        videoControls?.showPanel("播放倍速", listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).map { rate ->
            Option("${rate}×", selected = rate == speed) {
                speed = rate
                mediaPlayer?.rate = rate
                showSpeed()
                updateControls()
            }
        })
    }

    private fun showAudioTracks() {
        val player = mediaPlayer ?: return
        val tracks = player.audioTracks.orEmpty().filter { it.id >= 0 }
        val options = tracks.map { track ->
            Option(track.name, selected = track.id == player.audioTrack) {
                if (player.setAudioTrack(track.id)) showAudioTracks() else toast("无法切换音轨")
            }
        }.ifEmpty { listOf(Option("没有可切换的音轨")) }
        videoControls?.showPanel("音轨", options)
    }

    private fun showSubtitles(focusIndex: Int = -1) {
        val player = mediaPlayer ?: return
        val tracks = player.spuTracks.orEmpty().filter { it.id >= 0 }
        fun trackOption(id: Int, title: String) =
            Option(title, selected = id == player.spuTrack) {
                if (player.setSpuTrack(id)) showSubtitles() else toast("无法切换字幕")
            }
        videoControls?.showPanel("字幕", listOf(
            Option("加载外挂字幕") {
                videoControls?.dismissPanel()
                pickSubtitle()
            },
            Option("字幕同步", formatSubtitleDelay()) { showSubtitleDelay() },
            trackOption(-1, "关闭字幕")
        ) + tracks.map { trackOption(it.id, it.name) }, focusIndex = focusIndex)
    }

    private fun showSubtitleDelay(focus: Int = 0) {
        val labels = listOf("提前 0.5 秒", "重置", "延后 0.5 秒")
        val options = labels.mapIndexed { index, title ->
            Option(title) {
                subtitleDelay = when (index) {
                    0 -> subtitleDelay - 500_000
                    1 -> 0
                    else -> subtitleDelay + 500_000
                }
                mediaPlayer?.spuDelay = subtitleDelay
                showSubtitleDelay(index)
            }
        }
        videoControls?.showPanel("字幕同步", listOf(Option("当前延迟", formatSubtitleDelay())) + options,
            focusIndex = focus + 1, back = { showSubtitles(focusIndex = 1) })
    }

    private fun formatSubtitleDelay(): String {
        val millis = subtitleDelay / 1000
        return if (millis > 0) "+$millis ms" else "$millis ms"
    }

    private fun showFilmInformation() {
        val poster = videoControls?.showFilmInformation(item.videoInfo) ?: return
        if (item.videoInfo.poster == null || !poster.isAttachedToWindow) return
        val artwork = filmArtwork ?: LibraryArtwork(this, loadVideoFrames = false) { library.tmdbSettings }
            .also { filmArtwork = it }
        artwork.load(item, poster)
    }

    private fun showVideoOptions(focusIndex: Int = 0) {
        videoControls?.showPanel("更多", listOf(
            Option("画面比例", if (videoScale == MediaPlayer.ScaleType.SURFACE_BEST_FIT) "适应屏幕" else "裁切填满") {
                showVideoScale()
            },
            Option("视频信息") { showVideoInfo() }
        ), focusIndex = focusIndex)
    }

    private fun showVideoScale() {
        val modes = listOf("适应屏幕" to MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            "裁切填满" to MediaPlayer.ScaleType.SURFACE_FIT_SCREEN)
        videoControls?.showPanel("画面比例", modes.map { (label, mode) ->
            Option(label, selected = mode == videoScale) {
                videoScale = mode
                mediaPlayer?.videoScale = mode
                showVideoScale()
            }
        }, back = { showVideoOptions() })
    }

    private fun showVideoInfo() {
        val track = mediaPlayer?.currentVideoTrack
        val options = buildList {
            add(Option("片源", "原画"))
            if (track != null) {
                if (track.width > 0 && track.height > 0) add(Option("分辨率", "${track.width} × ${track.height}"))
                track.codec?.takeIf { it.isNotBlank() }?.let { add(Option("视频编码", it)) }
            }
            if (length > 0) add(Option("时长", formatTime(length)))
        }
        videoControls?.showPanel("视频信息", options, back = { showVideoOptions(focusIndex = 1) })
    }

    private fun pickSubtitle() {
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
                PICK_SUBTITLE)
        }.onFailure {
            val initial = item.localPath.takeIf(String::isNotEmpty)?.let(::File)
            pickLocalMedia("加载外挂字幕", initialFile = initial, accept = { it.extension() in subtitleExtensions }) { uri ->
                useSubtitle(uri, persist = true)
            }
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (result != RESULT_OK || code != PICK_SUBTITLE) return
        val persist = runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        useSubtitle(uri, persist)
    }

    private fun useSubtitle(uri: Uri, persist: Boolean) {
        if (persist) library.saveSubtitle(item.id, uri)
        subtitle = uri
        attachSubtitle(uri, true)
    }

    private fun attachSubtitle(uri: Uri, announce: Boolean) {
        val player = mediaPlayer ?: return
        val source = item.source
        val stageLocally = uri.scheme in listOf("content", "smb")
        files.execute {
            val attachable = runCatching {
                if (!stageLocally) uri else {
                    val name = if (uri.scheme == "smb") uri.lastPathSegment.orEmpty()
                    else contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
                    val suffix = name.extension().takeIf { it in subtitleExtensions } ?: "srt"
                    val file = File.createTempFile("subtitle-", ".$suffix", cacheDir)
                    try {
                        companionStream(uri, source) { input ->
                            file.outputStream().use { output -> input.copyBounded(output, 20_000_000) }
                        }
                    } catch (error: Exception) {
                        file.delete()
                        throw error
                    }
                    Uri.fromFile(file)
                }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed || player !== mediaPlayer) {
                    if (stageLocally) attachable?.path?.let { File(it).delete() }
                    return@runOnUiThread
                }
                val added = attachable != null && player.addSlave(IMedia.Slave.Type.Subtitle, attachable, true)
                if (stageLocally) {
                    attachable?.path?.let { if (added) subtitleCache.add(File(it)) else File(it).delete() }
                }
                if (announce) toast(if (added) "已加载字幕" else "无法加载字幕")
            }
        }
    }

    private fun <T> companionStream(uri: Uri, source: String, read: (InputStream) -> T): T {
        if (uri.scheme == "smb") return readSmbCompanion(this, Uri.parse(source), uri, read)
        return (contentResolver.openInputStream(uri) ?: error("文件不可读")).use(read)
    }

    private fun beginRemoteSeek(key: Int) {
        if (seekKey != null) finishRemoteSeek(commit = true)
        holdStartedAt = SystemClock.uptimeMillis()
        seekKey = key
        showControls()
        if (started && !ended && length > 0 && mediaPlayer?.isSeekable == true) {
            seekPreview = if (lastRemoteSeekAt > 0 && holdStartedAt - lastRemoteSeekAt < 300) lastRemoteTarget else time
            previewSeek(if (key == KeyEvent.KEYCODE_DPAD_LEFT) -10_000 else 10_000)
            handler.postDelayed(repeatSeek, 450)
        }
    }

    private fun previewSeek(delta: Long) {
        val target = seekPreview ?: return
        seekPreview = (target + delta).coerceIn(0, (length - 500).coerceAtLeast(0))
        updateControls()
    }

    private fun finishRemoteSeek(commit: Boolean) {
        handler.removeCallbacks(repeatSeek)
        val target = seekPreview
        seekPreview = null
        seekKey = null
        if (commit && target != null) {
            lastRemoteTarget = target
            lastRemoteSeekAt = SystemClock.uptimeMillis()
            seek(target)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::controls.isInitialized) return super.dispatchKeyEvent(event)
        val key = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) {
            if (key == seekKey) {
                finishRemoteSeek(commit = !event.isCanceled)
                showControls()
                updateControls()
                return true
            }
            if (key == confirmKey) {
                confirmKey = null
                return true
            }
        }
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        when (key) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (event.repeatCount == 0) toggle()
                showControls()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { play(); showControls(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { pause(); showControls(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(time + 10_000); showControls(); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(time - 10_000); showControls(); return true }
        }
        val overlay = videoControls ?: return super.dispatchKeyEvent(event)
        val hidden = overlay.visibility != View.VISIBLE
        if (key in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER ||
            key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            (key == KeyEvent.KEYCODE_BACK && !hidden)) {
            showControls()
        }
        if (hidden || overlay.inTransport) {
            when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.repeatCount == 0) beginRemoteSeek(key)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.repeatCount == 0) {
                        confirmKey = key
                        toggle()
                        showControls()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> return true
                KeyEvent.KEYCODE_DPAD_DOWN -> if (hidden) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && videoControls?.visibility == View.VISIBLE) {
            showControls()
        }
        return super.dispatchTouchEvent(event)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        val overlay = videoControls
        when {
            overlay?.inPanel == true -> {
                overlay.dismissPanel()
                showControls()
            }
            overlay?.visibility == View.VISIBLE -> {
                finishRemoteSeek(commit = false)
                hideControls()
            }
            else -> finish()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val overlay = videoControls ?: return
        if (!hasFocus) {
            finishRemoteSeek(commit = false)
            confirmKey = null
            handler.removeCallbacks(hideVideoControls)
            updateControls()
        } else if (overlay.visibility == View.VISIBLE) {
            showControls()
        }
    }

    override fun onStop() {
        if (playing) {
            stoppedByBackground = true
            pause()
        }
        savePosition()
        session?.isActive = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        immersive()
        session?.isActive = true
        if (stoppedByBackground) {
            stoppedByBackground = false
            play()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        if (!replacingHomeRequest && ::item.isInitialized) {
            out.putString("item", item.id)
            out.putLong("time", time)
        }
        super.onSaveInstanceState(out)
    }

    private fun savePosition() {
        if (hasPlayed) library.saveProgress(item, time, length, ended)
    }

    private val subtitleCache = mutableListOf<File>()

    private fun disposePlayer() {
        val player = mediaPlayer ?: return
        mediaPlayer = null
        player.setEventListener(null)
        player.stop()
        if (videoView != null) player.detachViews()
        player.release()
        runCatching { mediaDescriptor?.close() }
        mediaDescriptor = null
        subtitleCache.forEach(File::delete)
        subtitleCache.clear()
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        files.shutdownNow()
        filmArtwork?.close()
        disposePlayer()
        engine?.release()
        session?.release()
        if (::audioManager.isInitialized) audioManager.abandonAudioFocusRequest(audioRequest)
        super.onDestroy()
    }

    companion object {
        private const val PICK_SUBTITLE = 202
    }
}

class HomePlaybackActivity : PlaybackActivity()

private fun InputStream.copyBounded(out: OutputStream, limit: Int) {
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val count = read(buffer)
        if (count < 0) return
        total += count
        check(total <= limit)
        out.write(buffer, 0, count)
    }
}
