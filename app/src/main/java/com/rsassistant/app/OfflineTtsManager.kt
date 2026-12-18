package com.rsassistant.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.Executors

class OfflineTtsManager(private val context: Context) {

    private var tts: OfflineTts? = null
    private val executor = Executors.newSingleThreadExecutor()
    private var audioTrack: AudioTrack? = null
    @Volatile var isReady: Boolean = false
        private set

    fun init() {
        executor.execute {
            try {
                val modelDir = "tts-model"
                val config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = "$modelDir/en_US-lessac-medium.onnx",
                            tokens = "$modelDir/tokens.txt",
                            dataDir = "$modelDir/espeak-ng-data"
                        ),
                        numThreads = 2,
                        debug = false
                    )
                )
                tts = OfflineTts(assetManager = context.assets, config = config)
                isReady = true
            } catch (e: Exception) {
                e.printStackTrace()
                isReady = false
            }
        }
    }

    fun speak(text: String, speed: Float = 1.0f): Boolean {
        if (text.isBlank() || !isReady) return false
        executor.execute {
            val engine = tts ?: return@execute
            try {
                val audio = engine.generate(text = text, sid = 0, speed = speed)
                playAudio(audio.samples, audio.sampleRate)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        return true
    }

    private fun playAudio(samples: FloatArray, sampleRate: Int) {
        audioTrack?.stop()
        audioTrack?.release()

        val pcm = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        }

        val bufferSize = pcm.size * 2
        if (bufferSize <= 0) return

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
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
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
            .apply {
                write(pcm, 0, pcm.size)
                play()
            }
    }

    fun release() {
        audioTrack?.stop()
        audioTrack?.release()
        executor.shutdown()
        tts?.release()
    }
}
