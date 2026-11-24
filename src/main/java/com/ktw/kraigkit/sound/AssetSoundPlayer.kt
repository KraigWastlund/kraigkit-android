package com.ktw.kraigkit.sound

import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import java.io.IOException

/**
 * [SoundEngine] on the platform [SoundPool]: every sound is decoded into memory up front (from
 * `assets/<directory>/<name>.wav`), so playing one does no file I/O and many can overlap. All
 * SoundPool work runs on a private audio thread, so the game loop never waits on audio (the iOS
 * apps' private serial queue).
 *
 * Audio attributes are game sonification on the media stream with no audio focus request, the
 * Android counterpart of iOS's `.ambient` session: the media volume controls it and the player's
 * own music keeps playing underneath.
 *
 * A missing or unreadable file is reported through [onLog] and simply never plays; nothing is
 * synthesized in its place.
 */
class AssetSoundPlayer(
    private val assets: AssetManager,
    private val directory: String,
    names: List<String>,
    /** Shared voices plus one per exclusive channel. */
    private val maxStreams: Int = 11,
    /** Log sink: (isProblem, message). Missing files and the load summary come through here. */
    private val onLog: (isProblem: Boolean, message: String) -> Unit = { _, _ -> },
) : SoundEngine {
    private val catalog = SoundCatalog(names)
    private val thread = HandlerThread("kraigkit-sound", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val handler = Handler(thread.looper)

    private lateinit var pool: SoundPool
    private val sampleIds = mutableMapOf<String, Int>()
    private val namesBySample = mutableMapOf<Int, String>()
    private val exclusiveStreams = mutableMapOf<String, Int>()
    private var pendingLoads = 0

    /** Names asked for that are missing or unreadable (filled in as loading finishes). */
    val missingNames: List<String> get() = catalog.missingNames

    init {
        handler.post { load() }
    }

    private fun load() {
        pool = SoundPool.Builder()
            .setMaxStreams(maxStreams)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            val name = namesBySample[sampleId] ?: return@setOnLoadCompleteListener
            if (status == 0) {
                catalog.markLoaded(name)
            } else {
                catalog.markMissing(name)
                onLog(true, "sound $name unreadable (status $status)")
            }
            pendingLoads -= 1
            if (pendingLoads == 0) onLog(catalog.missingNames.isNotEmpty(), catalog.summary())
        }
        for (name in catalog.requested) {
            val path = SoundCatalog.assetPath(directory, name)
            try {
                assets.openFd(path).use { fd ->
                    val id = pool.load(fd, 1)
                    sampleIds[name] = id
                    namesBySample[id] = name
                    pendingLoads += 1
                }
            } catch (e: IOException) {
                catalog.markMissing(name)
                onLog(true, "sound $path missing (${e.javaClass.simpleName})")
            }
        }
        if (pendingLoads == 0) onLog(true, catalog.summary())
    }

    override fun play(name: String, volume: Float, rate: Float, priority: Int) {
        handler.post {
            val id = loadedSample(name) ?: return@post
            pool.play(id, volume, volume, priority, 0, rate.coerceIn(0.5f, 2f))
        }
    }

    override fun playExclusive(channel: String, name: String, volume: Float) {
        handler.post {
            exclusiveStreams.remove(channel)?.let { pool.stop(it) }
            val id = loadedSample(name) ?: return@post
            val stream = pool.play(id, volume, volume, exclusivePriority, 0, 1f)
            if (stream != 0) exclusiveStreams[channel] = stream
        }
    }

    override fun stopExclusive(channel: String) {
        handler.post { exclusiveStreams.remove(channel)?.let { pool.stop(it) } }
    }

    /** Pauses every playing sound (the app went to the background). */
    fun pauseAll() {
        handler.post { if (::pool.isInitialized) pool.autoPause() }
    }

    /** Resumes what [pauseAll] paused. */
    fun resumeAll() {
        handler.post { if (::pool.isInitialized) pool.autoResume() }
    }

    private fun loadedSample(name: String): Int? =
        if (::pool.isInitialized && catalog.isLoaded(name)) sampleIds[name] else null

    private companion object {
        /** Above the shared pool's, so a preview is never the voice a game sound takes over. */
        const val exclusivePriority = 10
    }
}
