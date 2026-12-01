package com.cyclestudio.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Ensures CycleStudio cleanly returns to the foreground after a Peloton reboot
 * even if Peloton's own boot launcher tries to jump ahead during startup.
 */
class BootLaunchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            val launch = {
                runCatching {
                    val i = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    }
                    context.startActivity(i)
                }
            }
            launch()
            // Re-assert once after Peloton's own launcher finishes boot initialization
            Handler(Looper.getMainLooper()).postDelayed({ launch() }, 4500L)
        }
    }
}
