package com.dashlive.app

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import com.dashlive.app.adas.AdasConfig
import com.dashlive.app.adas.FcwLevel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.shadows.ShadowToneGenerator
import java.time.Duration
import java.util.Locale

/** Quando fala e quando bipa. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SoundsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val config get() = AdasConfig(app.getSharedPreferences("dashlive", Context.MODE_PRIVATE))
    private var missing = 0
    private lateinit var sounds: Sounds
    private val radar = Cue(Beep.RADAR, "Radar em 300 metros")

    @Before fun open() { ShadowToneGenerator.reset(); sounds = Sounds(app, config) { missing++ } }
    @After fun close() { sounds.close(); ShadowTextToSpeech.reset() }

    private fun tts() = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()!!)
    private fun installVoice(language: String = "pt-BR") = Locale.forLanguageTag(language).let {
        ShadowTextToSpeech.addLanguageAvailability(it)
        ShadowTextToSpeech.addVoice(Voice("voz-$language", it, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, emptySet()))
    }
    /** O Android avisa que a voz abriu. */
    private fun ready(status: Int = TextToSpeech.SUCCESS) = tts().onInitListener.onInit(status)
    /** Bipes tocados desde a última chamada (tocam numa thread própria; o segundo do radar vem 220 ms depois). */
    private fun beeps(): Int {
        Thread.sleep(150)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        Thread.sleep(150)
        return ShadowToneGenerator.getPlayedTones().size.also { ShadowToneGenerator.reset() }
    }

    @Test fun semVozLigadaSoBipa() {
        sounds.prepare()
        assertNull("nem abre a voz", ShadowTextToSpeech.getLastTextToSpeechInstance())
        sounds.play(radar)
        assertEquals("radar são dois bipes", 2, beeps())
    }

    @Test fun comVozFalaNoLugarDoBipe() {
        installVoice(); config.voice = true
        sounds.prepare(); ready()
        sounds.play(radar)
        assertEquals(listOf("Radar em 300 metros"), tts().spokenTextList.toList())
        assertEquals("voz-pt-BR", tts().currentVoice.name)
        assertEquals(0, beeps())
        sounds.play(Cue(Beep.LIMIT, null))
        assertEquals("sem frase, bipe", 1, beeps())
    }

    @Test fun enquantoAVozAbreBipa() {
        installVoice(); config.voice = true
        sounds.prepare()
        sounds.play(radar)
        assertEquals("nenhum aviso se perde", 2, beeps())
        assertTrue(tts().spokenTextList.isEmpty())
    }

    @Test fun semVozEmPortuguesAvisaUmaVezEBipa() {
        installVoice("en-US"); config.voice = true
        sounds.prepare(); ready()
        sounds.prepare(); sounds.prepare() // voltou para o app outras vezes
        assertEquals(1, missing)
        sounds.play(radar)
        assertEquals(2, beeps())
    }

    @Test fun colisaoCalaAVozEEhSempreBipe() {
        installVoice(); config.voice = true
        sounds.prepare(); ready()
        sounds.play(radar)
        sounds.collision(FcwLevel.CRITICAL)
        assertTrue("a frase tem de parar", tts().isStopped)
        assertTrue(beeps() > 0)
        assertNotNull("a música volta ao volume dela", shadowOf(audio).lastAbandonedAudioFocusRequest)
    }

    @Test fun noSilenciosoNaoFalaNemBipa() {
        installVoice(); config.voice = true
        sounds.prepare(); ready()
        audio.ringerMode = AudioManager.RINGER_MODE_SILENT
        sounds.play(radar)
        assertTrue(tts().spokenTextList.isEmpty())
        assertEquals(0, beeps())
    }

    @Test fun desligarNosAjustesFechaAVoz() {
        installVoice(); config.voice = true
        sounds.prepare(); ready()
        val open = tts()
        config.voice = false
        sounds.prepare()
        assertTrue(open.isShutdown)
        sounds.play(radar)
        assertEquals(2, beeps())
    }

    @Test fun exemploFalaAssimQueAVozAbre() {
        installVoice()
        sounds.example(spoken = true, volume = 60)
        assertTrue(tts().spokenTextList.isEmpty())
        ready()
        assertEquals(listOf("Radar em 300 metros, limite 60"), tts().spokenTextList.toList())
        sounds.example(spoken = false, volume = 60)
        assertEquals(2, beeps())
    }
}
