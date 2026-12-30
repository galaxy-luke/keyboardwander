package com.keyboardwander.multilingual

/**
 * Coordinates active external language profile, layout generation, and optional composer instance.
 * Switching languages always flushes any active composing text from the previous composer.
 */
class ExtInputCoordinator(
    private val profileLookup: (String) -> LanguageProfile? = LanguageRegistry::profileOf,
) {
    var activeProfile: LanguageProfile? = null
        private set

    private var activeComposer: ExtComposer? = null

    val hasComposing: Boolean
        get() = activeComposer?.hasComposing == true

    /**
     * Switches to [langId] and returns any flushed composing text from the previous language.
     */
    fun selectLanguage(langId: String): String {
        val next = profileLookup(langId) ?: return flushAndReset()
        if (activeProfile?.id == next.id) {
            return ""
        }
        val flushed = flushAndReset()
        activeProfile = next
        activeComposer = next.composerFactory?.invoke()
        return flushed
    }

    fun effectiveHasNumberRow(numberRowEnglish: Boolean): Boolean {
        val profile = activeProfile ?: return false
        return when (profile.numberRowPolicy) {
            NumberRowPolicy.FOLLOW_EN -> numberRowEnglish
            NumberRowPolicy.FORCE_OFF -> false
            NumberRowPolicy.FORCE_ON -> true
        }
    }

    fun buildLayout(
        shiftState: ExtShiftState,
        numberRowEnglish: Boolean,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
    ): List<List<ExtKeyCell>> = buildLayout(
        ExtLayoutRequest(
            shiftState = shiftState,
            withNumberRow = numberRowEnglish,
            showGlobeKey = showGlobeKey,
            enterLabel = enterLabel,
            enterSubLabel = enterSubLabel,
        ),
    )

    fun buildLayout(request: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val profile = activeProfile ?: return emptyList()
        val withNum = effectiveHasNumberRow(request.withNumberRow)
        return profile.layoutFactory(request.copy(withNumberRow = withNum))
    }

    fun onChar(codePoint: Int, shifted: Boolean = false): ExtComposeOutcome {
        if (!Character.isValidCodePoint(codePoint)) {
            return ExtComposeOutcome(handled = false)
        }
        val composer = activeComposer ?: return ExtComposeOutcome(
            commitText = String(Character.toChars(codePoint)),
            handled = true,
            resetShift = shifted,
        )
        return composer.onChar(codePoint, shifted)
    }

    fun onBackspace(): ExtComposeOutcome {
        val composer = activeComposer ?: return ExtComposeOutcome(handled = false)
        return composer.onBackspace()
    }

    fun onSpace(): ExtComposeOutcome {
        val composer = activeComposer ?: return ExtComposeOutcome(commitText = " ", handled = true)
        return composer.onSpace()
    }

    fun onEnter(): ExtComposeOutcome {
        val composer = activeComposer ?: return ExtComposeOutcome(handled = false)
        return composer.onEnter()
    }

    fun onSelectCandidate(index: Int): ExtComposeOutcome {
        val composer = activeComposer ?: return ExtComposeOutcome(handled = false)
        return composer.onSelectCandidate(index)
    }

    fun flushAndReset(): String = activeComposer?.flush().orEmpty()

    fun reset() {
        activeComposer?.reset()
    }
}
