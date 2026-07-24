package com.bobbyspeak.keyboard

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Keystore-backed storage for Bobby's settings.
 *
 * The Cloudflare API token is a bearer credential for the user's own account,
 * and a keyboard is a high-value target. Plaintext SharedPreferences are
 * readable on a rooted device or by anything that can reach the app sandbox,
 * so the whole preference file is encrypted with an AES-256 GCM key held in
 * the Android Keystore.
 *
 * Backup exclusion is configured separately (`allowBackup=false` plus the
 * extraction rules) and remains the first line of defence — this is the
 * second.
 */
internal object BobbySecurePreferences {

    private const val TAG = "BobbySecurePrefs"
    private const val SECURE_FILE_NAME = "bobby_speak_secure_prefs"

    @Volatile
    private var cached: SharedPreferences? = null

    /**
     * Opens the encrypted store, migrating anything left in the old plaintext
     * file exactly once and deleting it afterwards.
     *
     * Falls back to the legacy plaintext file only if the Keystore is
     * unusable — a rare device-level failure. Losing encryption is bad; a
     * keyboard that cannot start is worse, since the user may have no other
     * way to type.
     */
    fun open(context: Context): SharedPreferences {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }

            val applicationContext = context.applicationContext
            val encrypted = openEncrypted(applicationContext)
                ?: recreateAndRetry(applicationContext)

            val prefs = if (encrypted != null) {
                // Only safe to drain the plaintext file once there is somewhere
                // encrypted to put its contents.
                migrateLegacyPreferences(applicationContext, encrypted)
                encrypted
            } else {
                Log.e(TAG, "Keystore unavailable; falling back to unencrypted preferences")
                legacyPlaintext(applicationContext)
            }

            cached = prefs
            return prefs
        }
    }

    private fun openEncrypted(context: Context): SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            SECURE_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (error: Exception) {
        Log.e(TAG, "Could not open encrypted preferences", error)
        null
    }

    /**
     * A corrupted master key (an interrupted restore, a Keystore reset) makes
     * the existing file permanently unreadable. Dropping it costs the user a
     * re-entry of their credentials, which beats a keyboard that never works.
     */
    private fun recreateAndRetry(context: Context): SharedPreferences? {
        Log.w(TAG, "Recreating encrypted preferences after open failure")
        return try {
            context.deleteSharedPreferences(SECURE_FILE_NAME)
            openEncrypted(context)
        } catch (error: Exception) {
            Log.e(TAG, "Could not recreate encrypted preferences", error)
            null
        }
    }

    private fun legacyPlaintext(context: Context): SharedPreferences =
        context.getSharedPreferences(
            BobbyCredentialPreferences.FILE_NAME,
            Context.MODE_PRIVATE
        )

    /**
     * Moves every value written by earlier builds into the encrypted store and
     * then removes the plaintext file, so a token cannot linger on disk in the
     * clear after an upgrade.
     */
    private fun migrateLegacyPreferences(context: Context, target: SharedPreferences) {
        val legacy = context.getSharedPreferences(
            BobbyCredentialPreferences.FILE_NAME,
            Context.MODE_PRIVATE
        )
        val entries = try {
            legacy.all
        } catch (error: Exception) {
            Log.e(TAG, "Could not read legacy preferences", error)
            return
        }
        if (entries.isEmpty()) return

        val editor = target.edit()
        for ((key, value) in entries) {
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(
                    key,
                    value.filterIsInstance<String>().toSet()
                )
            }
        }
        editor.apply()

        legacy.edit().clear().apply()
        context.deleteSharedPreferences(BobbyCredentialPreferences.FILE_NAME)
        Log.i(TAG, "Migrated ${entries.size} preference entries to encrypted storage")
    }
}
