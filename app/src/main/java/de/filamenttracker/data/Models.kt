package de.filamenttracker.data

data class ShopVariant(
    val id: String,
    val slug: String,
    val product: String,
    val label: String,
    val available: Boolean,
    val quantity: Int?,
    val colorUrl: String? = null,
) {
    val shopUrl: String get() = "https://eu.store.bambulab.com/de/products/$slug?id=$id&skr=yes"
}

data class Sample(
    val time: Long,
    val available: Boolean?,
    val quantity: Int?,
    val error: String? = null,
)

data class Watch(
    val id: String,
    val slug: String,
    val product: String,
    val label: String,
    val enabled: Boolean,
    val samples: List<Sample>,
    val swatch: Swatch? = null,
) {
    val latest: Sample? get() = samples.lastOrNull()
    val shopUrl: String get() = "https://eu.store.bambulab.com/de/products/$slug?id=$id&skr=yes"
}

fun shouldNotify(previous: Boolean?, available: Boolean): Boolean = available && previous != true

data class FilamentFamily(val name: String, val slug: String)

// Single-material EU shop pages only; multi-spool packs, bundles, trial sets and mystery boxes are left out.
val QUICK_FILAMENTS: List<Pair<String, List<FilamentFamily>>> = listOf(
    "PLA" to listOf(
        FilamentFamily("PLA Basic", "pla-basic-filament"),
        FilamentFamily("PLA Matte", "pla-matte"),
        FilamentFamily("PLA Palette", "pla-palette"),
        FilamentFamily("PLA Pure", "pla-pure"),
        FilamentFamily("PLA Basic Gradient", "pla-basic-gradient"),
        FilamentFamily("PLA Silk+", "pla-silk-upgrade"),
        FilamentFamily("PLA Silk Multi-Color", "pla-silk-multi-color"),
        FilamentFamily("PLA Translucent", "pla-translucent"),
        FilamentFamily("PLA Tough+", "pla-tough-upgrade"),
        FilamentFamily("PLA Sparkle", "pla-sparkle"),
        FilamentFamily("PLA Metal", "pla-metal"),
        FilamentFamily("PLA Marble", "pla-marble"),
        FilamentFamily("PLA Galaxy", "pla-galaxy"),
        FilamentFamily("PLA Glow", "pla-glow"),
        FilamentFamily("PLA Wood", "pla-wood"),
        FilamentFamily("PLA Aero", "pla-aero"),
        FilamentFamily("PLA-CF", "pla-cf"),
    ),
    "PETG" to listOf(
        FilamentFamily("PETG Basic", "petg-basic"),
        FilamentFamily("PETG Matte", "petg-matte"),
        FilamentFamily("PETG Translucent", "petg-translucent"),
        FilamentFamily("PETG-CF", "petg-cf"),
    ),
    "TPU" to listOf(
        FilamentFamily("TPU for AMS", "tpu-for-ams"),
        FilamentFamily("TPU 95A HF", "tpu-95a-hf"),
        FilamentFamily("TPU 85A / 90A", "tpu-85a-tpu-90a"),
        FilamentFamily("TPU 75A (2,85 mm)", "tpu-75a-2-85mm"),
    ),
)
