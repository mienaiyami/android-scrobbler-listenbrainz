package io.github.mienaiyami.listenbrainz

import java.util.concurrent.CopyOnWriteArrayList

/**
 * In-process snapshot the screen reads.
 * The service publishes it; the activity does not own the clock.
 */
object ScrobbleLive {
    @Volatile
    var snapshot: LiveSnapshot = LiveSnapshot()
        private set

    private val listeners = CopyOnWriteArrayList<(LiveSnapshot) -> Unit>()

    /** Replaces the snapshot and notifies current listeners. */
    fun update(next: LiveSnapshot) {
        snapshot = next
        listeners.forEach { listener -> listener(next) }
    }

    /** Registers [listener] and delivers the current snapshot immediately. */
    fun add(listener: (LiveSnapshot) -> Unit) {
        listeners.add(listener)
        listener(snapshot)
    }

    fun remove(listener: (LiveSnapshot) -> Unit) {
        listeners.remove(listener)
    }
}
