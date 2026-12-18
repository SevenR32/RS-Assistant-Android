package com.rsassistant.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.Executors

class OfflineTtsManager(private val context: Context) {

    private companion object {
        const val TAG = "OfflineTtsManager"
        const val MODEL_DIR = "tts-model"
        const val MODEL_FILE = "$MODEL_DIR/en_US-lessac-medium.onnx"
        const val TOKENS_FILE = "$MODEL_DIR/tokens.txt"
        const val DATA_DIR = "$MODEL_DIR/espeak-ng-data"
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val audioLock = Any()

    @Volatile
    private var tts: OfflineTts? = null

    @Volatile
    var isReady: Boolean = false
        private set

    private var audioTrack: AudioTrack? = null

    fun init() {
        executor.execute {
            try {
                val config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = MODEL_FILE,
                            tokens = TOKENS_FILE,
                            dataDir = DATA_DIR
                        ),
                        numThreads = 2,
                        debug = false
                    )
                )
                tts = OfflineTts(assetManager = context.assets, config = config)
                isReady = true
                Log.d(TAG, "Offline Piper TTS initialized successfully.")
            } catch (e: Exception) {
                isReady = false
                Log.e(TAG, "Failed to initialize Offline Piper TTS: ${e.message}", e)
            }
        }
    }

    fun speak(
        text: String,
        speed: Float = 1.0f,
        onError: (() -> Unit)? = null
    ): Boolean {
        val cleanText = text.trim()
        if (cleanText.isEmpty() || !isReady) return false

        val safeSpeed = speed.coerceIn(0.5f, 2.0f)
        executor.execute {
            val engine = tts
            if (engine == null) {
                onError?.invoke()
                return@execute
            }
            try {
                val audio = engine.generate(text = cleanText, sid = 0, speed = safeSpeed)
                if (audio.samples.isNotEmpty() && audio.sampleRate > 0) {
                    val played = playAudio(audio.samples, audio.sampleRate)
                    if (!played) onError?.invoke()
                } else {
                    Log.e(TAG, "Generated audio was empty.")
                    onError?.invoke()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error generating speech: ${e.message}", e)
                onError?.invoke()
            }
        }
        return true
    }

    fun stop() {
        synchronized(audioLock) {
            releaseAudioTrackLocked()
        }
    }

    private fun playAudio(samples: FloatArray, sampleRate: Int): Boolean {
        val pcm = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        }
        val minBufferSize = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(minBufferSize, pcm.size * 2)
        if (bufferSize <= 0) return false

        synchronized(audioLock) {
            releaseAudioTrackLocked()
            return try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                track.play()
                val written = track.write(pcm, 0, pcm.size)
                audioTrack = track
                written > 0
            } catch (e: Exception) {
                Log.e(TAG, "AudioTrack playback failed: ${e.message}", e)
                false
            }
        }
    }

    private fun releaseAudioTrackLocked() {
        audioTrack?.let { track ->
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
            } catch (_: IllegalStateException) {
            } finally {
                track.release()
            }
        }
        audioTrack = null
    }

    fun release() {
        isReady = false
        stop()
        executor.execute {
            tts?.release()
            tts = null
        }
        executor.shutdown()
    }
}
