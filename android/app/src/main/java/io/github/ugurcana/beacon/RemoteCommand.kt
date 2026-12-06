package io.github.ugurcana.beacon

enum class RemoteAction(val wire: String) {
    Play("play"),
    Pause("pause"),
    Toggle("toggle"),
    Next("next"),
    Previous("previous"),
    Seek("seek"),

    /** The notification's heart: favorites the playing song. */
    Favorite("favorite"),
}

data class RemoteCommand(
    val action: RemoteAction,
    val positionSeconds: Double? = null,
)

/**
 * Media buttons belong to the web app, which owns the queue, radio groups
 * and the decision whether a live stream reconnects. A command is therefore
 * handed to JavaScript whenever the page is there to take it. With no page
 * (the activity was destroyed), the native player does the one thing that
 * must still work: pause, and the rest act on the player directly too,
 * rather than becoming buttons that do nothing.
 */
object RemoteCommandRouter {
    fun route(
        action: RemoteAction,
        positionSeconds: Double? = null,
        jsAvailable: Boolean,
        emit: (RemoteCommand) -> Unit,
        fallback: () -> Unit,
    ) {
        if (jsAvailable) emit(RemoteCommand(action, positionSeconds)) else fallback()
    }
}
