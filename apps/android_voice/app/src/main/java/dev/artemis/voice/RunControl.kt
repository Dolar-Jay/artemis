package dev.artemis.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Cooperative boundaries are shared by the engine and native action bursts. No side-effect replay. */
class RunControl {
    private var pause: CompletableDeferred<Unit>? = null
    private val guidance = ArrayDeque<String>()
    var revision: Long = 0
        private set
    var boundaryVersion: Long = 0
        private set
    val paused: Boolean get() = pause != null

    fun pause() { if (pause == null) { boundaryVersion++; pause = CompletableDeferred() } }
    fun resume() { pause?.complete(Unit); pause = null }
    fun guide(text: String) {
        require(text.isNotBlank() && text.length <= 1000) { "Guidance must contain 1–1000 characters." }
        require(guidance.size < 20) { "Too much pending guidance. Wait for the task to read it." }
        guidance.addLast(text.trim())
        revision++
    }
    fun drainGuidance(): List<String> = buildList { while (guidance.isNotEmpty()) add(guidance.removeFirst()) }
    suspend fun checkpoint() {
        currentCoroutineContext().ensureActive()
        while (true) { val gate = pause ?: break; gate.await() }
        currentCoroutineContext().ensureActive()
    }
}
