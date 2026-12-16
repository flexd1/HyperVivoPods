package dev.hypervivopods.panel.artwork

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.bluetooth.isVivoEarphoneName

object PodImageLoader {
    private const val MODULE_PACKAGE = "dev.hypervivopods.panel"
    private const val VIVO_ARTWORK_ADDRESSES_KEY = "vivo_artwork_addresses"

    /**
     * Whether [address] is a vivo/iQOO bud. The marker written by the bluetooth hook process
     * is preferred, but that process only holds a read-only remote SharedPreferences proxy, so
     * the marker often never lands. Fall back to resolving the paired device name directly.
     */
    private fun isVivoAddress(context: Context, prefs: SharedPreferences, address: String): Boolean {
        val marked = prefs.getString(VIVO_ARTWORK_ADDRESSES_KEY, "").orEmpty()
            .split(',').any { it.equals(address, ignoreCase = true) }
        if (marked) return true
        val byName = runCatching {
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: return@runCatching false
            val name = adapter.bondedDevices?.firstOrNull {
                it.address.equals(address, ignoreCase = true)
            }?.name
            isVivoEarphoneName(name)
        }.getOrDefault(false)
        return byName
    }

    private fun vivoFallbackResId(
        context: Context,
        prefs: SharedPreferences,
        address: String,
        resource: PodImageResource,
    ): Int {
        val name = VivoArtwork.nameForAddress(address)
            ?: PodImagePrefs.find(prefs, address)?.name
        val artwork = VivoArtwork.resIdsFor(name)
        return when (resource) {
            PodImageResource.LEFT -> artwork.left
            PodImageResource.RIGHT -> artwork.right
            PodImageResource.BOX -> artwork.box
        }
    }

    fun loadBitmap(
        context: Context,
        prefs: SharedPreferences,
        address: String,
        resource: PodImageResource,
        fallbackResId: Int,
    ): Bitmap? {
        val earphone = runCatching { PodImagePrefs.find(prefs, address) }.getOrNull()
        val custom = runCatching {
            earphone?.imageUri(resource)?.let { uri -> decodeUri(context, uri) }
        }.getOrNull()
        if (custom != null) {
            //android.util.Log.d("HyperVivoPods-PodImage", "loaded custom $resource for ${earphone?.address}")
            return custom
        }

        val moduleContext = runCatching {
            context.createPackageContext(MODULE_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull() ?: return null
        val effectiveFallback = if (isVivoAddress(context, prefs, address))
            vivoFallbackResId(context, prefs, address, resource) else fallbackResId
        return BitmapFactory.decodeResource(moduleContext.resources, effectiveFallback)
    }

    fun loadBitmapWithCustomFallback(
        context: Context,
        prefs: SharedPreferences,
        address: String,
        resource: PodImageResource,
        customFallbackResource: PodImageResource,
        fallbackResId: Int,
    ): Bitmap? {
        val earphone = runCatching { PodImagePrefs.find(prefs, address) }.getOrNull()
        val custom = runCatching {
            earphone?.imageUri(resource)?.let { uri -> decodeUri(context, uri) }
                ?: earphone?.imageUri(customFallbackResource)?.let { uri -> decodeUri(context, uri) }
        }.getOrNull()
        if (custom != null) {
            //android.util.Log.d("HyperVivoPods-PodImage", "loaded custom $resource for ${earphone?.address}")
            return custom
        }

        val moduleContext = runCatching {
            context.createPackageContext(MODULE_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull() ?: return null
        val effectiveFallback = if (isVivoAddress(context, prefs, address))
            vivoFallbackResId(context, prefs, address, resource) else fallbackResId
        return BitmapFactory.decodeResource(moduleContext.resources, effectiveFallback)
    }

    fun loadBoxBitmap(context: Context, prefs: SharedPreferences, address: String): Bitmap? {
        return loadBitmap(context, prefs, address, PodImageResource.BOX, R.drawable.img_box)
    }


    fun loadIslandLeftBitmap(context: Context, prefs: SharedPreferences, address: String): Bitmap? {
        return loadBitmapWithCustomFallback(
            context = context,
            prefs = prefs,
            address = address,
            resource = PodImageResource.LEFT,
            customFallbackResource = PodImageResource.BOX,
            fallbackResId = R.drawable.img_left,
        )
    }

    fun loadIslandRightBitmap(context: Context, prefs: SharedPreferences, address: String): Bitmap? {
        return loadBitmapWithCustomFallback(
            context = context,
            prefs = prefs,
            address = address,
            resource = PodImageResource.RIGHT,
            customFallbackResource = PodImageResource.BOX,
            fallbackResId = R.drawable.img_right,
        )
    }

    private fun decodeUri(context: Context, uri: android.net.Uri): Bitmap? {
        return runCatching {
            context.contentResolver.openInputStream(uri).use { input ->
                input?.let { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()
    }
}
