package org.futo.voiceinput.shared.provisioning

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Finalizes a curated download after the system transfer completes, even if the
 * picker was closed. Verification and publication remain in the coordinator.
 */
class CatalogDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { CatalogInstallCoordinator.get(context.applicationContext).refresh() }
            finally { pending.finish() }
        }
    }
}
