package dev.hypervivopods.panel.pods

/**
 * vivo / iQOO TWS model registry.
 *
 * Source of truth (allReverse engineered, see work-bt/):
 *  - `tws_config.json` shipped inside the official vivo TWS app: 45 model names, each with
 *    a feature bitmask (noise_reduction / audio_effect / low_latency_gaming / dual_connection
 *    / spatial_audio_3d / find_earphone / touch_operation).
 *  - `VivoConstants.cs` / `VivoModels.cs`: byte-verified GAIA protocol profiles. Voice/battery
 *    frames are always v4; control frames use a per-family GAIA version and a per-family
 *    noise SET (0x0130) suffix (Air3 Pro = v3 + [4,0], TWS 3e = v3 + [3], family = v4 + [3,1]).
 *
 * The previous code treated *every* vivo name as "all features on + single v4 profile", which
 * shows dead toggles on models that lack them (e.g. TWS Air has no ANC) and sends the wrong
 * GAIA version / noise suffix to v3 models (v3 buds ignore the frame → "no effect").
 *
 * NOTE on spatial audio: official flags it for the TWS 5 / Headphones / Buds Clip family. The
 * command (0x0139) is not HCI-captured, but the official app logic is fully reverse-engineered
 * (set_spatial_audio -> cmd 313 -> payload [mode][0][0], mode 0=off/1=fixed/2=head-tracking).
 * Per the user's directive, uncaptured features are implemented from the app logic, so this
 * capability is exposed in DeviceCapabilities for the flagged models.
 */
object VivoModelRegistry {

    private val EMPTY_BYTES = ByteArray(0)

    /** Per-family GAIA framing profile. */
    data class Profile(
        val gaiaVersion: Int,
        /** Suffix appended after the mode byte in a 0x0130 SET frame. */
        val noiseSetSuffix: ByteArray,
        /** Payload for the 0x0230 noise query. Empty for v3 families. */
        val noiseQueryPayload: ByteArray = EMPTY_BYTES,
    )

    val AIR3_PRO = Profile(VivoProtocol.VERSION_V3, byteArrayOf(0x04, 0x00))
    val TWS3E = Profile(VivoProtocol.VERSION_V3, byteArrayOf(0x03))
    val FAMILY_DEFAULT = Profile(VivoProtocol.VERSION_V4, byteArrayOf(0x03, 0x01), byteArrayOf(0x00))

    /** One model's capabilities, derived from the official app's feature bitmask. */
    data class Spec(
        val key: String,
        val label: String,
        val profile: Profile,
        val anc: Boolean,
        val eq: Boolean,
        val game: Boolean,
        val dual: Boolean,
        val find: Boolean,
        val gesture: Boolean,
        val spatial: Boolean,
    )

    /**
     * Models in the official app, keyed by normalized name (lowercase, ASCII letters+digits).
     * "长续航" variants share the same normalized key as their base model and identical
     * capabilities, so they collapse into one entry.
     */
    private val SPECS: List<Spec> = listOf(
        Spec("vivotws1", "vivo TWS 1", FAMILY_DEFAULT, anc = false, eq = false, game = false, dual = false, find = false, gesture = true, spatial = false),
        Spec("vivotwsneo", "vivo TWS Neo", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotws2", "vivo TWS 2", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotws2e", "vivo TWS 2e", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotwsair", "vivo TWS Air", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotwsa1", "vivo TWS A1", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotws3", "vivo TWS 3", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootwsair", "iQOO TWS Air", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotws3pro", "vivo TWS 3 Pro", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotwsairpro", "vivo TWS Air Pro", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotwsa1pro", "vivo TWS A1 Pro", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("iqootwsairpro", "iQOO TWS Air Pro", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotwsx1", "vivo TWS X1", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootws1", "iQOO TWS 1", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotwsair2", "vivo TWS Air2", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotwsa2", "vivo TWS A2", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("iqootwsair2", "iQOO TWS Air2", FAMILY_DEFAULT, anc = false, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotws3e", "vivo TWS 3e", TWS3E, anc = true, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("iqootws1e", "iQOO TWS 1e", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = false, find = true, gesture = true, spatial = false),
        Spec("vivotws4", "vivo TWS 4", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootws2", "iQOO TWS 2", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotws4hifi", "vivo TWS 4 Hi-Fi", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotws3i", "vivo TWS 3i", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootws1i", "iQOO TWS 1i", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotwsa3", "vivo TWS A3", FAMILY_DEFAULT, anc = true, eq = true, game = false, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotwsair3", "vivo TWS Air3", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootwsair3", "iQOO TWS Air3", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotwsa4", "vivo TWS A4", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotwsair3pro", "vivo TWS Air3 Pro", AIR3_PRO, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootwsair3pro", "iQOO TWS Air3 Pro", AIR3_PRO, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotws5", "vivo TWS 5", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = true),
        Spec("vivotws5hifi", "vivo TWS 5 Hi-Fi", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = true),
        Spec("iqootws5", "iQOO TWS 5", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = true),
        Spec("vivotws5i", "vivo TWS 5i", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotwsa5", "vivo TWS A5", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootws5i", "iQOO TWS 5i", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("iqootws5e", "iQOO TWS 5e", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotws5e", "vivo TWS 5e", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
        Spec("vivotws5pro", "vivo TWS 5 Pro", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = true),
        Spec("vivoheadphones", "vivo Headphones", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = true),
        Spec("iqooheadphones", "iQOO Headphones", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = true),
        Spec("vivobudsclip", "vivo Buds Clip", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = true),
        Spec("vivobudsse5anc", "vivo Buds SE 5 ANC", FAMILY_DEFAULT, anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false),
    )

    /** Lowercase + ASCII letters/digits only, matching VivoModels.Normalize in the reference. */
    fun normalize(name: String?): String {
        if (name.isNullOrEmpty()) return ""
        val sb = StringBuilder(name.length)
        for (c in name.lowercase()) {
            if (c in 'a'..'z' || c in '0'..'9') sb.append(c)
        }
        return sb.toString()
    }

    /**
     * Resolve a Bluetooth name to a model spec. Prefers an exact normalized match, then the
     * longest key contained in the name (so "Air3 Pro" wins over "Air3"). Falls back to a
     * permissive family spec for unknown but clearly vivo/iQOO names so future models still
     * get the common feature set instead of nothing.
     */
    fun match(deviceName: String?): Spec? {
        val n = normalize(deviceName)
        if (n.isEmpty()) return null
        SPECS.firstOrNull { it.key == n }?.let { return it }
        val contained = SPECS.filter { n.contains(it.key) }.maxByOrNull { it.key.length }
        if (contained != null) return contained
        if (isFamilyName(n)) return FALLBACK_SPEC
        return null
    }

    /** vivo/iQOO headset name check, broader than the old "vivo + tws/earphone" rule. */
    fun isFamilyName(normalized: String): Boolean {
        if (normalized.isEmpty()) return false
        val isBrand = normalized.startsWith("vivo") || normalized.startsWith("iqoo")
        if (!isBrand) return false
        // Full models, Buds and over-ear Headphones lines all carry one of these tokens.
        return normalized.contains("tws") || normalized.contains("buds") ||
            normalized.contains("headphone") || normalized.contains("earphone") ||
            normalized.contains("air") || normalized.contains("neo")
    }

    fun isVivoName(deviceName: String?): Boolean {
        val n = normalize(deviceName)
        return n.isNotEmpty() && (SPECS.any { n.contains(it.key) } || isFamilyName(n))
    }

    /** Family fallback: modern full-featured buds on the widely-compatible v4 profile. */
    private val FALLBACK_SPEC = Spec(
        key = "", label = "vivo TWS (generic)", profile = FAMILY_DEFAULT,
        anc = true, eq = true, game = true, dual = true, find = true, gesture = true, spatial = false,
    )

    fun profileFor(deviceName: String?): Profile = match(deviceName)?.profile ?: FAMILY_DEFAULT
    fun versionFor(deviceName: String?): Int = profileFor(deviceName).gaiaVersion
    fun noiseSuffixFor(deviceName: String?): ByteArray = profileFor(deviceName).noiseSetSuffix
    fun noiseQueryPayloadFor(deviceName: String?): ByteArray = profileFor(deviceName).noiseQueryPayload

    fun labelFor(deviceName: String?): String = match(deviceName)?.label ?: "vivo TWS"

    /**
     * Models whose official `tws_config.json` has `feature.earphone_monitor != 0`, i.e. the
     * buds expose in-ear detection (0x0103). Taken straight from the shipped config, so the
     * switch is only offered on hardware that actually implements it.
     */
    private val WEAR_MODELS = setOf(
        "vivotws1", "vivotwsneo", "vivotws2", "vivotws3", "vivotws3pro", "vivotws3e",
        "iqootws1", "iqootws1e", "vivotwsx1", "vivotwsairpro", "vivotwsa1pro",
        "iqootwsairpro", "vivotws4", "vivotws4hifi", "iqootws2",
        "vivotwsair3pro", "iqootwsair3pro",
        "vivotws5", "vivotws5hifi", "vivotws5pro", "iqootws5", "vivotws5e", "iqootws5e",
        "vivoheadphones", "iqooheadphones", "vivobudsclip", "vivobudsse5anc",
    )

    /**
     * Models whose official feature mask has `hearing_protection != 0` (0x0152). Newer models
     * encode it as 2 instead of 1, so any non-zero value counts.
     */
    private val HEARING_MODELS = setOf(
        "vivotws4", "vivotws4hifi", "iqootws2", "vivotws3i", "iqootws1i", "vivotwsa3",
        "vivotwsair3", "iqootwsair3", "vivotwsa4",
        "vivotwsair3pro", "iqootwsair3pro",
        "vivotws5", "vivotws5hifi", "vivotws5pro", "iqootws5", "vivotws5i", "vivotwsa5",
        "iqootws5i", "vivotws5e", "iqootws5e",
        "vivoheadphones", "iqooheadphones", "vivobudsclip", "vivobudsse5anc",
    )

    fun supportsWearDetection(key: String?): Boolean = key != null && key in WEAR_MODELS
    fun supportsHearingProtection(key: String?): Boolean = key != null && key in HEARING_MODELS
}
