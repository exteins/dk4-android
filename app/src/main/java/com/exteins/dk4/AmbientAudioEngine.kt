package com.exteins.dk4

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Zero-asset procedural stereo Ambient Soundscape Engine for DH4PK Remaster:
 *  - OCEAN: Gentle rolling stereo ocean surf swells + soft sail breeze
 *  - PORT: Calm harbor water lap + occasional distant seagull calls
 *  - BATTLE: Low tense wind gusts & distant sea thunder/cannon rumble
 * Smoothly crossfades gain between scenes and adds 0 KB to APK size!
 */
class AmbientAudioEngine {

    companion object {
        const val SCENE_SILENT = 0
        const val SCENE_OCEAN = 1
        const val SCENE_PORT = 2
        const val SCENE_BATTLE = 3

        private const val SAMPLE_RATE = 22050
        private const val CHUNK_FRAMES = 1024
    }

    private val running = AtomicBoolean(false)
    @Volatile private var paused = false
    @Volatile private var enabled = true
    @Volatile private var targetScene = SCENE_SILENT
    @Volatile private var masterGain = 0.45f

    private var workerThread: Thread? = null

    fun setConfig(isEnabled: Boolean, volumePct: Int) {
        enabled = isEnabled
        masterGain = (volumePct / 100f).coerceIn(0f, 1f)
        if (isEnabled && !paused && !running.get()) {
            start()
        }
    }

    fun setScene(sceneName: String) {
        targetScene = when (sceneName) {
            "ocean" -> SCENE_OCEAN
            "port" -> SCENE_PORT
            "battle" -> SCENE_BATTLE
            else -> SCENE_SILENT
        }
    }

    fun setPaused(isPaused: Boolean) {
        paused = isPaused
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        workerThread = Thread({ runAudioLoop() }, "DK4AmbientAudio").apply {
            priority = Thread.MIN_PRIORITY + 2
            start()
        }
    }

    fun stop() {
        running.set(false)
        workerThread?.join(400)
        workerThread = null
    }

    private fun runAudioLoop() {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CHUNK_FRAMES * 4 * 2)

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_AMBIENT)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.AudioFormatBuilder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Exception) {
            running.set(false)
            return
        }

        val pcm = ShortArray(CHUNK_FRAMES * 2)
        val rng = Random(4049)

        // Stereo low-pass filter states for warm ocean/wind noise
        var lpL1 = 0.0; var lpR1 = 0.0
        var lpL2 = 0.0; var lpR2 = 0.0
        var sampleIdx = 0L

        // Smooth per-scene crossfade weights
        var wOcean = 0.0
        var wPort = 0.0
        var wBattle = 0.0

        // Distant seagull chirp state (port only)
        var gullTimer = SAMPLE_RATE * 5
        var gullPhase = 0.0
        var gullEnv = 0.0
        var gullSamplesLeft = 0
        var gullPan = 0.5

        try {
            track.play()
            while (running.get()) {
                if (paused || !enabled || masterGain <= 0.005f) {
                    if (wOcean < 0.005 && wPort < 0.005 && wBattle < 0.005) {
                        Thread.sleep(80)
                        continue
                    }
                }

                val activeTarget = if (paused || !enabled) SCENE_SILENT else targetScene
                val tOcean = if (activeTarget == SCENE_OCEAN) 1.0 else 0.0
                val tPort = if (activeTarget == SCENE_PORT) 1.0 else 0.0
                val tBattle = if (activeTarget == SCENE_BATTLE) 1.0 else 0.0
                val g = masterGain.toDouble()

                for (i in 0 until CHUNK_FRAMES) {
                    val fadeRate = 0.00018
                    wOcean += (tOcean - wOcean) * fadeRate
                    wPort += (tPort - wPort) * fadeRate
                    wBattle += (tBattle - wBattle) * fadeRate

                    val t = sampleIdx.toDouble() / SAMPLE_RATE.toDouble()
                    sampleIdx++

                    val nL = rng.nextDouble(-1.0, 1.0)
                    val nR = rng.nextDouble(-1.0, 1.0)

                    // Warm dual-pole low-pass filtered surf noise
                    lpL1 += 0.075 * (nL - lpL1)
                    lpR1 += 0.075 * (nR - lpR1)
                    lpL2 += 0.028 * (lpL1 - lpL2)
                    lpR2 += 0.028 * (lpR1 - lpR2)

                    var outL = 0.0
                    var outR = 0.0

                    // 1) Ocean waves (gentle rolling surf swells + breeze)
                    if (wOcean > 0.002) {
                        val swellL = 0.55 + 0.45 * sin(2.0 * PI * 0.14 * t)
                        val swellR = 0.55 + 0.45 * sin(2.0 * PI * 0.14 * t + 1.1)
                        val surfL = lpL2 * 1.45 * swellL + lpL1 * 0.25
                        val surfR = lpR2 * 1.45 * swellR + lpR1 * 0.25
                        outL += surfL * wOcean * 0.65
                        outR += surfR * wOcean * 0.65
                    }

                    // 2) Port ambiance (calm lap + occasional distant seagull)
                    if (wPort > 0.002) {
                        val lap = 0.65 + 0.35 * sin(2.0 * PI * 0.24 * t)
                        var pL = lpL2 * 0.55 * lap
                        var pR = lpR2 * 0.55 * lap

                        if (gullSamplesLeft > 0) {
                            val prog = 1.0 - (gullSamplesLeft.toDouble() / (SAMPLE_RATE * 0.42))
                            val freq = 1850.0 - 520.0 * prog + 90.0 * sin(prog * PI * 3.0)
                            gullPhase += 2.0 * PI * freq / SAMPLE_RATE
                            gullEnv = sin(prog * PI)
                            val gullSig = (sin(gullPhase) * 0.7 + sin(gullPhase * 2.0) * 0.2) * gullEnv * 0.065
                            pL += gullSig * (1.0 - gullPan * 0.6)
                            pR += gullSig * (0.4 + gullPan * 0.6)
                            gullSamplesLeft--
                        } else if (--gullTimer <= 0) {
                            gullSamplesLeft = (SAMPLE_RATE * 0.42).toInt()
                            gullPhase = 0.0
                            gullPan = rng.nextDouble(0.1, 0.9)
                            gullTimer = SAMPLE_RATE * rng.nextInt(7, 16)
                        }
                        outL += pL * wPort * 0.7
                        outR += pR * wPort * 0.7
                    }

                    // 3) Battle ambiance (dramatic wind gusts + low rumble)
                    if (wBattle > 0.002) {
                        val gust = 0.6 + 0.4 * sin(2.0 * PI * 0.31 * t)
                        val rumble = sin(2.0 * PI * 52.0 * t) * 0.14 * (0.5 + 0.5 * sin(2.0 * PI * 0.22 * t))
                        outL += (lpL1 * 0.85 * gust + rumble) * wBattle * 0.65
                        outR += (lpR1 * 0.85 * gust + rumble) * wBattle * 0.65
                    }

                    val sL = (outL * g * 28000.0).coerceIn(-32000.0, 32000.0).toInt().toShort()
                    val sR = (outR * g * 28000.0).coerceIn(-32000.0, 32000.0).toInt().toShort()
                    pcm[i * 2] = sL
                    pcm[i * 2 + 1] = sR
                }

                track.write(pcm, 0, pcm.size)
            }
        } catch (_: Exception) {
        } finally {
            try {
                track.stop()
                track.release()
            } catch (_: Exception) {}
        }
    }
}
