package tv.own.owntv.features.doorbell

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** A short "ding-dong", made here rather than shipped as a file. The programme's own sound plays on. */
internal object DoorbellChime {
    private const val RATE = 44_100
    private const val DING_HZ = 659.26
    private const val DONG_HZ = 523.25
    private const val DONG_AT_SECONDS = 0.45
    private const val SECONDS = 1.6
    private const val LOUDNESS = 0.35

    fun play() {
        thread(name = "doorbell-chime") {
            runCatching {
                val sound = samples()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(sound.size * 2)
                    .build()
                try {
                    track.write(sound, 0, sound.size)
                    track.play()
                    Thread.sleep((SECONDS * 1000).toLong() + 200)
                } finally {
                    track.release()
                }
            }
        }
    }

    private fun samples(): ShortArray = ShortArray((RATE * SECONDS).toInt()) { i ->
        val t = i.toDouble() / RATE
        val value = note(DING_HZ, t) + if (t >= DONG_AT_SECONDS) note(DONG_HZ, t - DONG_AT_SECONDS) else 0.0
        (value * LOUDNESS * Short.MAX_VALUE).toInt().coerceIn(-Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    /** A struck bell: an octave on top, a 5 ms start so it does not click, and a steady fade. */
    private fun note(hz: Double, t: Double): Double =
        (sin(2 * PI * hz * t) + 0.3 * sin(4 * PI * hz * t)) * exp(-3.5 * t) * (t / 0.005).coerceAtMost(1.0)
}
