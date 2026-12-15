package dev.arcdesk.core.ssh

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One SSH connection per host, kept up (execution plan 4.3, index R§12): terminal sessions, VNC
 * tunnels and the `arcdesk host` API all use [connection]. When the connection drops, it reconnects
 * after a [Backoff] delay until it succeeds or [close] is called. A permanent failure (a changed or
 * declined host key, a refused login) stops it: retrying cannot help, and a changed key must not be
 * retried silently.
 *
 * Channels do not survive a reconnect: the server ends the shells and tunnels of a lost connection.
 * Their owners watch [State] and open new ones on the next [State.Connected].
 */
class SshHost(
    val name: String,
    private val newConnection: () -> SshConnection,
    private val backoff: Backoff = Backoff(),
) : AutoCloseable {
    sealed interface State {
        data object Idle : State
        data class Connecting(val attempt: Int) : State
        data class Connected(val connection: SshConnection) : State
        /** Waiting [delayMs] before attempt [attempt], after [cause]. */
        data class Waiting(val attempt: Int, val delayMs: Long, val cause: Throwable) : State
        data class Failed(val cause: SshException) : State
        data object Closed : State
    }

    private val lock = Object()
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()
    @Volatile private var closed = false
    private var worker: Thread? = null

    @Volatile var state: State = State.Idle
        private set

    /** Called on the host's own thread for every change, in order. */
    fun addListener(listener: (State) -> Unit) { listeners += listener }

    private fun set(s: State) {
        synchronized(lock) { if (state is State.Closed) return; state = s; lock.notifyAll() }
        listeners.forEach { runCatching { it(s) } }
    }

    /** Starts connecting in the background, and keeps reconnecting, until [close]. Does nothing if already running. */
    fun start() {
        synchronized(lock) {
            if (closed || worker?.isAlive == true || state is State.Failed) return
            worker = thread(isDaemon = true, name = "ssh-$name") { run() }
        }
    }

    /** The live connection, waiting up to [timeoutMs] for one. Throws the permanent failure if there was one. */
    fun connection(timeoutMs: Long = 30_000): SshConnection {
        start()
        val end = System.nanoTime() + timeoutMs * 1_000_000
        synchronized(lock) {
            while (true) {
                when (val s = state) {
                    is State.Connected -> if (s.connection.isConnected) return s.connection
                    is State.Failed -> throw s.cause
                    State.Closed -> throw SshException("$name: closed")
                    else -> {}
                }
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) throw SshException("$name: no connection after $timeoutMs ms (${state})")
                lock.wait(minOf(left, 500))
            }
        }
    }

    private fun run() {
        while (!closed) {
            set(State.Connecting(backoff.attempt + 1))
            val c = newConnection()
            val cause: Throwable = try {
                val dropped = CountDownLatch(1)
                c.onDisconnect { dropped.countDown() }
                c.connect()
                backoff.reset()
                set(State.Connected(c))
                // until it drops; isConnected is checked too in case the drop came before the listener
                while (!closed && c.isConnected) dropped.await(1, TimeUnit.SECONDS)
                c.close()
                if (closed) return
                SshException("$name: connection lost")
            } catch (e: SshException) {
                c.close()
                if (e.permanent) { set(State.Failed(e)); return }
                e
            } catch (e: InterruptedException) {
                c.close(); return
            } catch (e: Exception) {
                c.close(); e
            }
            val delay = backoff.next()
            set(State.Waiting(backoff.attempt + 1, delay, cause))
            try { Thread.sleep(delay) } catch (_: InterruptedException) { return }
        }
    }

    override fun close() {
        val w: Thread?
        val s: State
        synchronized(lock) { closed = true; w = worker; s = state }
        (s as? State.Connected)?.connection?.close()
        w?.interrupt()
        synchronized(lock) { state = State.Closed; lock.notifyAll() }
        listeners.forEach { runCatching { it(State.Closed) } }
    }
}
