package com.aurelia.keyboard.ime

import android.graphics.RectF

enum class KeyKind {
    LETTER,
    SYMBOL,
    SHIFT,
    BACKSPACE,
    MODE_SWITCH,
    EMOJI,
    SPACE,
    RETURN,
    NUMBER
}

enum class KeyboardMode {
    ALPHA,
    SYMBOLS,
    SYMBOLS_EXT
}

enum class ShiftState {
    OFF,
    ONCE,
    LOCKED
}

data class KeyModel(
    val id: String,
    val label: String,
    val output: String = label,
    val kind: KeyKind = KeyKind.LETTER,
    val weight: Float = 1.0f,
    val topHint: String? = null,
    val alternates: List<String> = emptyList(),
    val isModifier: Boolean = false,
    val bounds: RectF = RectF(),
    val drawRect: RectF = RectF()
)

object KeyboardLayouts {

    fun buildRows(
        mode: KeyboardMode,
        includeNumberRow: Boolean,
        shiftState: ShiftState,
        returnLabel: String = "return",
        hideBottomSymbols: Boolean = false
    ): List<List<KeyModel>> {
        val rows = mutableListOf<List<KeyModel>>()
        val showBottomExtras = !hideBottomSymbols || shiftState != ShiftState.OFF

        if (includeNumberRow && mode == KeyboardMode.ALPHA) {
            rows.add(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { d ->
                    KeyModel(id = "num_$d", label = d, output = d, kind = KeyKind.NUMBER, weight = 1.0f)
                }
            )
        }

        when (mode) {
            KeyboardMode.ALPHA -> {
                val upper = shiftState != ShiftState.OFF

                rows.add(
                    "qwertyuiop".map { ch ->
                        val lower = ch.toString()
                        val display = if (upper) lower.uppercase() else lower
                        KeyModel(id = lower, label = display, output = display, kind = KeyKind.LETTER)
                    }
                )

                rows.add(
                    "asdfghjkl".map { ch ->
                        val lower = ch.toString()
                        val display = if (upper) lower.uppercase() else lower
                        KeyModel(id = lower, label = display, output = display, kind = KeyKind.LETTER)
                    }
                )

                val row3 = mutableListOf<KeyModel>()
                row3.add(KeyModel(id = "shift", label = "shift", kind = KeyKind.SHIFT, weight = 1.45f, isModifier = true))
                "zxcvbnm".forEach { ch ->
                    val lower = ch.toString()
                    val display = if (upper) lower.uppercase() else lower
                    row3.add(KeyModel(id = lower, label = display, output = display, kind = KeyKind.LETTER))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.45f, isModifier = true))
                rows.add(row3)

                val bottom = mutableListOf<KeyModel>()
                bottom.add(KeyModel(id = "mode_sym", label = "?123", kind = KeyKind.MODE_SWITCH, weight = 1.38f, isModifier = true))
                if (showBottomExtras) {
                    bottom.add(KeyModel(id = "comma", label = ",", output = ",", kind = KeyKind.SYMBOL, weight = 0.88f, isModifier = true))
                    bottom.add(KeyModel(id = "emoji", label = "emoji", kind = KeyKind.EMOJI, weight = 1.02f, isModifier = true))
                    bottom.add(KeyModel(id = "space", label = "English", output = " ", kind = KeyKind.SPACE, weight = 4.16f))
                    bottom.add(KeyModel(id = "dot", label = ".", output = ".", kind = KeyKind.SYMBOL, weight = 0.88f, isModifier = true))
                } else {
                    bottom.add(KeyModel(id = "space", label = "English", output = " ", kind = KeyKind.SPACE, weight = 6.94f))
                }
                bottom.add(KeyModel(id = "return", label = returnLabel, output = "\n", kind = KeyKind.RETURN, weight = 1.68f, isModifier = true))
                rows.add(bottom)
            }

            KeyboardMode.SYMBOLS -> {
                rows.add(
                    listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { ch ->
                        KeyModel(id = "sym_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL)
                    }
                )
                rows.add(
                    listOf("-", "/", ":", ";", "(", ")", "₹", "&", "@", "\"").map { ch ->
                        KeyModel(id = "sym_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL)
                    }
                )
                val row3 = mutableListOf<KeyModel>()
                row3.add(KeyModel(id = "mode_ext", label = "#+=", kind = KeyKind.MODE_SWITCH, weight = 1.45f, isModifier = true))
                listOf(".", ",", "?", "!", "'").forEach { ch ->
                    row3.add(KeyModel(id = "sym2_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL, weight = 1.42f))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.45f, isModifier = true))
                rows.add(row3)

                val bottom = mutableListOf<KeyModel>()
                bottom.add(KeyModel(id = "mode_alpha", label = "ABC", kind = KeyKind.MODE_SWITCH, weight = 1.38f, isModifier = true))
                if (showBottomExtras) {
                    bottom.add(KeyModel(id = "comma", label = ",", output = ",", kind = KeyKind.SYMBOL, weight = 0.88f, isModifier = true))
                    bottom.add(KeyModel(id = "emoji", label = "emoji", kind = KeyKind.EMOJI, weight = 1.02f, isModifier = true))
                    bottom.add(KeyModel(id = "space", label = "English", output = " ", kind = KeyKind.SPACE, weight = 4.16f))
                    bottom.add(KeyModel(id = "dot", label = ".", output = ".", kind = KeyKind.SYMBOL, weight = 0.88f, isModifier = true))
                } else {
                    bottom.add(KeyModel(id = "space", label = "English", output = " ", kind = KeyKind.SPACE, weight = 6.94f))
                }
                bottom.add(KeyModel(id = "return", label = returnLabel, output = "\n", kind = KeyKind.RETURN, weight = 1.68f, isModifier = true))
                rows.add(bottom)
            }

            KeyboardMode.SYMBOLS_EXT -> {
                rows.add(
                    listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "=").map { ch ->
                        KeyModel(id = "ext_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL)
                    }
                )
                rows.add(
                    listOf("_", "\\", "|", "~", "<", ">", "€", "£", "¥", "•").map { ch ->
                        KeyModel(id = "ext2_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL)
                    }
                )
                val row3 = mutableListOf<KeyModel>()
                row3.add(KeyModel(id = "mode_sym", label = "?123", kind = KeyKind.MODE_SWITCH, weight = 1.45f, isModifier = true))
                listOf(".", ",", "?", "!", "'").forEach { ch ->
                    row3.add(KeyModel(id = "ext3_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL, weight = 1.42f))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.45f, isModifier = true))
                rows.add(row3)

                val bottom = mutableListOf<KeyModel>()
                bottom.add(KeyModel(id = "mode_alpha", label = "ABC", kind = KeyKind.MODE_SWITCH, weight = 1.38f, isModifier = true))
                if (showBottomExtras) {
                    bottom.add(KeyModel(id = "comma", label = ",", output = ",", kind = KeyKind.SYMBOL, weight = 0.88f, isModifier = true))
                    bottom.add(KeyModel(id = "emoji", label = "emoji", kind = KeyKind.EMOJI, weight = 1.02f, isModifier = true))
                    bottom.add(KeyModel(id = "space", label = "English", output = " ", kind = KeyKind.SPACE, weight = 4.16f))
                    bottom.add(KeyModel(id = "dot", label = ".", output = ".", kind = KeyKind.SYMBOL, weight = 0.88f, isModifier = true))
                } else {
                    bottom.add(KeyModel(id = "space", label = "English", output = " ", kind = KeyKind.SPACE, weight = 6.94f))
                }
                bottom.add(KeyModel(id = "return", label = returnLabel, output = "\n", kind = KeyKind.RETURN, weight = 1.68f, isModifier = true))
                rows.add(bottom)
            }
        }

        return rows
    }
}
