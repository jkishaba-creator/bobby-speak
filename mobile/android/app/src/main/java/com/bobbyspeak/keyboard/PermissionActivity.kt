package com.bobbyspeak.keyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Permission Activity.
 *
 * Requests RECORD_AUDIO permission on behalf of the InputMethodService
 * (since Android IMEs cannot launch runtime permission dialogs directly).
 */
class PermissionActivity : Activity() {

    companion object {
        private const val REQUEST_RECORD_AUDIO = 101
    }

    private lateinit var descriptionText: TextView
    private lateinit var grantButton: Button

    /**
     * True once the system will no longer show the permission dialog — the
     * user picked "Don't allow" twice, or "Don't ask again". Requesting again
     * from this state returns an instant denial, so the button has to send
     * them to app settings instead of looking broken.
     */
    private val permanentlyDenied: Boolean
        get() = !hasMicrophonePermission() &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) &&
            hasAskedBefore

    private var hasAskedBefore = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasAskedBefore = savedInstanceState?.getBoolean(STATE_HAS_ASKED) ?: false

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }

        descriptionText = TextView(this).apply {
            text = getString(R.string.bobby_microphone_permission_description)
            textSize = 16f
            setPadding(0, 0, 0, 24)
        }

        grantButton = Button(this).apply {
            text = getString(R.string.bobby_grant_microphone_permission)
            setOnClickListener {
                if (permanentlyDenied) {
                    openAppSettings()
                } else {
                    hasAskedBefore = true
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        REQUEST_RECORD_AUDIO
                    )
                }
            }
        }

        layout.addView(descriptionText)
        layout.addView(grantButton)
        setContentView(layout)
    }

    override fun onResume() {
        super.onResume()
        // Coming back from app settings with the permission granted should
        // just close this screen rather than make them tap Grant again.
        if (hasMicrophonePermission() && hasAskedBefore) {
            finish()
            return
        }
        renderPermissionState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_HAS_ASKED, hasAskedBefore)
    }

    private fun renderPermissionState() {
        if (permanentlyDenied) {
            descriptionText.text =
                getString(R.string.bobby_microphone_permission_blocked)
            grantButton.text = getString(R.string.bobby_open_app_settings)
        } else {
            descriptionText.text =
                getString(R.string.bobby_microphone_permission_description)
            grantButton.text = getString(R.string.bobby_grant_microphone_permission)
        }
    }

    private fun hasMicrophonePermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                this,
                getString(R.string.bobby_open_app_settings_failed),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_RECORD_AUDIO) return

        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(
                this,
                getString(R.string.bobby_microphone_permission_granted),
                Toast.LENGTH_SHORT
            ).show()
            finish()
            return
        }

        Toast.makeText(
            this,
            getString(R.string.bobby_microphone_permission_denied),
            Toast.LENGTH_SHORT
        ).show()
        // Stay open when the dialog will never appear again, so the screen can
        // offer the app-settings route instead of closing on a dead end.
        if (permanentlyDenied) {
            renderPermissionState()
        } else {
            finish()
        }
    }
}

private const val STATE_HAS_ASKED = "bobby_has_asked_microphone"
