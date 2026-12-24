package com.glasstv.launcher

import android.view.KeyEvent
import com.glasstv.launcher.stage.Press

/** The buttons there are on a remote: what each of them means to GlassTV, and what it's called. */
object Remote {

    fun press(code: Int): Press? = when (code) {
        KeyEvent.KEYCODE_DPAD_LEFT -> Press.LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> Press.RIGHT; KeyEvent.KEYCODE_DPAD_UP -> Press.UP; KeyEvent.KEYCODE_DPAD_DOWN -> Press.DOWN
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> Press.OK
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Press.BACK
        KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> Press.CONTROL
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> Press.PLAY
        else -> null
    }

    /** Whether nobody could do without what it does now, so it can't be made to do something else. */
    fun needed(code: Int): Boolean = press(code).let { it != null && it != Press.CONTROL } || code in NEEDED

    private val NEEDED = setOf(
        KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP, KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_UNKNOWN,
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE
    )

    /** The star on Google TV's remotes. Android 14 is the first to have a name for it. */
    private const val STAR = 313

    fun name(code: Int): String = when (code) {
        STAR -> "Star"
        KeyEvent.KEYCODE_MENU -> "Menu"
        // Google TV's remotes send this one for the cog.
        KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_NOTIFICATION -> "Settings"
        KeyEvent.KEYCODE_GUIDE -> "Guide"
        KeyEvent.KEYCODE_INFO -> "Info"
        KeyEvent.KEYCODE_BOOKMARK -> "Bookmark"
        KeyEvent.KEYCODE_TV_INPUT -> "Input"
        KeyEvent.KEYCODE_PROG_RED -> "Red"
        KeyEvent.KEYCODE_PROG_GREEN -> "Green"
        KeyEvent.KEYCODE_PROG_YELLOW -> "Yellow"
        KeyEvent.KEYCODE_PROG_BLUE -> "Blue"
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> "${code - KeyEvent.KEYCODE_0}"
        else -> "Button $code"
    }
}
