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
    val isModifier: Boolean = false,
    val isPill: Boolean = false,
    val bounds: RectF = RectF(),
    val drawRect: RectF = RectF()
)

object KeyboardLayouts {

    fun buildRows(
        mode: KeyboardMode,
        includeNumberRow: Boolean,
        shiftState: ShiftState,
        returnLabel: String = "return",
        showCommaKey: Boolean = false,
        showEmojiKey: Boolean = true,
        showPeriodKey: Boolean = false,
        revealHiddenOnShift: Boolean = true
    ): List<List<KeyModel>> {
        val rows = mutableListOf<List<KeyModel>>()
        val shiftActive = shiftState != ShiftState.OFF

        val commaVisible = showCommaKey || (revealHiddenOnShift && shiftActive)
        val emojiVisible = showEmojiKey || (revealHiddenOnShift && shiftActive)
        val periodVisible = showPeriodKey || (revealHiddenOnShift && shiftActive)

        if (includeNumberRow && mode == KeyboardMode.ALPHA) {
            rows.add(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { d ->
                    KeyModel(id = "num_$d", label = d, output = d, kind = KeyKind.NUMBER, weight = 1.0f)
                }
            )
        }

        when (mode) {
            KeyboardMode.ALPHA -> {
                rows.add(
                    "qwertyuiop".map { ch ->
                        val lower = ch.toString()
                        val display = if (shiftActive) lower.uppercase() else lower
                        KeyModel(id = lower, label = display, output = display, kind = KeyKind.LETTER)
                    }
                )
                rows.add(
                    "asdfghjkl".map { ch ->
                        val lower = ch.toString()
                        val display = if (shiftActive) lower.uppercase() else lower
                        KeyModel(id = lower, label = display, output = display, kind = KeyKind.LETTER)
                    }
                )
                val row3 = mutableListOf<KeyModel>()
                row3.add(KeyModel(id = "shift", label = "shift", kind = KeyKind.SHIFT, weight = 1.46f, isModifier = true))
                "zxcvbnm".forEach { ch ->
                    val lower = ch.toString()
                    val display = if (shiftActive) lower.uppercase() else lower
                    row3.add(KeyModel(id = lower, label = display, output = display, kind = KeyKind.LETTER))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.46f, isModifier = true))
                rows.add(row3)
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
                row3.add(KeyModel(id = "mode_ext", label = "#+=", kind = KeyKind.MODE_SWITCH, weight = 1.46f, isModifier = true))
                listOf(".", ",", "?", "!", "'").forEach { ch ->
                    row3.add(KeyModel(id = "sym2_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL, weight = 1.41f))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.46f, isModifier = true))
                rows.add(row3)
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
                row3.add(KeyModel(id = "mode_sym", label = "123", kind = KeyKind.MODE_SWITCH, weight = 1.46f, isModifier = true))
                listOf(".", ",", "?", "!", "'").forEach { ch ->
                    row3.add(KeyModel(id = "ext3_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL, weight = 1.41f))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.46f, isModifier = true))
                rows.add(row3)
            }
        }

        // Exact 1st-image bottom row: full-capsule Liquid Glass pills!
        // (123)  (☺)  (      space      )  (  return  )
        val modeId = if (mode == KeyboardMode.ALPHA) "mode_sym" else "mode_alpha"
        val modeLabel = if (mode == KeyboardMode.ALPHA) "123" else "ABC"
        val leftWeight = 1.32f
        val rightWeight = 2.45f
        val commaW = if (commaVisible) 0.88f else 0f
        val emojiW = if (emojiVisible) 1.18f else 0f
        val periodW = if (periodVisible) 0.88f else 0f
        val spaceW = (10.0f - leftWeight - rightWeight - commaW - emojiW - periodW).coerceAtLeast(3.0f)

        val bottom = mutableListOf<KeyModel>()
        bottom.add(KeyModel(id = modeId, label = modeLabel, kind = KeyKind.MODE_SWITCH, weight = leftWeight, isModifier = true, isPill = true))
        if (commaVisible) {
            bottom.add(KeyModel(id = "comma", label = ",", output = ",", kind = KeyKind.SYMBOL, weight = commaW, isModifier = true, isPill = true))
        }
        if (emojiVisible) {
            bottom.add(KeyModel(id = "emoji", label = "emoji", kind = KeyKind.EMOJI, weight = emojiW, isModifier = true, isPill = true))
        }
        bottom.add(KeyModel(id = "space", label = "space", output = " ", kind = KeyKind.SPACE, weight = spaceW, isPill = true))
        if (periodVisible) {
            bottom.add(KeyModel(id = "dot", label = ".", output = ".", kind = KeyKind.SYMBOL, weight = periodW, isModifier = true, isPill = true))
        }
        bottom.add(KeyModel(id = "return", label = returnLabel, output = "\n", kind = KeyKind.RETURN, weight = rightWeight, isModifier = true, isPill = true))
        rows.add(bottom)

        return rows
    }
}
