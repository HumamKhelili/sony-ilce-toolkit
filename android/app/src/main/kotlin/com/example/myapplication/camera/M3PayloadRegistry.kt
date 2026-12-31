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

    const val PAYLOAD_ID_V363_FULL = "v363_full"
    const val V363_FULL_SIZE_BYTES = 1_113_712
    const val V363_FULL_SHA256 = "0186E5F591DF13BED4CE9FBE82B039D9ED372AD414B77AC7939078FCE9114F98"

    /**
     * Primary default payload for M3 deployment (v3.6.3 Full payload, physically validated on ILCE-7RM3).
     */
    const val DEFAULT_PAYLOAD_ID = PAYLOAD_ID_V363_FULL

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

    val RELEASE_SETS: Map<String, ReleaseSetSpec> = linkedMapOf(
        RELEASE_V363 to ReleaseSetSpec(
            releaseVersion = RELEASE_V363,
            sourceRepository = SOURCE_REPO,
            sourceCommit = "0579468d6981087d11c5e4468d4e129fd9177eb4",
            kernelModule = V363_KMOD_SPEC,
            lutBundle = DEFAULT_18_LUT_SPEC,
            dualHudPayload = null, // Runtime extraction policy in upstream v3.6.3
        ),
    )

    val FLAVORS: Map<String, PayloadFlavorSpec> = linkedMapOf(
        PAYLOAD_ID_V363_FULL to PayloadFlavorSpec(
            id = PAYLOAD_ID_V363_FULL,
            releaseVersion = RELEASE_V363,
            displayName = "Full (v3.6.3)",
            assetPath = "assets/payloads/demo_native_tab7_ram.so",
            sizeBytes = V363_FULL_SIZE_BYTES,
            sha256Hex = V363_FULL_SHA256,
            buildProfile = "full_upstream_v363",
            // Mirrors the pinned upstream tools/features_manifest.json full profile.
            // The guided Full deployment includes a7r3_fl4.ko + default-18.bin.
            // Dual HUD v2 remains unavailable until the camera-specific runtime payload is staged.
            features = listOf(
                "Dual HUD: electronic level + histogram — camera-specific v2 runtime payload is not staged by this app yet",
                "Playback focus boxes and playback/live-view state",
                "Playback waveform, RGB, vectorscope and false color",
                "Live-view waveform, RGB, vectorscope and false color",
                "Audio-level meter auto-positioning",
                "DISP sidebar state detection",
                "Radial shortcut menu",
                "PC/mobile integration bridge",
                "Touch control for native menus",
                "Multi-touch and swipe gestures",
                "Live-view aspect-ratio masks and recording frame",
                "Custom 3D LUT monitoring and style packs — Full deployment includes a7r3_fl4.ko + the default 18-look pack; extra packs are not imported",
                "14-bit Bulb RAW — Full deployment includes the required kernel module; enable the feature in-camera",
                "RAW-processing bypass controls — Full deployment includes the required kernel module; configure the controls in-camera",
                "Native 4:3 photo aspect ratio — Full deployment includes the required kernel module; enable the feature in-camera",
                "STAPLE subject lock/tracking enhancement — the Full deployment includes a7r3_fl4.ko",
                "5 GHz Wi-Fi hotspot and HD live view",
                "Focus bracketing",
                "Video bitrate, codec, GOP and denoise controls",
                "Rear LCD color calibration",
                "Extended long-exposure shutter intervals — Full deployment includes the required kernel module; enable the feature in-camera",
                "Performance optimizations",
                "Rear LCD 60 fps live view (NTSC) / 50 fps (PAL)",
                "EV dial remapping",
                "In-camera JPEG double exposure",
                "Flash exposure simulation with TTL/HSS retained",
                "Gyroflow 2.0 gyro logs (.AGYR / .GCSV)",
                "Visual-trigger capture (lightning / motion)",
                "White-balance extension pack — Full deployment includes the required kernel module; configure the feature in-camera",
                "USB 3.0 PTP RAW output — Full deployment includes the required kernel module; feature remains off by default",
                "LA-EA5 A-mount AF enhancement — Full deployment includes the required kernel module; feature remains conditional on supported adapter",
                "2×2 pixel binning to 10 MP — off by default",
                "Background FTP upload"
            ),
            description = "Official upstream v3.6.3 Full userspace payload (2-chunk transfer physically validated on ILCE-7RM3 FW 3.10); the Android KMOD + default-LUT deployment path is enabled but awaits physical acceptance.",
            transportMode = PayloadTransportMode.MULTI_CHUNK,
            requiresKernelModule = true,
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
