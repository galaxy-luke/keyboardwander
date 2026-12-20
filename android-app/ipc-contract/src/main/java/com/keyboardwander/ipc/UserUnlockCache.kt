package com.keyboardwander.ipc

import android.content.Context
import android.os.UserManager

/**
 * Process-local Direct Boot unlock latch.
 * Once `UserManager.isUserUnlocked` transitions to `true`, Android guarantees it never reverts
 * to `false` for the rest of the boot session, so caching avoids repeated USER_SERVICE Binder IPCs.
 */
object UserUnlockCache {
    @Volatile private var unlockedLatched: Boolean = false

    fun isUserUnlocked(context: Context, fallbackWhenServiceMissing: Boolean = false): Boolean {
        if (unlockedLatched) return true
        val unlocked = runCatching {
            val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
                ?: return fallbackWhenServiceMissing
            um.isUserUnlocked
        }.getOrDefault(false)
        if (unlocked) {
            unlockedLatched = true
        }
        return unlocked
    }

    internal fun resetForTest() {
        unlockedLatched = false
    }
}
