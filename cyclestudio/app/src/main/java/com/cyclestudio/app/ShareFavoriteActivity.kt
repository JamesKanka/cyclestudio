package com.cyclestudio.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.cyclestudio.app.data.FavoriteVideoStore
import com.cyclestudio.app.data.SavedVideo
import com.cyclestudio.app.service.RideSessionManager

/**
 * Lightweight, translucent Android Share target (ACTION_SEND) so tapping
 * "Share -> Save to CycleStudio Favorites" inside SmartTube or any browser saves the
 * YouTube video directly into CycleStudio's Quick-Launch Favorites without interrupting playback.
 */
class ShareFavoriteActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RideSessionManager.init(applicationContext)

        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
            val urlRegex = Regex("https?://\\S+")
            val url = urlRegex.find(sharedText)?.value?.trimEnd('.', ',', ')', ']')

            if (!url.isNullOrBlank()) {
                val riderName = RideSessionManager.activeRider.value.name
                val rawTitle = subject.ifBlank {
                    sharedText.replace(url, "").trim().take(80).ifBlank { "YouTube" }
                }
                val alreadySaved = FavoriteVideoStore.isSaved(applicationContext, url)
                val saved = FavoriteVideoStore.upsert(
                    applicationContext,
                    SavedVideo(
                        title = rawTitle,
                        url = url,
                        savedBy = riderName,
                        category = ""
                    )
                )
                FavoriteVideoStore.enrichMissingMetadataAsync(applicationContext) {
                    // Metadata + permanent thumbnail refreshed in background
                }
                val msg = if (alreadySaved) {
                    "Updated in CycleStudio Favorites ($riderName)"
                } else {
                    "Saved to CycleStudio Favorites for $riderName!"
                }
                Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
                if (saved.title.isNotBlank() && saved.title != "YouTube") {
                    RideSessionManager.onExternalVideoTitleDetected(saved.title)
                }
            } else {
                Toast.makeText(applicationContext, "No video URL found to save", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }
}
