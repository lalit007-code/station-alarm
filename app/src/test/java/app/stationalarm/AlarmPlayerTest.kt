package app.stationalarm

import android.media.MediaPlayer
import android.net.Uri
import android.os.Looper
import android.os.Vibrator
import android.provider.Settings
import app.stationalarm.alarm.AlarmPlayer
import app.stationalarm.trip.TripStore
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/** Checks that some sound always plays, also when a ringtone does not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmPlayerTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = TripStore(app)
    private val player = AlarmPlayer(app, store)
    private val vibrator = app.getSystemService(Vibrator::class.java)
    private val opened = mutableListOf<MediaPlayer>()

    init {
        ShadowMediaPlayer.setCreateListener { mediaPlayer, _ -> opened += mediaPlayer }
    }

    @After
    fun tearDown() = player.stop()

    private fun letPass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun thisSoundWorks(sound: Uri, secondsToOpen: Int = 0) = ShadowMediaPlayer.addMediaInfo(
        DataSource.toDataSource(app, sound),
        ShadowMediaPlayer.MediaInfo(60_000, secondsToOpen * 1000),
    )

    @Test
    fun `plays the phone's ringtone in a loop, with vibration`() {
        thisSoundWorks(Settings.System.DEFAULT_RINGTONE_URI)
        player.start()
        letPass(seconds = 1)
        assertEquals(1, opened.size)
        assertTrue(opened[0].isPlaying)
        assertTrue(opened[0].isLooping)
        assertTrue(shadowOf(vibrator).isVibrating)

        letPass(seconds = 300)
        assertEquals("the same ringtone is still playing", 1, opened.size)
        assertTrue(player.isPlaying)

        player.stop()
        assertFalse(player.isPlaying)
        letPass(seconds = 10)
        assertFalse("stays off", player.isPlaying)
        assertFalse(shadowOf(vibrator).isVibrating)
    }

    @Test
    fun `plays the chosen ringtone first`() {
        val chosen = Uri.parse("content://media/external/audio/media/7")
        store.ringtone = chosen
        thisSoundWorks(chosen)
        player.start()
        letPass(seconds = 1)
        assertTrue(opened.single().isPlaying)
    }

    @Test
    fun `plays the phone's ringtone when the chosen one is gone`() {
        store.ringtone = Uri.parse("content://media/external/audio/media/7")
        thisSoundWorks(Settings.System.DEFAULT_RINGTONE_URI)
        player.start()
        letPass(seconds = 1)
        assertEquals(2, opened.size)
        assertTrue(opened[1].isPlaying)
    }

    @Test
    fun `plays its own tone when no ringtone opens`() {
        player.start()
        letPass(seconds = 1)
        assertFalse(opened.any { it.isPlaying })
        assertTrue(player.isPlaying)
        letPass(seconds = 60)
        assertTrue(player.isPlaying)
    }

    @Test
    fun `does not wait for a ringtone that takes too long`() {
        thisSoundWorks(Settings.System.DEFAULT_RINGTONE_URI, secondsToOpen = 100)
        player.start()
        letPass(seconds = 2)
        assertFalse(player.isPlaying)
        letPass(seconds = 2)
        assertTrue(player.isPlaying)
    }

    @Test
    fun `starts another sound when the ringtone breaks off`() {
        thisSoundWorks(Settings.System.DEFAULT_RINGTONE_URI)
        player.start()
        letPass(seconds = 10)
        shadowOf(opened[0]).invokeErrorListener(MediaPlayer.MEDIA_ERROR_SERVER_DIED, 0)
        letPass(seconds = 1)
        assertTrue(player.isPlaying)
    }
}
