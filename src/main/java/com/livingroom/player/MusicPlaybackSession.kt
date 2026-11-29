package com.livingroom.player

import java.lang.ref.WeakReference

internal object MusicPlaybackSession {
    data class State(val track: LibraryItem, val time: Long, val duration: Long, val playing: Boolean, val lyric: String?)

    private var owner = WeakReference<PlaybackActivity>(null)
    private val listeners = linkedSetOf<(State?) -> Unit>()
    var state: State? = null
        private set
    val player get() = owner.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    fun attach(activity: PlaybackActivity) {
        if (player !== activity) player?.closeMusic()
        owner = WeakReference(activity)
    }

    fun publish(activity: PlaybackActivity, update: State) {
        if (player !== activity || update == state) return
        state = update
        listeners.toList().forEach { it(update) }
    }

    fun detach(activity: PlaybackActivity) {
        if (owner.get() !== activity) return
        owner.clear()
        state = null
        listeners.toList().forEach { it(null) }
    }

    fun observe(listener: (State?) -> Unit) { listeners += listener }

    fun remove(listener: (State?) -> Unit) { listeners -= listener }
}
