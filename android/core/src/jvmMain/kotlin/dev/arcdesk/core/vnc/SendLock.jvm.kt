package dev.arcdesk.core.vnc

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

actual class SendLock actual constructor() {
    private val lock = ReentrantLock()
    actual fun <T> locked(block: () -> T): T = lock.withLock(block)
}
