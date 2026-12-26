package com.keyboardwander.ime

import android.content.Context
import android.view.View
import com.keyboardwander.ipc.KeyFeedbackPlayer
import com.keyboardwander.ipc.KeySoundSynthesizer
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Ultra-low-latency tactile haptics and key-tap sound helper for :ime.
 * Delegates to the shared Direct-Boot-safe [KeyFeedbackPlayer] in :ipc-contract.
 */
class FeedbackHelper(context: Context) {

    private val player = KeyFeedbackPlayer(context)

    fun shutdown() {
        player.shutdown()
    }

    fun triggerKeyFeedback(
        view: View,
        prefs: KeyboardWanderPrefs,
        action: KeyAction,
        suppressSound: Boolean = false,
    ) {
        val slot = when (action) {
            KeyAction.BACKSPACE -> KeySoundSynthesizer.SLOT_DELETE
            KeyAction.SPACE -> KeySoundSynthesizer.SLOT_SPACE
            KeyAction.ENTER -> KeySoundSynthesizer.SLOT_ENTER
            else -> KeySoundSynthesizer.SLOT_STANDARD
        }
        player.triggerKeyFeedback(view, prefs, slot, suppressSound = suppressSound)
    }

    fun triggerInvalidSyllableAlert(
        view: View,
        prefs: KeyboardWanderPrefs,
        suppressSound: Boolean = false,
    ) {
        player.triggerInvalidSyllableAlert(view, prefs, suppressSound = suppressSound)
    }
}
