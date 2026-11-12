package com.aryanpoonacha.empireearth

import android.view.KeyEvent

/** Android keys and characters to X keycodes of Xvfb's default (evdev) keymap: Linux input code + 8. */
object Keys {
    const val SHIFT = 50

    private val rows = listOf("qwertyuiop" to 24, "asdfghjkl" to 38, "zxcvbnm" to 52)
    private val plain = mapOf(
        ' ' to 65, '\n' to 36, '-' to 20, '=' to 21, '[' to 34, ']' to 35, ';' to 47, '\'' to 48, '`' to 49,
        '\\' to 51, ',' to 59, '.' to 60, '/' to 61,
    )
    private val shifted = mapOf(
        '!' to 10, '@' to 11, '#' to 12, '$' to 13, '%' to 14, '^' to 15, '&' to 16, '*' to 17, '(' to 18, ')' to 19,
        '_' to 20, '+' to 21, '{' to 34, '}' to 35, ':' to 47, '"' to 48, '~' to 49, '|' to 51, '<' to 59, '>' to 60, '?' to 61,
    )

    /** -> (keycode, needs shift), or null for characters the game's keyboard cannot type. */
    fun forChar(c: Char): Pair<Int, Boolean>? {
        val lower = c.lowercaseChar()
        for ((row, first) in rows) row.indexOf(lower).takeIf { it >= 0 }?.let { return (first + it) to c.isUpperCase() }
        if (c in '1'..'9') return (10 + (c - '1')) to false
        if (c == '0') return 19 to false
        plain[c]?.let { return it to false }
        shifted[c]?.let { return it to true }
        return null
    }

    fun forAndroid(keyCode: Int): Int? = when (keyCode) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> forChar('a' + (keyCode - KeyEvent.KEYCODE_A))?.first
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> forChar('0' + (keyCode - KeyEvent.KEYCODE_0))?.first
        KeyEvent.KEYCODE_ESCAPE -> 9
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 36
        KeyEvent.KEYCODE_DEL -> 22
        KeyEvent.KEYCODE_FORWARD_DEL -> 119
        KeyEvent.KEYCODE_TAB -> 23
        KeyEvent.KEYCODE_SPACE -> 65
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> SHIFT
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> 37
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> 64
        KeyEvent.KEYCODE_DPAD_UP -> 111
        KeyEvent.KEYCODE_DPAD_DOWN -> 116
        KeyEvent.KEYCODE_DPAD_LEFT -> 113
        KeyEvent.KEYCODE_DPAD_RIGHT -> 114
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F10 -> 67 + (keyCode - KeyEvent.KEYCODE_F1)
        KeyEvent.KEYCODE_F11 -> 95
        KeyEvent.KEYCODE_F12 -> 96
        KeyEvent.KEYCODE_MINUS -> 20
        KeyEvent.KEYCODE_EQUALS -> 21
        KeyEvent.KEYCODE_COMMA -> 59
        KeyEvent.KEYCODE_PERIOD -> 60
        KeyEvent.KEYCODE_SLASH -> 61
        else -> null
    }
}
