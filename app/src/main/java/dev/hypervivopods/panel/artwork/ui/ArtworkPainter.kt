package dev.hypervivopods.panel.artwork.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource

/**
 * Power-of-two [BitmapFactory.Options.inSampleSize] that keeps the decoded bitmap at (or just
 * above) [targetPx] along its longer edge.
 *
 * Artwork used to be decoded with a fixed sample size (2 or 4). That is fine for list thumbnails,
 * but the gesture page paints the very same file as a hero picture: a 220x364 vivo earbud image
 * decoded at inSampleSize 2 shrinks to 110x182 and is then stretched to ~390 px on a 3x screen,
 * which is exactly the stepped, low-resolution outline that page used to show. Decoding against
 * the real draw size keeps the bitmap at 1:1 instead of guessing.
 */
internal fun artworkSampleSize(path: String, targetPx: Int): Int {
    if (targetPx <= 0) return 1
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeFile(path, bounds) }
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) return 1
    var sample = 1
    while (longest / (sample * 2) >= targetPx) sample *= 2
    return sample
}

@Composable
internal fun rememberArtworkPainter(
    path: String?,
    fallback: Int,
    sampleSize: Int = 1,
    filterQuality: FilterQuality = FilterQuality.Low,
    // Non-zero = pick inSampleSize from the draw size instead of the fixed `sampleSize`.
    targetPx: Int = 0,
): Painter = remember(path, sampleSize, filterQuality, targetPx) {
    path?.let {
        runCatching {
            val options = BitmapFactory.Options().apply {
                inSampleSize = if (targetPx > 0) artworkSampleSize(it, targetPx) else sampleSize
            }
            BitmapFactory.decodeFile(it, options)?.let { image ->
                BitmapPainter(image.asImageBitmap(), filterQuality = filterQuality)
            }
        }.getOrNull()
    }
} ?: painterResource(fallback)
