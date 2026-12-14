package io.github.rulermaster1.fitz.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Invisible (translucent) activity that drives an install: steps the overlay aside, sends the user to
 * "Install unknown apps" for Fitz when needed, then commits the PackageInstaller session. It stays in the foreground
 * until the system confirmation is up so [UpdateReceiver] may launch it.
 */
class UpdateInstallActivity : ComponentActivity() {

    private val unknownSources = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { proceed() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) { finish(); return }
        Updates.stepAsideForInstall()
        lifecycleScope.launch { Updates.installUiDone.drop(1).first(); finish() }
        if (packageManager.canRequestPackageInstalls()) proceed()
        else {
            Toast.makeText(this, "Allow Fitz to install apps, then go back", Toast.LENGTH_LONG).show()
            runCatching { unknownSources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
                .onFailure { Updates.installFailed("Open Settings › Apps › Fitz › Install unknown apps and allow it") }
        }
    }

    private fun proceed() {
        if (!packageManager.canRequestPackageInstalls()) {
            Updates.installFailed("Fitz needs “Install unknown apps” to update itself")
            return
        }
        lifecycleScope.launch { Updates.commitInstall(this@UpdateInstallActivity) }
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/** PackageInstaller status + the Updates notification's Later / Skip actions. */
class UpdateReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_INSTALL_STATUS = "io.github.rulermaster1.fitz.action.UPDATE_INSTALL_STATUS"
        const val ACTION_LATER = "io.github.rulermaster1.fitz.action.UPDATE_LATER"
        const val ACTION_SKIP = "io.github.rulermaster1.fitz.action.UPDATE_SKIP"
        const val EXTRA_VERSION = "version"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_LATER -> NotificationManagerCompat.from(context).cancel(Updates.READY_ID)
            ACTION_SKIP -> intent.getStringExtra(EXTRA_VERSION)?.let { Updates.skip(it) }
            ACTION_INSTALL_STATUS -> onStatus(context, intent)
        }
    }

    private fun onStatus(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm == null) { Updates.installFailed("The installer didn't respond"); return }
                // Our install activity is still in the foreground, so this launch is allowed.
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Updates.installFailed("Couldn't open the installer: ${it.message}"); return }
                Updates.installUiDone.value += 1
            }
            PackageInstaller.STATUS_SUCCESS -> Updates.endInstallUi() // normally we're replaced before this arrives
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updates.installFailed("Install cancelled")
            else -> {
                val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Updates.installFailed(
                    when (status) {
                        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Install conflicted with the installed app"
                        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This update isn't compatible with this phone"
                        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage to install"
                        PackageInstaller.STATUS_FAILURE_BLOCKED -> "The install was blocked"
                        else -> "Install failed" + (why?.let { ": $it" } ?: "")
                    },
                )
            }
        }
    }
}
