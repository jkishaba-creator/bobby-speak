package com.bobbyspeak.keyboard

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BobbyDisabledAppsTest {

    @Test
    fun `voice is available everywhere until an app is added`() {
        val prefs = FakePreferences()

        assertFalse(BobbyDisabledApps.isDisabled(prefs, "com.example.chat"))
    }

    @Test
    fun `a disabled app stays disabled`() {
        val prefs = FakePreferences()

        BobbyDisabledApps.setDisabled(prefs, "com.example.bank", true)

        assertTrue(BobbyDisabledApps.isDisabled(prefs, "com.example.bank"))
        assertFalse(BobbyDisabledApps.isDisabled(prefs, "com.example.chat"))
    }

    @Test
    fun `re-enabling removes the app`() {
        val prefs = FakePreferences()
        BobbyDisabledApps.setDisabled(prefs, "com.example.bank", true)

        BobbyDisabledApps.setDisabled(prefs, "com.example.bank", false)

        assertFalse(BobbyDisabledApps.isDisabled(prefs, "com.example.bank"))
        assertEquals(emptySet<String>(), BobbyDisabledApps.packages(prefs))
    }

    @Test
    fun `toggle reports the state it moved to`() {
        val prefs = FakePreferences()

        assertTrue(BobbyDisabledApps.toggle(prefs, "com.example.bank"))
        assertFalse(BobbyDisabledApps.toggle(prefs, "com.example.bank"))
    }

    /**
     * SharedPreferences hands back the same set instance it stores, so mutating
     * it in place is silently lost. Each write must store a fresh copy.
     */
    @Test
    fun `a second app does not overwrite the first`() {
        val prefs = FakePreferences()

        BobbyDisabledApps.setDisabled(prefs, "com.example.bank", true)
        BobbyDisabledApps.setDisabled(prefs, "com.example.vault", true)

        assertEquals(
            setOf("com.example.bank", "com.example.vault"),
            BobbyDisabledApps.packages(prefs)
        )
    }

    @Test
    fun `a missing package name is never treated as disabled`() {
        val prefs = FakePreferences()
        BobbyDisabledApps.setDisabled(prefs, "com.example.bank", true)

        // EditorInfo.packageName can be null; that must not silence the mic.
        assertFalse(BobbyDisabledApps.isDisabled(prefs, null))
        assertFalse(BobbyDisabledApps.isDisabled(prefs, ""))
    }

    @Test
    fun `blank package names are not storable`() {
        val prefs = FakePreferences()

        BobbyDisabledApps.setDisabled(prefs, "   ", true)

        assertEquals(emptySet<String>(), BobbyDisabledApps.packages(prefs))
    }

    /** Minimal in-memory SharedPreferences covering the string-set path. */
    private class FakePreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            val stored = values[key] ?: return defValues
            @Suppress("UNCHECKED_CAST")
            return (stored as Set<String>).toMutableSet()
        }

        override fun edit(): SharedPreferences.Editor = FakeEditor(values)

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?): String? =
            values[key] as? String ?: defValue

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float =
            values[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
    }

    private class FakeEditor(
        private val values: MutableMap<String, Any?>
    ) : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()

        override fun putStringSet(
            key: String?,
            newValues: MutableSet<String>?
        ): SharedPreferences.Editor {
            if (key != null) pending[key] = newValues?.toSet()
            return this
        }

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) removals += key
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            removals += values.keys
            return this
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            removals.forEach { values.remove(it) }
            values.putAll(pending)
            pending.clear()
            removals.clear()
        }
    }
}
