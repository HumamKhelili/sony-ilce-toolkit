/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * M3.6 Phase 2: Authoritative native release-set & payload flavor registry.
 *
 * Single source of truth for allowlisted payload IDs, release-set pairing,
 * expected sizes, SHA-256 digests, and kernel module vermagic checks.
 * Caller-supplied paths, sizes, or hashes are never trusted.
 */
package com.example.myapplication.camera

enum class PayloadTransportMode {
    SINGLE_CHUNK,
    MULTI_CHUNK,
}

enum class PayloadValidationStatus {
    BUNDLED_NOT_CAMERA_TESTED,
    PHYSICALLY_VALIDATED,
}

data class SupportingAssetSpec(
    val assetPath: String,
    val sizeBytes: Int,
    val sha256Hex: String,
    val vermagic: String? = null,
)

data class ReleaseSetSpec(
    val releaseVersion: String,
    val sourceRepository: String,
    val sourceCommit: String,
    val kernelModule: SupportingAssetSpec?,
    val lutBundle: SupportingAssetSpec?,
    val dualHudPayload: SupportingAssetSpec?,
)

data class PayloadFlavorSpec(
    val id: String,
    val releaseVersion: String,
    val displayName: String,
    val assetPath: String,
    val sizeBytes: Int,
    val sha256Hex: String,
    val buildProfile: String,
    val features: List<String>,
    val description: String,
    val transportMode: PayloadTransportMode,
    val requiresKernelModule: Boolean,
    val compatibility: String,
    val validationStatus: PayloadValidationStatus,
)

data class ResolvedPayloadBundle(
    val flavor: PayloadFlavorSpec,
    val releaseSet: ReleaseSetSpec,
) {
    fun toCatalogueMap(): Map<String, Any?> = mapOf(
        "id" to flavor.id,
        "releaseVersion" to flavor.releaseVersion,
        "displayName" to flavor.displayName,
        "sizeBytes" to flavor.sizeBytes,
        "sha256" to flavor.sha256Hex,
        "buildProfile" to flavor.buildProfile,
        "features" to flavor.features,
        "description" to flavor.description,
        "transportMode" to flavor.transportMode.name,
        "requiresKernelModule" to flavor.requiresKernelModule,
        "kernelModuleAvailable" to (releaseSet.kernelModule != null),
        "kernelModuleSizeBytes" to releaseSet.kernelModule?.sizeBytes,
        "lutBundleAvailable" to (releaseSet.lutBundle != null),
        "dualHudAvailable" to (releaseSet.dualHudPayload != null),
        "compatibility" to flavor.compatibility,
        "validationStatus" to flavor.validationStatus.name,
    )
}

object M3PayloadRegistry {
    const val RELEASE_V363 = "v3.6.3"
    const val RELEASE_LEGACY_310 = "legacy_3_10"

    const val PAYLOAD_ID_V363_FULL = "v363_full"
    const val PAYLOAD_ID_LEGACY_EN = "legacy_en"

    /**
     * Conservative default retained during M3.6 migration until v363_full
     * passes Phase 6 physical validation on ILCE-7RM3.
     */
    const val DEFAULT_PAYLOAD_ID = PAYLOAD_ID_LEGACY_EN

    private const val SOURCE_REPO = "Kevin2651486613/a7r3-ram-extension-menu"

    val V363_KMOD_SPEC = SupportingAssetSpec(
        assetPath = "assets/payloads/a7r3_fl4.ko",
        sizeBytes = 51_088,
        sha256Hex = "9338EA669D66CE34132180009C6F2B6CC752115624C1BB97AEBC70BC01565513",
        vermagic = "3.0.27_nl-rt106+ SMP preempt mod_unload ARMv7",
    )

    val DEFAULT_18_LUT_SPEC = SupportingAssetSpec(
        assetPath = "assets/payloads/default-18.bin",
        sizeBytes = 38_832,
        sha256Hex = "10324993F97FBACF9772739EB8AFB8AC84BBD7F244BB5510AC8B588D3D13484F",
    )

    val LEGACY_DUAL_HUD_SPEC = SupportingAssetSpec(
        assetPath = "assets/payloads/dual_hud_payload.bin",
        sizeBytes = 2_392,
        sha256Hex = "9F3218D5231A5B78FA5CFB8976DB480B2527E5E919CF2D6AE4AE13B064EC4BC1",
    )

    val RELEASE_SETS: Map<String, ReleaseSetSpec> = linkedMapOf(
        RELEASE_V363 to ReleaseSetSpec(
            releaseVersion = RELEASE_V363,
            sourceRepository = SOURCE_REPO,
            sourceCommit = "0579468d6981087d11c5e4468d4e129fd9177eb4",
            kernelModule = V363_KMOD_SPEC,
            lutBundle = DEFAULT_18_LUT_SPEC,
            dualHudPayload = null, // Runtime extraction policy in upstream v3.6.3
        ),
        RELEASE_LEGACY_310 to ReleaseSetSpec(
            releaseVersion = RELEASE_LEGACY_310,
            sourceRepository = SOURCE_REPO,
            sourceCommit = "14108e6af05f4d2362d2b538cb6fdc114e3b24c3",
            // Old 40,800 B a7r3_fl4.ko was replaced in-place by v3.6.3 (51,088 B) in 6132d46.
            // Keep null so legacy_en can never be paired with the v3.6.3 kernel module.
            kernelModule = null,
            lutBundle = DEFAULT_18_LUT_SPEC,
            dualHudPayload = LEGACY_DUAL_HUD_SPEC,
        ),
    )

    val FLAVORS: Map<String, PayloadFlavorSpec> = linkedMapOf(
        PAYLOAD_ID_V363_FULL to PayloadFlavorSpec(
            id = PAYLOAD_ID_V363_FULL,
            releaseVersion = RELEASE_V363,
            displayName = "Full (v3.6.3)",
            assetPath = "assets/payloads/demo_native_tab7_ram.so",
            sizeBytes = 1_113_712,
            sha256Hex = "0186E5F591DF13BED4CE9FBE82B039D9ED372AD414B77AC7939078FCE9114F98",
            buildProfile = "full_upstream_v363",
            features = listOf("upstream_v363_full", "i18n_en_zh", "usb_raw_out_default_off"),
            description = "Official upstream v3.6.3 prebuilt Full payload (2-chunk Senser transfer; EN/ZH).",
            transportMode = PayloadTransportMode.MULTI_CHUNK,
            requiresKernelModule = false,
            compatibility = "ILCE-7RM3 (FW 3.10)",
            validationStatus = PayloadValidationStatus.BUNDLED_NOT_CAMERA_TESTED,
        ),
        PAYLOAD_ID_LEGACY_EN to PayloadFlavorSpec(
            id = PAYLOAD_ID_LEGACY_EN,
            releaseVersion = RELEASE_LEGACY_310,
            displayName = "Legacy EN (M3 v1)",
            assetPath = "assets/payloads/demo_native_tab7_ram_en.so",
            sizeBytes = 469_500,
            sha256Hex = "5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A",
            buildProfile = "legacy_en_ram_v1",
            features = listOf("english_ui", "ram_extension_menu_v1"),
            description = "Legacy M3 v1 baseline payload (single-chunk; physically validated on ILCE-7RM3 FW 3.10).",
            transportMode = PayloadTransportMode.SINGLE_CHUNK,
            requiresKernelModule = false,
            compatibility = "ILCE-7RM3 (FW 3.10)",
            validationStatus = PayloadValidationStatus.PHYSICALLY_VALIDATED,
        ),
    )

    fun resolve(payloadId: String?): ResolvedPayloadBundle {
        val id = payloadId?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_PAYLOAD_ID
        val flavor = FLAVORS[id]
            ?: throw M3ValidationException(
                "UNKNOWN_PAYLOAD_ID",
                "Unknown or disallowed payloadId '$id'",
            )
        val releaseSet = RELEASE_SETS[flavor.releaseVersion]
            ?: throw M3ValidationException(
                "RELEASE_SET_MISMATCH",
                "Payload '$id' references unknown release set '${flavor.releaseVersion}'",
            )
        return ResolvedPayloadBundle(flavor = flavor, releaseSet = releaseSet)
    }

    fun requireKernelModuleSpec(bundle: ResolvedPayloadBundle): SupportingAssetSpec {
        return bundle.releaseSet.kernelModule
            ?: throw M3ValidationException(
                "KMOD_UNAVAILABLE_FOR_RELEASE_SET",
                "Kernel module loading is unavailable for release set '${bundle.releaseSet.releaseVersion}' (preventing cross-version pairing).",
            )
    }

    fun listCatalogue(): List<ResolvedPayloadBundle> =
        FLAVORS.keys.map { resolve(it) }
}
