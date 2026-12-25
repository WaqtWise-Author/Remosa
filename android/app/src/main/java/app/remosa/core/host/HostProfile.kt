package app.remosa.core.host

import app.remosa.core.input.HidKeyCodes
import app.remosa.core.input.HidModifierMask
import app.remosa.core.input.InputEvent

/** One key pressed together with modifier keys ([HidModifierMask] bits). */
data class Chord(val keyCode: Int, val modifiers: Int = 0)

/** The shortcuts the app offers. */
enum class ShortcutId {
    COPY, PASTE, CUT, UNDO, REDO, SELECT_ALL, FIND, SAVE,
    NEW_TAB, CLOSE_TAB, REFRESH, SWITCH_APP,
}

/** How a modifier key is written on screen and spoken by a screen reader. */
data class ModifierLabel(val symbol: String, val spokenName: String)

/**
 * Everything the UI needs to speak the PC's language: what the modifier keys are called on
 * Windows, and which key combination performs a common shortcut. The phone sends plain USB-HID
 * codes, so choosing the right chord here is all it takes.
 */
object HostProfile {

    val ctrl = ModifierLabel("Ctrl", "Control")
    val alt = ModifierLabel("Alt", "Alt")
    val shift = ModifierLabel("Shift", "Shift")
    val meta = ModifierLabel("Win", "Windows")

    fun chord(id: ShortcutId): Chord {
        val ctrl = HidModifierMask.LEFT_CTRL
        return when (id) {
            ShortcutId.COPY -> Chord(HidKeyCodes.C, ctrl)
            ShortcutId.PASTE -> Chord(HidKeyCodes.V, ctrl)
            ShortcutId.CUT -> Chord(HidKeyCodes.X, ctrl)
            ShortcutId.UNDO -> Chord(HidKeyCodes.Z, ctrl)
            ShortcutId.REDO -> Chord(HidKeyCodes.Y, ctrl)
            ShortcutId.SELECT_ALL -> Chord(HidKeyCodes.A, ctrl)
            ShortcutId.FIND -> Chord(HidKeyCodes.F, ctrl)
            ShortcutId.SAVE -> Chord(HidKeyCodes.S, ctrl)
            ShortcutId.NEW_TAB -> Chord(HidKeyCodes.T, ctrl)
            ShortcutId.CLOSE_TAB -> Chord(HidKeyCodes.W, ctrl)
            ShortcutId.REFRESH -> Chord(HidKeyCodes.F5)
            ShortcutId.SWITCH_APP -> Chord(HidKeyCodes.TAB, HidModifierMask.LEFT_ALT)
        }
    }

    /** Alt+Enter: to full screen and back, in MPC-HC and most players. */
    val fullScreenChord = Chord(HidKeyCodes.ENTER, HidModifierMask.LEFT_ALT)

    /** Ctrl+M: mutes MPC-HC itself, whose volume the up and down arrows change, and not the whole PC. */
    val playerMuteChord = Chord(HidKeyCodes.M, HidModifierMask.LEFT_CTRL)

    /** The key combination that locks the screen. */
    val lockChord = Chord(HidKeyCodes.L, HidModifierMask.LEFT_META)

    /**
     * The key combination that performs [action], or null if Windows has none. Only a Bluetooth
     * connection needs this (it can send nothing but key presses); over Wi-Fi the server
     * performs the action itself.
     */
    fun systemChord(action: InputEvent.SystemAction): Chord? {
        val meta = HidModifierMask.LEFT_META
        val ctrl = HidModifierMask.LEFT_CTRL
        val shift = HidModifierMask.LEFT_SHIFT
        return when (action) {
            InputEvent.SystemAction.SHOW_DESKTOP -> Chord(HidKeyCodes.D, meta)
            InputEvent.SystemAction.TASK_VIEW -> Chord(HidKeyCodes.TAB, meta)
            InputEvent.SystemAction.TASK_MANAGER -> Chord(HidKeyCodes.ESC, ctrl or shift)
            InputEvent.SystemAction.SCREENSHOT -> Chord(HidKeyCodes.S, meta or shift)
            InputEvent.SystemAction.FILE_MANAGER -> Chord(HidKeyCodes.E, meta)
            InputEvent.SystemAction.BROWSER -> null
            // Alt+F4 on the desktop asks to shut the PC down, and key presses cannot tell what is in front.
            InputEvent.SystemAction.CLOSE_WINDOW -> null
            // Windows has none that does these at once.
            InputEvent.SystemAction.SLEEP, InputEvent.SystemAction.HIBERNATE,
            InputEvent.SystemAction.RESTART, InputEvent.SystemAction.SHUT_DOWN,
            -> null
        }
    }

    /** Human-readable form of a chord, the way Windows writes it: `Ctrl+C`, `Win+Shift+S`. */
    fun describe(chord: Chord): String {
        val keys = buildList {
            if (chord.modifiers hasBit HidModifierMask.LEFT_META) add(meta.symbol)
            if (chord.modifiers hasBit HidModifierMask.LEFT_CTRL) add(ctrl.symbol)
            if (chord.modifiers hasBit HidModifierMask.LEFT_ALT) add(alt.symbol)
            if (chord.modifiers hasBit HidModifierMask.LEFT_SHIFT) add(shift.symbol)
            add(keyName(chord.keyCode))
        }
        return keys.joinToString("+")
    }

    private infix fun Int.hasBit(mask: Int) = this and mask != 0

    /** Name of a key as printed on a keycap, for the keys shortcuts use. */
    fun keyName(code: Int): String = when (code) {
        in HidKeyCodes.A..HidKeyCodes.Z -> ('A' + (code - HidKeyCodes.A)).toString()
        in HidKeyCodes.NUM_1..HidKeyCodes.NUM_9 -> ('1' + (code - HidKeyCodes.NUM_1)).toString()
        HidKeyCodes.NUM_0 -> "0"
        in HidKeyCodes.F1..HidKeyCodes.F12 -> "F${code - HidKeyCodes.F1 + 1}"
        HidKeyCodes.TAB -> "Tab"
        HidKeyCodes.ESC -> "Esc"
        HidKeyCodes.ENTER -> "Enter"
        HidKeyCodes.SPACE -> "Space"
        HidKeyCodes.BACKSPACE -> "Backspace"
        HidKeyCodes.DELETE -> "Del"
        HidKeyCodes.PRINT_SCREEN -> "PrtSc"
        HidKeyCodes.UP -> "↑"
        HidKeyCodes.DOWN -> "↓"
        HidKeyCodes.LEFT -> "←"
        HidKeyCodes.RIGHT -> "→"
        HidKeyCodes.LEFT_META, HidKeyCodes.RIGHT_META -> meta.symbol
        else -> "0x" + code.toString(16).uppercase()
    }
}
