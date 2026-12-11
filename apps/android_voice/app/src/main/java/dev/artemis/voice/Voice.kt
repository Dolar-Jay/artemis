package dev.artemis.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VoiceState(val listening: Boolean = false, val status: String = "Push to talk. Audio stays with the on-device recognizer.")

/** No fallback to createSpeechRecognizer(): that path may use a network service. */
class OfflineVoice(private val context: Context) {
    private val mutable = MutableStateFlow(VoiceState())
    val state = mutable.asStateFlow()
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        cancel()
        mutable.value = VoiceState(status = "Listening timed out. Try again or type the instruction.")
    }

    fun start(onResult: (String) -> Unit) {
        cancel()
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            mutable.value = VoiceState(status = "No on-device recognizer is installed. Use typed commands or install a supported offline language service.")
            return
        }
        try {
            val speech = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = speech
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    mutable.value = VoiceState(true, "Listening on device…")
                }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    mutable.value = VoiceState(true, "Recognizing on device…")
                }
                override fun onError(error: Int) {
                    handler.removeCallbacks(timeout)
                    mutable.value = VoiceState(status = "On-device recognition error $error. Check the installed language model or type instead.")
                }
                override fun onResults(results: Bundle?) {
                    handler.removeCallbacks(timeout)
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    mutable.value = VoiceState(status = if (text.isNullOrBlank()) "No speech recognized." else "Transcript ready. Review it, then run.")
                    if (!text.isNullOrBlank()) onResult(text.take(1000))
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            mutable.value = VoiceState(true, "Starting on-device recognition…")
            speech.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            })
            handler.postDelayed(timeout, 20_000)
        } catch (_: Exception) {
            cancel()
            mutable.value = VoiceState(status = "On-device recognition is unavailable. Use typed commands.")
        }
    }

    fun cancel() {
        handler.removeCallbacks(timeout)
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        mutable.value = mutable.value.copy(listening = false)
    }

    fun close() = cancel()
}

data class SpeakerState(val ready: Boolean = false, val status: String = "Checking installed offline voices…")

class OfflineSpeaker(context: Context) {
    private val mutable = MutableStateFlow(SpeakerState())
    val state = mutable.asStateFlow()
    private var engine: TextToSpeech? = null
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false

    init {
        engine = TextToSpeech(context.applicationContext) { status ->
            // Defer until the constructor has assigned engine, even for a fast callback.
            handler.post {
                if (!closed) configure(status)
            }
        }
    }

    private fun configure(status: Int) {
        val tts = engine ?: return
        if (status != TextToSpeech.SUCCESS) {
            mutable.value = SpeakerState(status = "Text-to-speech is unavailable.")
            return
        }
        val language = Locale.getDefault().language
        val voice = tts.voices.orEmpty().firstOrNull {
            !it.isNetworkConnectionRequired && it.locale.language == language &&
                !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        }
        if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) {
            mutable.value = SpeakerState(status = "Install an offline TTS voice for your device language to hear results.")
        } else {
            mutable.value = SpeakerState(true, "Offline voice ready: ${voice.locale.displayName}.")
        }
    }

    fun speak(text: String) {
        if (mutable.value.ready && !closed) {
            engine?.speak(text.take(1500), TextToSpeech.QUEUE_FLUSH, null, "artemis-result")
        }
    }

    fun stop() { engine?.stop() }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        engine?.stop()
        engine?.shutdown()
        engine = null
    }
}
