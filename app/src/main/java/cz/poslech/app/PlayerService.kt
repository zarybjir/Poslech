package cz.poslech.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/**
 * Přehrávání běží tady, ne v obrazovce appky — proto hraje i se zhasnutým
 * displejem a dá se ovládat z oznámení, zamčené obrazovky a sluchátek.
 */
class PlayerService : Service() {

    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private var focusRequest: AudioFocusRequest? = null

    var book: Book? = null
        private set
    var chapter = 0
        private set
    var isPlaying = false
        private set
    /** Kapitola se načítá (soubor se otevírá). */
    var preparing = false
        private set
    private var pendingSeek = 0L
    private var pausedAt = 0L
    private var resumeOnFocusGain = false
    private var foreground = false

    /** Časovač spánku: kdy vypnout (0 = nevypínat), -1 = na konci kapitoly. */
    var sleepAt = 0L
        private set
    var sleepEndOfChapter = false
        private set

    // ------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        createChannel()
        session = MediaSession(this, "Poslech").apply {
            setCallback(sessionCallback)
            @Suppress("DEPRECATION")
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setSessionActivity(openAppIntent())
            isActive = true
        }
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        instance = this
    }

    override fun onDestroy() {
        instance = null
        saveNow()
        main.removeCallbacksAndMessages(null)
        try { unregisterReceiver(noisy) } catch (_: Exception) {}
        releasePlayer()
        abandonFocus()
        session.isActive = false
        session.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Appka odsunutá ze seznamu spuštěných aplikací → přestat hrát a skončit. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        pause()
        leaveForeground()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Systém dává 5 s na zobrazení oznámení — ukázat ho hned, ať appka nespadne.
        goForeground()
        when (intent?.action) {
            ACT_OPEN -> openBook(intent.getStringExtra(EXTRA_BOOK) ?: prefs.lastBook, autoplay = true)
            ACT_TOGGLE -> toggle()
            ACT_PLAY -> play()
            ACT_PAUSE -> pause()
            ACT_FWD -> skip(prefs.skipSec * 1000L)
            ACT_BACK -> skip(-prefs.skipSec * 1000L)
            ACT_NEXT -> changeChapter(chapter + 1)
            ACT_PREV -> previousChapter()
            ACT_SLEEP -> setSleep(intent.getIntExtra(EXTRA_MINUTES, 0))
            ACT_STOP -> { pause(); stopSelf() }
        }
        if (!isPlaying && !preparing) leaveForeground()
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------------
    // Ovládání

    fun openBook(id: String, autoplay: Boolean) {
        if (id.isEmpty()) return
        val b = Library.find(this, id) ?: return
        if (book?.id == id && player != null) {
            if (autoplay && !isPlaying) play()
            return
        }
        saveNow()
        book = b
        session.setSessionActivity(openAppIntent())
        // Jednotlivé soubory z „Otevřít v…“ nemíchat do pruhu „Pokračovat“ u knih.
        if (!Library.isSingle(id)) prefs.lastBook = id
        prefs.markFinished(id, false)
        val place = prefs.place(id)
        chapter = place?.chapter?.coerceIn(0, b.chapters.lastIndex) ?: 0
        var ms = place?.ms ?: 0L
        // Po delší pauze se kousek vrátit, ať člověk naváže.
        if (place != null && System.currentTimeMillis() - place.savedAt > 60_000L) {
            ms = (ms - prefs.rewindSec * 1000L).coerceAtLeast(0L)
        }
        loadChapter(ms, autoplay)
    }

    fun toggle() = if (isPlaying) pause() else play()

    fun play() {
        val b = book
        if (b == null) {
            if (prefs.lastBook.isNotEmpty()) openBook(prefs.lastBook, true)
            return
        }
        val p = player
        if (p == null || preparing || broken) {
            // Žádný nebo pokažený přehrávač → kapitolu otevřít znovu na uloženém místě.
            if (!preparing) loadChapter(prefs.place(b.id)?.ms ?: 0L, true)
            return
        }
        if (!requestFocus()) return
        if (pausedAt > 0 && System.currentTimeMillis() - pausedAt > 30_000L && prefs.rewindSec > 0) {
            p.seekTo((p.currentPosition - prefs.rewindSec * 1000).coerceAtLeast(0))
        }
        p.setVolume(1f, 1f)
        p.start()
        applySpeed(p)
        isPlaying = true
        pausedAt = 0
        goForeground()
        startTicker()
        updateSession()
    }

    fun pause() {
        val p = player
        if (p != null && isPlaying) {
            p.pause()
            isPlaying = false
            pausedAt = System.currentTimeMillis()
            saveNow()
            updateSession()
            leaveForeground()
        }
    }

    fun skip(deltaMs: Long) {
        val p = player ?: return
        if (preparing || broken) return
        val target = p.currentPosition + deltaMs
        val dur = p.duration.toLong()
        when {
            target < 0 && chapter > 0 && deltaMs < 0 -> {
                // Zpět přes začátek kapitoly → konec předchozí.
                val prevDur = book?.chapters?.getOrNull(chapter - 1)?.durationMs ?: 0L
                changeChapter(chapter - 1, (prevDur + target).coerceAtLeast(0L))
            }
            target >= dur && dur > 0 -> changeChapter(chapter + 1)
            else -> {
                p.seekTo(target.coerceAtLeast(0).toInt())
                saveNow()
                updateSession()
            }
        }
    }

    fun seekTo(ms: Long) {
        val p = player ?: return
        if (preparing || broken) return
        p.seekTo(ms.coerceIn(0L, p.duration.toLong()).toInt())
        saveNow()
        updateSession()
    }

    /** Na začátek kapitoly; když už na začátku jsme, na předchozí kapitolu. */
    fun previousChapter() {
        val p = player
        if (p != null && !preparing && !broken && p.currentPosition > 5000) {
            p.seekTo(0); saveNow(); updateSession()
        } else changeChapter(chapter - 1)
    }

    fun changeChapter(index: Int, startMs: Long = 0L, play: Boolean? = null) {
        val b = book ?: return
        if (index < 0) { if (!preparing && !broken) player?.seekTo(0); return }
        if (index > b.chapters.lastIndex) {
            finishBook()
            return
        }
        val wasPlaying = play ?: (isPlaying || preparing)
        chapter = index
        loadChapter(startMs, wasPlaying)
    }

    fun setSleep(minutes: Int) {
        main.removeCallbacks(sleepTick)
        when {
            minutes == 0 -> {
                sleepAt = 0; sleepEndOfChapter = false
            }
            minutes < 0 -> {
                sleepAt = 0; sleepEndOfChapter = true
            }
            else -> {
                sleepEndOfChapter = false
                sleepAt = System.currentTimeMillis() + minutes * 60_000L
                prefs.sp.edit().putInt(Prefs.K_SLEEP_LAST, minutes).apply()
                main.post(sleepTick)
            }
        }
    }

    fun applySettingsNow() {
        player?.let { if (isPlaying) applySpeed(it) }
    }

    /** Pozice od začátku kapitoly v ms (pro obrazovku). */
    // Přehrávače se na pozici a délku smí ptát jen po otevření souboru:
    // starší Androidy jinak nahlásí chybu (−38) a kapitola by se přeskočila.
    val positionMs: Long get() {
        val p = player
        if (p == null || preparing || broken) return pendingSeek
        return try { p.currentPosition.toLong() } catch (_: Exception) { pendingSeek }
    }
    val chapterDurationMs: Long get() {
        val fromList = book?.chapters?.getOrNull(chapter)?.durationMs ?: 0L
        val p = player
        if (p == null || preparing || broken) return fromList
        return try { p.duration.toLong().takeIf { it > 0 } ?: fromList } catch (_: Exception) { fromList }
    }

    /** Co se nepovedlo (ukazuje se na obrazovce přehrávače), nebo null. */
    @Volatile var lastError: String? = null
        private set

    /** Přehrávač nahlásil chybu a už se ho na nic neptáme. */
    @Volatile private var broken = false
    /** Kolikrát po sobě se kapitolu nepodařilo otevřít (ochrana proti přeskakování celé knihy). */
    private var failedOpens = 0

    // ------------------------------------------------------------------
    // Přehrávač

    private fun loadChapter(startMs: Long, autoplay: Boolean) {
        val b = book ?: return
        val ch = b.chapters.getOrNull(chapter) ?: return
        releasePlayer()
        preparing = true
        pendingSeek = startMs
        // Novou kapitolu uložit hned, ne až za 5 s.
        prefs.savePlace(b.id, chapter, startMs)
        val p = MediaPlayer()
        player = p
        p.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
        p.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        broken = false
        p.setOnPreparedListener {
            if (it !== player) return@setOnPreparedListener
            preparing = false
            failedOpens = 0
            lastError = null
            if (startMs > 0) it.seekTo(startMs.toInt())
            pausedAt = 0
            updateSession()
            if (autoplay) play() else { leaveForeground(); saveNow() }
        }
        p.setOnCompletionListener {
            if (it !== player || broken) return@setOnCompletionListener
            if (sleepEndOfChapter) {
                sleepEndOfChapter = false
                isPlaying = false
                changeChapter(chapter + 1)
                pause()
                return@setOnCompletionListener
            }
            changeChapter(chapter + 1)
        }
        p.setOnErrorListener { mp, _, _ ->
            if (mp !== player || broken) return@setOnErrorListener true
            broken = true
            val wasOpening = preparing
            val wasPlaying = isPlaying || (preparing && autoplay)
            preparing = false
            isPlaying = false
            val here = book?.id
            main.post {
                if (book?.id != here) return@post
                if (wasOpening) {
                    lastError = "Soubor „${ch.name}“ telefon neumí přehrát."
                    val single = (book?.chapters?.size ?: 0) <= 1
                    // Soubor nejde otevřít → další kapitola (nejvýš 3× po sobě).
                    if (!single && ++failedOpens <= 3) changeChapter(chapter + 1, 0L, wasPlaying)
                    else { failedOpens = 0; releasePlayer(); updateSession(); leaveForeground() }
                } else {
                    // Chyba během hraní → stejnou kapitolu otevřít znovu na uloženém místě.
                    loadChapter(prefs.place(here ?: "")?.ms ?: 0L, wasPlaying)
                }
            }
            true
        }
        try {
            p.setDataSource(applicationContext, ch.uri)
            p.prepareAsync()
        } catch (_: Exception) {
            preparing = false
            broken = true
            lastError = "Soubor „${ch.name}“ nejde otevřít."
        }
        updateSession()
    }

    private fun applySpeed(p: MediaPlayer) {
        if (Build.VERSION.SDK_INT < 23) return
        try {
            // Rychlost měnit jen při hraní: u pozastaveného přehrávače by ho
            // starší Androidy samy spustily.
            p.playbackParams = p.playbackParams.setSpeed(prefs.speed / 100f)
        } catch (_: Exception) {}
    }

    private fun releasePlayer() {
        main.removeCallbacks(ticker)
        player?.let {
            try { it.reset(); it.release() } catch (_: Exception) {}
        }
        player = null
        isPlaying = false
        preparing = false
    }

    private fun finishBook() {
        val b = book ?: return
        releasePlayer()
        chapter = 0
        prefs.savePlace(b.id, 0, 0)
        prefs.markFinished(b.id, true)
        updateSession()
        leaveForeground()
    }

    private fun saveNow() {
        val b = book ?: return
        // Během otevírání kapitoly přehrávač ještě neví, kde je — uložit cílové místo.
        val ms = if (preparing || player == null || broken) pendingSeek
        else try { player?.currentPosition?.toLong() } catch (_: Exception) { null } ?: return
        prefs.savePlace(b.id, chapter, ms)
    }

    /** Každých 5 s uložit pozici — kdyby se telefon vybil, nic se neztratí. */
    private val ticker = object : Runnable {
        override fun run() {
            if (!isPlaying) return
            saveNow()
            main.postDelayed(this, 5000)
        }
    }

    private fun startTicker() {
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, 5000)
    }

    private val sleepTick = object : Runnable {
        override fun run() {
            if (sleepAt == 0L) return
            val left = sleepAt - System.currentTimeMillis()
            val p = player
            when {
                left <= 0 -> {
                    sleepAt = 0
                    pause()
                    p?.setVolume(1f, 1f)
                }
                left < 30_000 && prefs.sleepFade && p != null && isPlaying -> {
                    // Posledních 30 s pomalu ztišit.
                    val v = (left / 30_000f).coerceIn(0.05f, 1f)
                    p.setVolume(v, v)
                    main.postDelayed(this, 1000)
                }
                else -> main.postDelayed(this, if (left < 60_000) 1000 else 15_000)
            }
        }
    }

    // ------------------------------------------------------------------
    // Zvukový fokus: telefonát, navigace apod. přehrávání přeruší.

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { resumeOnFocusGain = false; pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // U mluveného slova raději zastavit než ztišit — jinak by člověk něco zmeškal.
                if (isPlaying) { resumeOnFocusGain = true; pause() }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnFocusGain) { resumeOnFocusGain = false; play() }
            }
        }
    }

    private fun requestFocus(): Boolean {
        val r = if (Build.VERSION.SDK_INT >= 26) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(focusListener)
                .build().also { focusRequest = it }
            audio.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(focusListener)
    }

    /** Vytažení sluchátek → pauza (ať se kniha nerozezní po celém autobuse). */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { pause() }
    }

    // ------------------------------------------------------------------
    // Sluchátka, zamčená obrazovka, hodinky

    private val sessionCallback = object : MediaSession.Callback() {
        override fun onPlay() = play()
        override fun onPause() = pause()
        override fun onStop() = pause()
        override fun onFastForward() = skip(prefs.skipSec * 1000L)
        override fun onRewind() = skip(-prefs.skipSec * 1000L)
        override fun onSeekTo(pos: Long) = seekTo(pos)
        // Tlačítka „další/předchozí“ na sluchátkách: posun o kus, nebo kapitola.
        override fun onSkipToNext() =
            if (prefs.headsetChapters) changeChapter(chapter + 1) else skip(prefs.skipSec * 1000L)
        override fun onSkipToPrevious() =
            if (prefs.headsetChapters) previousChapter() else skip(-prefs.skipSec * 1000L)
    }

    private fun updateSession() {
        val b = book
        val state = when {
            preparing -> PlaybackState.STATE_BUFFERING
            isPlaying -> PlaybackState.STATE_PLAYING
            b != null -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_NONE
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP
                )
                .setState(state, positionMs, if (isPlaying) prefs.speed / 100f else 0f)
                .build()
        )
        if (b != null) {
            session.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "Kapitola ${chapter + 1} z ${b.chapters.size}")
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, b.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, b.title)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, chapterDurationMs)
                    .build()
            )
        }
        if (foreground || b != null) notifyNow()
        listener?.invoke()
    }

    // ------------------------------------------------------------------
    // Oznámení (ovládání při zhasnutém nebo zamčeném displeji)

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val ch = NotificationChannel(CHANNEL, "Přehrávání", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    /** Klepnutí na oznámení: u souboru z „Otevřít v…“ jednoduchý přehrávač, jinak velký. */
    private fun openAppIntent(): PendingIntent {
        val single = book?.id?.let { Library.isSingle(it) } == true
        val target = if (single) QuickPlayerActivity::class.java else MainActivity::class.java
        return PendingIntent.getActivity(
            this, if (single) 1 else 0, Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun action(act: String, icon: Int, title: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, code, Intent(this, PlayerService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icon), title, pi).build()
    }

    private fun buildNotification(): Notification {
        val b = book
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        builder.setSmallIcon(R.drawable.ic_note)
            .setContentTitle(b?.title ?: "Poslech")
            .setContentText(if (b != null) "Kapitola ${chapter + 1} z ${b.chapters.size}" else "")
            .setContentIntent(openAppIntent())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .setShowWhen(false)
            .addAction(action(ACT_BACK, R.drawable.ic_back, "Zpět ${prefs.skipSec} s", 1))
            .addAction(
                if (isPlaying) action(ACT_PAUSE, R.drawable.ic_pause, "Pauza", 2)
                else action(ACT_PLAY, R.drawable.ic_play, "Hrát", 3)
            )
            .addAction(action(ACT_FWD, R.drawable.ic_fwd, "Vpřed ${prefs.skipSec} s", 4))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .setDeleteIntent(
                PendingIntent.getService(
                    this, 9, Intent(this, PlayerService::class.java).setAction(ACT_STOP),
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
        return builder.build()
    }

    private fun notifyNow() {
        try {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun goForeground() {
        val n = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, n)
            }
            foreground = true
        } catch (_: Exception) {
            notifyNow()
        }
    }

    /** Při pauze už služba nemusí být „v popředí“; oznámení s tlačítkem Hrát zůstane. */
    private fun leaveForeground() {
        if (!foreground) return
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH)
        else @Suppress("DEPRECATION") stopForeground(false)
        foreground = false
        notifyNow()
    }

    companion object {
        const val CHANNEL = "prehravani"
        const val NOTIF_ID = 7

        const val ACT_OPEN = "cz.poslech.OPEN"
        const val ACT_TOGGLE = "cz.poslech.TOGGLE"
        const val ACT_PLAY = "cz.poslech.PLAY"
        const val ACT_PAUSE = "cz.poslech.PAUSE"
        const val ACT_FWD = "cz.poslech.FWD"
        const val ACT_BACK = "cz.poslech.BACK"
        const val ACT_NEXT = "cz.poslech.NEXT"
        const val ACT_PREV = "cz.poslech.PREV"
        const val ACT_SLEEP = "cz.poslech.SLEEP"
        const val ACT_STOP = "cz.poslech.STOP"
        const val EXTRA_BOOK = "book"
        const val EXTRA_MINUTES = "minutes"

        @Volatile var instance: PlayerService? = null
            private set

        /** Obrazovka se sem přihlásí, aby věděla o změnách. */
        var listener: (() -> Unit)? = null

        fun send(context: Context, action: String, extras: Intent.() -> Unit = {}) {
            val i = Intent(context, PlayerService::class.java).setAction(action).apply(extras)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
    }
}
