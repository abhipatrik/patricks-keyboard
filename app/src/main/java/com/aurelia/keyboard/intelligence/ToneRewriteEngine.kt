package com.aurelia.keyboard.intelligence

/**
 * Instant offline AI Tone & Polish transformer invoked from the Aurelia Sparkle button.
 * Rewrites the active line or selected phrase without leaving the keyboard or requiring API keys.
 */
object ToneRewriteEngine {

    enum class Tone(val label: String, val icon: String) {
        POLISH("Polish", "✦"),
        FORMAL("Formal", "◇"),
        CONCISE("Concise", "—"),
        WARM("Warm", "♡")
    }

    fun rewrite(input: String, tone: Tone): String {
        val text = input.trim()
        if (text.isEmpty()) return text

        return when (tone) {
            Tone.POLISH -> polish(text)
            Tone.FORMAL -> formalize(polish(text))
            Tone.CONCISE -> condense(polish(text))
            Tone.WARM -> warmUp(polish(text))
        }
    }

    private fun polish(text: String): String {
        var s = text.replace(Regex("\\s+"), " ")
        s = s.replace(Regex("\\bi\\b"), "I")
        s = s.replace(Regex("\\bim\\b", RegexOption.IGNORE_CASE), "I'm")
        s = s.replace(Regex("\\bdont\\b", RegexOption.IGNORE_CASE), "don't")
        s = s.replace(Regex("\\bcant\\b", RegexOption.IGNORE_CASE), "can't")
        s = s.replace(Regex("\\bwont\\b", RegexOption.IGNORE_CASE), "won't")
        s = s.replace(Regex("\\bthx\\b", RegexOption.IGNORE_CASE), "thanks")
        s = s.replace(Regex("\\bpls\\b", RegexOption.IGNORE_CASE), "please")
        s = s.replace(Regex("\\bu\\b", RegexOption.IGNORE_CASE), "you")
        s = s.replace(Regex("\\bur\\b", RegexOption.IGNORE_CASE), "your")
        s = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        if (s.last().isLetterOrDigit()) s += "."
        return s
    }

    private fun formalize(text: String): String {
        var s = text
            .replace(Regex("(?i)\\bhey\\b"), "Hello")
            .replace(Regex("(?i)\\bhi\\b"), "Hello")
            .replace(Regex("(?i)\\bthanks\\b"), "Thank you")
            .replace(Regex("(?i)\\bcan you\\b"), "Could you please")
            .replace(Regex("(?i)\\bsorry\\b"), "My apologies")
            .replace(Regex("(?i)\\bawesome\\b"), "excellent")
            .replace(Regex("(?i)\\bgreat\\b"), "wonderful")
            .replace(Regex("!+"), ".")
        s = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        return s
    }

    private fun condense(text: String): String {
        return text
            .replace(Regex("(?i)\\bjust wanted to\\b"), "")
            .replace(Regex("(?i)\\bactually\\b"), "")
            .replace(Regex("(?i)\\bbasically\\b"), "")
            .replace(Regex("(?i)\\bin order to\\b"), "to")
            .replace(Regex("(?i)\\bvery really\\b"), "very")
            .replace(Regex("\\s+"), " ")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun warmUp(text: String): String {
        val base = text.trimEnd('.', '!')
        return if (base.endsWith("you", ignoreCase = true) || base.contains("thank", ignoreCase = true)) {
            "$base! Truly appreciate it ✨"
        } else {
            "$base — wishing you a lovely day! ✨"
        }
    }
}
