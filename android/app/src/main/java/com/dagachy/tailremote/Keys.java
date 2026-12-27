package com.dagachy.tailremote;

import android.view.KeyEvent;

/** DOM KeyboardEvent.code to Android key codes. Modifier bits: shift 1, ctrl 2, alt 4, meta 8. */
final class Keys {
    static int code(String code) {
        if (code.length() == 4 && code.startsWith("Key"))
            return KeyEvent.KEYCODE_A + code.charAt(3) - 'A';
        if (code.length() == 6 && code.startsWith("Digit"))
            return KeyEvent.KEYCODE_0 + code.charAt(5) - '0';
        switch (code) {
            case "Enter": case "NumpadEnter": return KeyEvent.KEYCODE_ENTER;
            case "Backspace": return KeyEvent.KEYCODE_DEL;
            case "Delete": return KeyEvent.KEYCODE_FORWARD_DEL;
            case "Tab": return KeyEvent.KEYCODE_TAB;
            case "Space": return KeyEvent.KEYCODE_SPACE;
            case "ArrowUp": return KeyEvent.KEYCODE_DPAD_UP;
            case "ArrowDown": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "ArrowLeft": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "ArrowRight": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case "Home": return KeyEvent.KEYCODE_MOVE_HOME;
            case "End": return KeyEvent.KEYCODE_MOVE_END;
            case "PageUp": return KeyEvent.KEYCODE_PAGE_UP;
            case "PageDown": return KeyEvent.KEYCODE_PAGE_DOWN;
            case "Minus": return KeyEvent.KEYCODE_MINUS;
            case "Equal": return KeyEvent.KEYCODE_EQUALS;
            case "BracketLeft": return KeyEvent.KEYCODE_LEFT_BRACKET;
            case "BracketRight": return KeyEvent.KEYCODE_RIGHT_BRACKET;
            case "Backslash": return KeyEvent.KEYCODE_BACKSLASH;
            case "Semicolon": return KeyEvent.KEYCODE_SEMICOLON;
            case "Quote": return KeyEvent.KEYCODE_APOSTROPHE;
            case "Backquote": return KeyEvent.KEYCODE_GRAVE;
            case "Comma": return KeyEvent.KEYCODE_COMMA;
            case "Period": return KeyEvent.KEYCODE_PERIOD;
            case "Slash": return KeyEvent.KEYCODE_SLASH;
            case "ShiftLeft": return KeyEvent.KEYCODE_SHIFT_LEFT;
            case "ShiftRight": return KeyEvent.KEYCODE_SHIFT_RIGHT;
            case "ControlLeft": return KeyEvent.KEYCODE_CTRL_LEFT;
            case "ControlRight": return KeyEvent.KEYCODE_CTRL_RIGHT;
            case "AltLeft": return KeyEvent.KEYCODE_ALT_LEFT;
            case "AltRight": return KeyEvent.KEYCODE_ALT_RIGHT;
            case "MetaLeft": return KeyEvent.KEYCODE_META_LEFT;
            case "MetaRight": return KeyEvent.KEYCODE_META_RIGHT;
            default: return 0;
        }
    }

    static int meta(int bits) {
        int meta = 0;
        if ((bits & 1) != 0) meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
        if ((bits & 2) != 0) meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        if ((bits & 4) != 0) meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
        if ((bits & 8) != 0) meta |= KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON;
        return meta;
    }

    /** US layout, for Android 12 and older where only text can be set. */
    static char character(String code, boolean shift) {
        if (code.length() == 4 && code.startsWith("Key"))
            return (char) (code.charAt(3) + (shift ? 0 : 'a' - 'A'));
        if (code.length() == 6 && code.startsWith("Digit"))
            return shift ? ")!@#$%^&*(".charAt(code.charAt(5) - '0') : code.charAt(5);
        switch (code) {
            case "Space": return ' ';
            case "Minus": return shift ? '_' : '-';
            case "Equal": return shift ? '+' : '=';
            case "BracketLeft": return shift ? '{' : '[';
            case "BracketRight": return shift ? '}' : ']';
            case "Backslash": return shift ? '|' : '\\';
            case "Semicolon": return shift ? ':' : ';';
            case "Quote": return shift ? '"' : '\'';
            case "Backquote": return shift ? '~' : '`';
            case "Comma": return shift ? '<' : ',';
            case "Period": return shift ? '>' : '.';
            case "Slash": return shift ? '?' : '/';
            default: return 0;
        }
    }
}
