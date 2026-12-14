package io.github.rulermaster1.fitz.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Transparent helper so runtime permissions can be requested from anywhere (overlay, services, Hub).
 * The result returns through a static callback map, keyed by request id.
 */
class PermissionActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_ID = "req_id"
        private const val EXTRA_PERMS = "perms"
        private val callbacks = ConcurrentHashMap<Int, (Boolean) -> Unit>()
        private val seq = AtomicInteger(0)

        /** Requests [permissions]; [onResult] gets true when all are granted. Runs on the main thread. */
        fun request(context: Context, permissions: Array<String>, onResult: (Boolean) -> Unit) {
            val missing = permissions.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) { onResult(true); return }
            val id = seq.incrementAndGet()
            callbacks[id] = onResult
            context.startActivity(
                Intent(context, PermissionActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                    .putExtra(EXTRA_ID, id)
                    .putExtra(EXTRA_PERMS, missing.toTypedArray()),
            )
        }

        fun granted(context: Context, permission: String): Boolean =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    private var id = -1
    private var delivered = false

    private val launcher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        deliver(res.isNotEmpty() && res.values.all { it })
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(EXTRA_ID, -1)
        val perms = intent.getStringArrayExtra(EXTRA_PERMS)
        if (id < 0 || perms.isNullOrEmpty()) { deliver(false); finish(); return }
        if (savedInstanceState == null) launcher.launch(perms)
    }

    private fun deliver(ok: Boolean) {
        if (delivered) return
        delivered = true
        callbacks.remove(id)?.invoke(ok)
    }

    override fun onDestroy() {
        if (isFinishing) deliver(false)
        super.onDestroy()
        overridePendingTransitionCompat()
    }

    @Suppress("DEPRECATION")
    private fun overridePendingTransitionCompat() {
        if (android.os.Build.VERSION.SDK_INT < 34) overridePendingTransition(0, 0)
    }
}
