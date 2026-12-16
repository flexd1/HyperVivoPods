package dev.hypervivopods.panel.artwork

import android.bluetooth.BluetoothAdapter
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.pods.VivoModelRegistry

/**
 * Resolves vivo/iQOO earbud artwork to the drawables extracted from the official
 * vivotws.apk (see work-bt/extract_vivo_artwork.py).
 *
 * The official app keys artwork by `bitmap_data.file_model` from tws_config.json.
 * Older models and brand-new ones (Headphones / Buds Clip / SE 5 ANC) have no
 * artwork bundled in the APK - the official app downloads those online - so they
 * fall back to the Air3 Pro images, which is far better than the OPPO default.
 *
 * All three artwork consumers (Prefs.ensureVivoArtwork, PodImageProvider,
 * PodImageLoader) go through this single resolver so every UI surface shows the
 * same model-correct picture.
 */
object VivoArtwork {

    data class ResIds(val fileModel: String, val left: Int, val right: Int, val box: Int)

    private val AIR3PRO = ResIds(
        "168",
        R.drawable.vivo_air3pro_left,
        R.drawable.vivo_air3pro_right,
        R.drawable.vivo_air3pro_case,
    )

    /** normalized model name -> bundled artwork file_model (from tws_config.json). */
    private val FILE_MODEL_BY_KEY = mapOf(
        "vivotwsair2" to "100",
        "vivotwsa2" to "104",
        "iqootwsair2" to "108",
        "vivotws3e" to "112",
        "iqootws1e" to "116",
        "vivotws4" to "120",
        "iqootws2" to "124",
        "vivotws4hifi" to "128",
        "vivotws3i" to "132",
        "iqootws1i" to "136",
        "vivotwsa3" to "140",
        "vivotwsair3" to "156",
        "iqootwsair3" to "160",
        "vivotwsa4" to "156",
        "vivotwsair3pro" to "168",
        "iqootwsair3pro" to "172",
        "vivotws5" to "192",
        "vivotws5hifi" to "192",
        "iqootws5" to "200",
        "vivotws5i" to "204",
        "vivotwsa5" to "208",
        "iqootws5i" to "212",
        "iqootws5e" to "220",
        "vivotws5pro" to "256",
    )

    /**
     * Resolve a Bluetooth device name to the official artwork file_model.
     * Exact normalized match first, then longest contained key (for suffixed
     * names like "vivo TWS Air3 Pro 长续航").
     */
    fun fileModelFor(deviceName: String?): String? {
        val n = VivoModelRegistry.normalize(deviceName)
        if (n.isEmpty()) return null
        FILE_MODEL_BY_KEY[n]?.let { return it }
        return FILE_MODEL_BY_KEY.entries
            .filter { n.contains(it.key) }
            .maxByOrNull { it.key.length }
            ?.value
    }

    /** Resolve paired-device name from a Bluetooth address (best effort). */
    fun nameForAddress(address: String): String? = runCatching {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return@runCatching null
        adapter.bondedDevices?.firstOrNull {
            it.address.equals(address, ignoreCase = true)
        }?.name
    }.getOrDefault(null)

    fun resIdsFor(deviceName: String?): ResIds {
        val fm = fileModelFor(deviceName) ?: return AIR3PRO
        return when (fm) {
            "100" -> ResIds(fm, R.drawable.vivo_fm100_left, R.drawable.vivo_fm100_right, R.drawable.vivo_fm100_case)
            "104" -> ResIds(fm, R.drawable.vivo_fm104_left, R.drawable.vivo_fm104_right, R.drawable.vivo_fm104_case)
            "108" -> ResIds(fm, R.drawable.vivo_fm108_left, R.drawable.vivo_fm108_right, R.drawable.vivo_fm108_case)
            "112" -> ResIds(fm, R.drawable.vivo_fm112_left, R.drawable.vivo_fm112_right, R.drawable.vivo_fm112_case)
            "116" -> ResIds(fm, R.drawable.vivo_fm116_left, R.drawable.vivo_fm116_right, R.drawable.vivo_fm116_case)
            "120" -> ResIds(fm, R.drawable.vivo_fm120_left, R.drawable.vivo_fm120_right, R.drawable.vivo_fm120_case)
            "124" -> ResIds(fm, R.drawable.vivo_fm124_left, R.drawable.vivo_fm124_right, R.drawable.vivo_fm124_case)
            "128" -> ResIds(fm, R.drawable.vivo_fm128_left, R.drawable.vivo_fm128_right, R.drawable.vivo_fm128_case)
            "132" -> ResIds(fm, R.drawable.vivo_fm132_left, R.drawable.vivo_fm132_right, R.drawable.vivo_fm132_case)
            "136" -> ResIds(fm, R.drawable.vivo_fm136_left, R.drawable.vivo_fm136_right, R.drawable.vivo_fm136_case)
            "140" -> ResIds(fm, R.drawable.vivo_fm140_left, R.drawable.vivo_fm140_right, R.drawable.vivo_fm140_case)
            "156" -> ResIds(fm, R.drawable.vivo_fm156_left, R.drawable.vivo_fm156_right, R.drawable.vivo_fm156_case)
            "160" -> ResIds(fm, R.drawable.vivo_fm160_left, R.drawable.vivo_fm160_right, R.drawable.vivo_fm160_case)
            "168" -> ResIds(fm, R.drawable.vivo_fm168_left, R.drawable.vivo_fm168_right, R.drawable.vivo_fm168_case)
            "172" -> ResIds(fm, R.drawable.vivo_fm172_left, R.drawable.vivo_fm172_right, R.drawable.vivo_fm172_case)
            "192" -> ResIds(fm, R.drawable.vivo_fm192_left, R.drawable.vivo_fm192_right, R.drawable.vivo_fm192_case)
            "200" -> ResIds(fm, R.drawable.vivo_fm200_left, R.drawable.vivo_fm200_right, R.drawable.vivo_fm200_case)
            "204" -> ResIds(fm, R.drawable.vivo_fm204_left, R.drawable.vivo_fm204_right, R.drawable.vivo_fm204_case)
            "208" -> ResIds(fm, R.drawable.vivo_fm208_left, R.drawable.vivo_fm208_right, R.drawable.vivo_fm208_case)
            "212" -> ResIds(fm, R.drawable.vivo_fm212_left, R.drawable.vivo_fm212_right, R.drawable.vivo_fm212_case)
            "220" -> ResIds(fm, R.drawable.vivo_fm220_left, R.drawable.vivo_fm220_right, R.drawable.vivo_fm220_case)
            "256" -> ResIds(fm, R.drawable.vivo_fm256_left, R.drawable.vivo_fm256_right, R.drawable.vivo_fm256_case)
            else -> AIR3PRO
        }
    }
}
