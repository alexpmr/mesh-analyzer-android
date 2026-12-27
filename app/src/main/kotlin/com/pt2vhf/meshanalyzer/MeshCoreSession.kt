package com.pt2vhf.meshanalyzer

import com.pt2vhf.meshanalyzer.core.CoreFrame
import com.pt2vhf.meshanalyzer.core.coreFrameOf
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString

private const val REPLY_TIMEOUT_MS = 10_000L

/** The radio got the command and said no. */
class CoreRefusedException(val code: Int) : IOException("The radio refused it: $code")

/**
 * One connection to a MeshCore radio, whatever it goes through. [write] hands over a frame, and whoever reads the
 * connection gives each frame that comes to [onFrame]. The radio takes one command at a time.
 */
class MeshCoreSession(private val write: suspend (ByteString) -> Unit) {
    private val turn = Mutex()
    private val ended = CompletableDeferred<Unit>()
    private val told = Channel<CoreFrame.Push>(Channel.UNLIMITED)

    @Volatile
    private var onReply: ((CoreFrame) -> Unit)? = null

    /** What the radio tells by itself, in the order it came. Closed when the connection ends. */
    val pushes: ReceiveChannel<CoreFrame.Push> get() = told

    fun onFrame(bytes: ByteString) {
        when (val frame = coreFrameOf(bytes)) {
            null -> Unit
            is CoreFrame.Push -> told.trySend(frame)
            else -> onReply?.invoke(frame)
        }
    }

    /** Makes everything that waits for the radio fail with [cause]. */
    fun close(cause: IOException) {
        ended.completeExceptionally(cause)
        told.close(cause)
    }

    /** Gives the radio a [command] that it does not answer. */
    suspend fun tell(command: ByteString) = turn.withLock { write(command) }

    /**
     * Gives the radio a [command], and each frame it answers with to [take] until that returns something. [take] runs before
     * anything that came later is looked at. A radio that does not answer has lost the thread, so that ends the connection,
     * unless this [isProbe].
     */
    suspend fun <T : Any> ask(command: ByteString, timeoutMs: Long = REPLY_TIMEOUT_MS, isProbe: Boolean = false, take: (CoreFrame) -> T?): T = turn.withLock {
        val answer = CompletableDeferred<T>()
        onReply = { frame -> if (frame is CoreFrame.Refused) answer.completeExceptionally(CoreRefusedException(frame.code)) else take(frame)?.let(answer::complete) }
        val watch = ended.invokeOnCompletion { cause -> answer.completeExceptionally(cause ?: IOException("Ended")) }
        try {
            withTimeoutOrNull(timeoutMs) {
                write(command)
                answer.await()
            } ?: throw IOException("The radio did not answer").also { if (!isProbe) close(it) }
        } finally {
            onReply = null
            watch.dispose()
        }
    }
}
