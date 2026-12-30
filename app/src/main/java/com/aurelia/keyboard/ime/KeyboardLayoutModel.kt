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
    SYMBOLS_EXT,
    NUMBER_PAD,
    PHONE_PAD,
    DECIMAL_PAD
}

fun KeyboardMode.isNumericPad(): Boolean =
    this == KeyboardMode.NUMBER_PAD || this == KeyboardMode.PHONE_PAD || this == KeyboardMode.DECIMAL_PAD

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
        revealHiddenOnShift: Boolean = false
    ): List<List<KeyModel>> {
        val rows = mutableListOf<List<KeyModel>>()

        // Neat, clean dialer-style numeric / phone / decimal keypads
        if (mode.isNumericPad()) {
            val isPhone = mode == KeyboardMode.PHONE_PAD
            val right1 = if (isPhone) KeyModel("pad_plus", "+", "+", KeyKind.SYMBOL, 0.86f, true)
            else KeyModel("pad_minus", "-", "-", KeyKind.SYMBOL, 0.86f, true)
            val right2 = if (isPhone) KeyModel("pad_star", "*", "*", KeyKind.SYMBOL, 0.86f, true)
            else KeyModel("pad_comma", ",", ",", KeyKind.SYMBOL, 0.86f, true)
            val right3 = if (isPhone) KeyModel("pad_hash", "#", "#", KeyKind.SYMBOL, 0.86f, true)
            else KeyModel("backspace", "del", kind = KeyKind.BACKSPACE, weight = 0.86f, isModifier = true)

            rows.add(
                listOf(
                    KeyModel("pad_1", "1", "1", KeyKind.NUMBER, 1f),
                    KeyModel("pad_2", "2", "2", KeyKind.NUMBER, 1f),
                    KeyModel("pad_3", "3", "3", KeyKind.NUMBER, 1f),
                    right1
                )
            )
            rows.add(
                listOf(
                    KeyModel("pad_4", "4", "4", KeyKind.NUMBER, 1f),
                    KeyModel("pad_5", "5", "5", KeyKind.NUMBER, 1f),
                    KeyModel("pad_6", "6", "6", KeyKind.NUMBER, 1f),
                    right2
                )
            )
            rows.add(
                listOf(
                    KeyModel("pad_7", "7", "7", KeyKind.NUMBER, 1f),
                    KeyModel("pad_8", "8", "8", KeyKind.NUMBER, 1f),
                    KeyModel("pad_9", "9", "9", KeyKind.NUMBER, 1f),
                    right3
                )
            )
            val row4 = if (isPhone) {
                listOf(
                    KeyModel("mode_alpha", "ABC", kind = KeyKind.MODE_SWITCH, weight = 1f, isModifier = true),
                    KeyModel("pad_0", "0", "0", KeyKind.NUMBER, 1f),
                    KeyModel("backspace", "del", kind = KeyKind.BACKSPACE, weight = 1f, isModifier = true),
                    KeyModel("return", returnLabel, "\n", KeyKind.RETURN, 0.86f, true)
                )
            } else {
                listOf(
                    KeyModel("mode_alpha", "ABC", kind = KeyKind.MODE_SWITCH, weight = 1f, isModifier = true),
                    KeyModel("pad_0", "0", "0", KeyKind.NUMBER, 1f),
                    KeyModel("pad_dot", ".", ".", KeyKind.SYMBOL, 1f, true),
                    KeyModel("return", returnLabel, "\n", KeyKind.RETURN, 0.86f, true)
                )
            }
            rows.add(row4)
            return rows
        }

        val shiftActive = shiftState != ShiftState.OFF

        // Each bottom key is controlled INDEPENDENTLY, with optional reveal on Shift!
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
                row3.add(KeyModel(id = "shift", label = "shift", kind = KeyKind.SHIFT, weight = 1.48f, isModifier = true))
                "zxcvbnm".forEach { ch ->
                    val lower = ch.toString()
                    val display = if (shiftActive) lower.uppercase() else lower
                    row3.add(KeyModel(id = lower, label = display, output = display, kind = KeyKind.LETTER))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.48f, isModifier = true))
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
                row3.add(KeyModel(id = "mode_ext", label = "#+=", kind = KeyKind.MODE_SWITCH, weight = 1.48f, isModifier = true))
                listOf(".", ",", "?", "!", "'").forEach { ch ->
                    row3.add(KeyModel(id = "sym2_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL, weight = 1.40f))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.48f, isModifier = true))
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
                row3.add(KeyModel(id = "mode_sym", label = "123", kind = KeyKind.MODE_SWITCH, weight = 1.48f, isModifier = true))
                listOf(".", ",", "?", "!", "'").forEach { ch ->
                    row3.add(KeyModel(id = "ext3_$ch", label = ch, output = ch, kind = KeyKind.SYMBOL, weight = 1.40f))
                }
                row3.add(KeyModel(id = "backspace", label = "del", kind = KeyKind.BACKSPACE, weight = 1.48f, isModifier = true))
                rows.add(row3)
            }

            else -> Unit
        }

        // Bottom row:
        // - On ALPHA: [123] [comma?] [emoji?] [space] [period?] [return]
        // - On SYMBOLS / SYMBOLS_EXT: [ABC] [numpad] [comma?] [emoji?] [space] [period?] [return]
        // Always sums to exact 10.0f for seamless edge-to-edge alignment
        val isSymbolsScreen = mode == KeyboardMode.SYMBOLS || mode == KeyboardMode.SYMBOLS_EXT
        val modeId = if (mode == KeyboardMode.ALPHA) "mode_sym" else "mode_alpha"
        val modeLabel = if (mode == KeyboardMode.ALPHA) "123" else "ABC"
        val leftWeight = 1.28f
        val numpadW = if (isSymbolsScreen) 1.05f else 0f
        val rightWeight = 1.48f
        val commaW = if (commaVisible) 0.85f else 0f
        val emojiW = if (emojiVisible) 1.28f else 0f
        val periodW = if (periodVisible) 0.85f else 0f
        val spaceW = (10.0f - leftWeight - numpadW - rightWeight - commaW - emojiW - periodW).coerceAtLeast(2.8f)

        val bottom = mutableListOf<KeyModel>()
        bottom.add(KeyModel(id = modeId, label = modeLabel, kind = KeyKind.MODE_SWITCH, weight = leftWeight, isModifier = true))
        if (isSymbolsScreen) {
            bottom.add(KeyModel(id = "mode_numpad", label = "numpad", kind = KeyKind.MODE_SWITCH, weight = numpadW, isModifier = true))
        }
        if (commaVisible) {
            bottom.add(KeyModel(id = "comma", label = ",", output = ",", kind = KeyKind.SYMBOL, weight = commaW, isModifier = true))
        }
        if (emojiVisible) {
            bottom.add(KeyModel(id = "emoji", label = "emoji", kind = KeyKind.EMOJI, weight = emojiW, isModifier = true))
        }
        bottom.add(KeyModel(id = "space", label = "space", output = " ", kind = KeyKind.SPACE, weight = spaceW))
        if (periodVisible) {
            bottom.add(KeyModel(id = "dot", label = ".", output = ".", kind = KeyKind.SYMBOL, weight = periodW, isModifier = true))
        }
        bottom.add(KeyModel(id = "return", label = returnLabel, output = "\n", kind = KeyKind.RETURN, weight = rightWeight, isModifier = true))
        rows.add(bottom)

        return rows
    }
}
