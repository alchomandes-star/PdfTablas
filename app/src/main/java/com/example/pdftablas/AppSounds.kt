package com.example.pdftablas

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Sonidos cortos y suaves generados por la app (no necesitan archivos de audio). */
class AppSounds {
    /** Cada tono es (frecuencia en Hz, duración en milisegundos). */
    enum class Sound(val tones: List<Pair<Double, Int>>) {
        ON(listOf(880.0 to 70)),
        OFF(listOf(520.0 to 70)),
        MARK(listOf(660.0 to 45, 990.0 to 60)),
        SUM(listOf(1175.0 to 45)),
        TAP(listOf(700.0 to 45)),
        ERROR(listOf(330.0 to 90, 262.0 to 120)),
    }

    var enabled = true
    private val tracks = mutableMapOf<Sound, AudioTrack>()

    fun play(sound: Sound) {
        if (!enabled) return
        // Si el dispositivo no puede reproducir el sonido, la app sigue funcionando igual.
        runCatching {
            val track = tracks.getOrPut(sound) { createTrack(sound) }
            track.stop()
            track.reloadStaticData()
            track.play()
        }
    }

    fun release() {
        tracks.values.forEach { it.release() }
        tracks.clear()
    }

    private fun createTrack(sound: Sound): AudioTrack {
        val samples = samples(sound)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        track.write(samples, 0, samples.size)
        return track
    }

    private fun samples(sound: Sound): ShortArray {
        val result = mutableListOf<Short>()
        for ((frequency, millis) in sound.tones) {
            val count = SAMPLE_RATE * millis / 1000
            val attack = SAMPLE_RATE / 200 // 5 ms para que no suene un chasquido
            for (i in 0 until count) {
                val fadeIn = minOf(1.0, i.toDouble() / attack)
                val fadeOut = exp(-4.0 * i / count) * minOf(1.0, (count - i).toDouble() / attack)
                val value = sin(2 * PI * frequency * i / SAMPLE_RATE) * fadeIn * fadeOut * VOLUME
                result.add((value * Short.MAX_VALUE).toInt().toShort())
            }
        }
        // Un poco de silencio al final: algunos equipos cortan los sonidos muy cortos.
        repeat(SAMPLE_RATE / 20) { result.add(0) }
        return result.toShortArray()
    }

    private companion object {
        const val SAMPLE_RATE = 44100
        const val VOLUME = 0.3
    }
}
