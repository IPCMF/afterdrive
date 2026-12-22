package app.afterdrive.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * One "ding-DONG" (about 1.5 s) on the alarm channel. The alarm volume is briefly set to
 * half so it cuts through road noise, then put back exactly where it was.
 */
object Chime {
    private const val RATE = 44100
    @Volatile private var playing = false

    /**
     * Same bell, different keys, so each is recognisable without looking:
     *  COLD – the original ding-DONG (E6 → B5), loudest.
     *  DOOR – two quick rising notes in A (A5 → E6), softer.
     *  BOOT – three quick falling notes in F (C6 → A5 → F5), softer.
     */
    enum class Sound(val notes: List<Pair<Double, Double>>, val length: Double, val decay: Double, val volume: Double) {
        COLD(listOf(1318.5 to 0.0, 987.8 to 0.35), 1.5, 3.2, 0.5),
        DOOR(listOf(880.0 to 0.0, 1318.5 to 0.16), 0.75, 6.0, 0.35),
        BOOT(listOf(1046.5 to 0.0, 880.0 to 0.14, 698.5 to 0.28), 0.9, 6.0, 0.35),
    }

    fun play(ctx: Context, sound: Sound = Sound.COLD) {
        if (playing) return
        playing = true
        thread(name = "chime") {
            val am = ctx.getSystemService(AudioManager::class.java)
            val stream = AudioManager.STREAM_ALARM
            val oldVol = try { am.getStreamVolume(stream) } catch (_: Exception) { -1 }
            try {
                // About half volume: clearly audible over road noise without being painful.
                try { am.setStreamVolume(stream, (am.getStreamMaxVolume(stream) * sound.volume).toInt().coerceAtLeast(1), 0) } catch (_: Exception) {}
                val pcm = synth(sound)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(pcm.size * 1000L / RATE + 150)
                track.release()
            } catch (_: Exception) {
            } finally {
                if (oldVol >= 0) Handler(Looper.getMainLooper()).post {
                    try { am.setStreamVolume(stream, oldVol, 0) } catch (_: Exception) {}
                }
                playing = false
            }
        }
    }

    /** Two bell-like strikes (high then low) with harmonics, at full scale. */
    private fun synth(sound: Sound): ShortArray {
        val strikes = sound.notes
        val len = (RATE * sound.length).toInt()
        val out = DoubleArray(len)
        for ((f, start) in strikes) {
            val s0 = (start * RATE).toInt()
            for (i in s0 until len) {
                val t = (i - s0).toDouble() / RATE
                val env = exp(-t * sound.decay) * (if (t < 0.005) t / 0.005 else 1.0)
                out[i] += env * (sin(2 * PI * f * t) + 0.5 * sin(2 * PI * f * 2.0 * t) + 0.25 * sin(2 * PI * f * 3.01 * t))
            }
        }
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-9)
        return ShortArray(len) { (out[it] / peak * 32000).toInt().toShort() }
    }
}
