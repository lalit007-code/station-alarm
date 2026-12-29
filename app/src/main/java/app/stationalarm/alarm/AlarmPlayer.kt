package app.stationalarm.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import app.stationalarm.trip.TAG
import app.stationalarm.trip.TripStore
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays the alarm at full volume with vibration, until it is stopped. It plays as an alarm, so silent
 * mode does not matter. If the ringtone does not play, the app's own tone does.
 */
class AlarmPlayer(private val context: Context, private val store: TripStore) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val volume = AlarmVolume(context, store)
    private val handler = Handler(Looper.getMainLooper())
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AS_ALARM)
        .build()

    private var isActive = false
    private var soundsToTry = emptyList<Uri>()
    private var ringtone: MediaPlayer? = null
    private var tone: AudioTrack? = null

    val isPlaying: Boolean
        get() = ringtone?.isPlaying == true || tone?.playState == AudioTrack.PLAYSTATE_PLAYING

    /** Runs every 3 seconds, because sound and vibration can stop on their own: a broken file, screen off. */
    private val beat = object : Runnable {
        override fun run() {
            if (!isPlaying) playNext()
            vibrate()
            handler.postDelayed(this, BEAT_MS)
        }
    }

    fun start() {
        if (isActive) return
        isActive = true
        volume.raise()
        audio.requestAudioFocus(focus) // Pauses music.
        soundsToTry = listOfNotNull(store.ringtone, Settings.System.DEFAULT_RINGTONE_URI)
        beat.run()
    }

    fun stop() {
        if (!isActive) return
        isActive = false
        handler.removeCallbacks(beat)
        releasePlayers()
        vibrator.cancel()
        audio.abandonAudioFocusRequest(focus)
        volume.restore()
    }

    private fun playNext() {
        releasePlayers()
        val sound = soundsToTry.firstOrNull() ?: return playTone()
        soundsToTry = soundsToTry.drop(1)
        val player = MediaPlayer()
        ringtone = player
        try {
            player.setAudioAttributes(AS_ALARM)
            player.setDataSource(context, sound)
            player.isLooping = true
            player.setOnPreparedListener { it.start() }
            player.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "Sound $sound failed: $what $extra")
                playNext()
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Sound $sound could not be opened", e)
            playNext()
        }
    }

    /** The app's own tone. It is made here, so there is no file that could fail to open. */
    private fun playTone() {
        // Two short beeps and a pause. A low square wave is good at waking people.
        val count = TONE_RATE * 3 / 2
        val samples = ByteBuffer.allocate(count * Short.SIZE_BYTES).order(ByteOrder.nativeOrder())
        for (i in 0 until count) {
            val second = i.toDouble() / TONE_RATE
            val level = when {
                second in 0.45..0.6 || second > 1.05 -> 0
                sin(2 * PI * TONE_HZ * second) >= 0 -> TONE_LEVEL
                else -> -TONE_LEVEL
            }
            samples.putShort(level.toShort())
        }
        try {
            tone = AudioTrack.Builder()
                .setAudioAttributes(AS_ALARM)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(TONE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.capacity())
                .build()
                .apply {
                    write(samples.array(), 0, samples.capacity())
                    setLoopPoints(0, count, -1)
                    play()
                }
        } catch (e: RuntimeException) {
            Log.e(TAG, "The app's own tone failed", e) // The next beat tries again.
        }
    }

    private fun releasePlayers() {
        ringtone?.release()
        ringtone = null
        tone?.release()
        tone = null
    }

    /** One vibration as long as a beat. The phone ends it when the screen goes off, the next beat starts it again. */
    private fun vibrate() {
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 1000, 500, 1000, 500), -1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, AS_ALARM)
        }
    }

    private companion object {
        const val BEAT_MS = 3_000L
        const val TONE_RATE = 16_000
        const val TONE_HZ = 520
        const val TONE_LEVEL = 28_000

        val AS_ALARM: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}

/** Turns the alarm volume all the way up, and later back to what the user had. */
class AlarmVolume(context: Context, private val store: TripStore) {
    private val audio = context.getSystemService(AudioManager::class.java)

    fun raise() {
        // Already saved if the phone closed the app while the alarm was ringing.
        if (store.volumeBefore == null) store.volumeBefore = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        set(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
    }

    fun restore() {
        val before = store.volumeBefore ?: return
        set(before)
        store.volumeBefore = null
    }

    private fun set(level: Int) {
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, level, 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "Do Not Disturb does not allow a volume change", e)
        }
    }
}
