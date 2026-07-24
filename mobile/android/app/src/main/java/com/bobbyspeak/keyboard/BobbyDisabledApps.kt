package com.bobbyspeak.keyboard

import android.content.SharedPreferences

/**
 * Per-app voice disable — a non-negotiable from issue #6.
 *
 * A keyboard is present in every app the user types in, including ones where
 * they would never want a microphone: a banking app, a password manager, a
 * private messenger. Listing a package here keeps the keyboard fully usable
 * for typing but turns dictation off, so no audio can be captured there even
 * by accident.
 *
 * The list is stored as a package-name set in the encrypted preference file.
 */
internal object BobbyDisabledApps {

    const val KEY = "voice_disabled_packages"

    fun packages(prefs: SharedPreferences): Set<String> =
        try {
            prefs.getStringSet(KEY, emptySet())?.toSet() ?: emptySet()
        } catch (_: ClassCastException) {
            emptySet()
        }

    fun isDisabled(prefs: SharedPreferences, packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return packageName in packages(prefs)
    }

    fun setDisabled(prefs: SharedPreferences, packageName: String, disabled: Boolean) {
        if (packageName.isBlank()) return
        val updated = packages(prefs).toMutableSet()
        val changed = if (disabled) updated.add(packageName) else updated.remove(packageName)
        if (!changed) return
        // A fresh set instance matters: SharedPreferences does not copy the set
        // it is handed, so mutating the stored one in place can be missed.
        prefs.edit().putStringSet(KEY, updated.toSet()).apply()
    }

    fun toggle(prefs: SharedPreferences, packageName: String): Boolean {
        val nowDisabled = !isDisabled(prefs, packageName)
        setDisabled(prefs, packageName, nowDisabled)
        return nowDisabled
    }
}
