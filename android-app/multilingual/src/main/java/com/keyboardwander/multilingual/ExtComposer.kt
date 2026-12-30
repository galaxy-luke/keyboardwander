package com.keyboardwander.multilingual

/**
 * Pure finite-state-machine interface for external language composition.
 * Zero Android Context, zero Regex, zero reflection, zero networking.
 */
data class ExtComposeOutcome(
    val commitText: String = "",
    val composingText: String = "",
    val candidates: List<String> = emptyList(),
    val handled: Boolean = true,
    val resetShift: Boolean = false,
)

interface ExtComposer {
    val hasComposing: Boolean

    fun onChar(codePoint: Int, shifted: Boolean = false): ExtComposeOutcome

    fun onBackspace(): ExtComposeOutcome

    fun onSpace(): ExtComposeOutcome

    fun onEnter(): ExtComposeOutcome

    fun onSelectCandidate(index: Int): ExtComposeOutcome

    fun flush(): String

    fun reset()
}
