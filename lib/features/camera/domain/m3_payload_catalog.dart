const String kM3DefaultPayloadId = 'legacy_en';

/// Read-only descriptor mirroring Kotlin `M3PayloadRegistry.ResolvedPayloadBundle.toCatalogueMap()`.
/// Authoritative validation and release-set pairing always happen natively in Kotlin.
class M3PayloadDescriptor {
  final String id;
  final String releaseVersion;
  final String displayName;
  final int sizeBytes;
  final String sha256;
  final String buildProfile;
  final List<String> features;
  final String description;
  final String transportMode;
  final bool requiresKernelModule;
  final bool kernelModuleAvailable;
  final int? kernelModuleSizeBytes;
  final bool lutBundleAvailable;
  final bool dualHudAvailable;
  final String compatibility;
  final String validationStatus;

  const M3PayloadDescriptor({
    required this.id,
    required this.releaseVersion,
    required this.displayName,
    required this.sizeBytes,
    required this.sha256,
    required this.buildProfile,
    required this.features,
    required this.description,
    required this.transportMode,
    required this.requiresKernelModule,
    required this.kernelModuleAvailable,
    this.kernelModuleSizeBytes,
    required this.lutBundleAvailable,
    required this.dualHudAvailable,
    required this.compatibility,
    required this.validationStatus,
  });

  bool get isMultiChunk => transportMode == 'MULTI_CHUNK';
  bool get isPhysicallyValidated => validationStatus == 'PHYSICALLY_VALIDATED';

  factory M3PayloadDescriptor.fromMap(Map<dynamic, dynamic> map) {
    final rawFeatures = map['features'];
    return M3PayloadDescriptor(
      id: map['id'] as String? ?? '',
      releaseVersion: map['releaseVersion'] as String? ?? '',
      displayName: map['displayName'] as String? ?? '',
      sizeBytes: (map['sizeBytes'] as num?)?.toInt() ?? 0,
      sha256: map['sha256'] as String? ?? '',
      buildProfile: map['buildProfile'] as String? ?? '',
      features: rawFeatures is List
          ? rawFeatures.where((e) => e != null).map((e) => e.toString()).toList()
          : const <String>[],
      description: map['description'] as String? ?? '',
      transportMode: map['transportMode'] as String? ?? 'SINGLE_CHUNK',
      requiresKernelModule: map['requiresKernelModule'] as bool? ?? false,
      kernelModuleAvailable: map['kernelModuleAvailable'] as bool? ?? false,
      kernelModuleSizeBytes: (map['kernelModuleSizeBytes'] as num?)?.toInt(),
      lutBundleAvailable: map['lutBundleAvailable'] as bool? ?? false,
      dualHudAvailable: map['dualHudAvailable'] as bool? ?? false,
      compatibility: map['compatibility'] as String? ?? '',
      validationStatus: map['validationStatus'] as String? ?? 'BUNDLED_NOT_CAMERA_TESTED',
    );
  }
}

class M3PayloadSelectionState {
  final List<M3PayloadDescriptor> catalogue;
  final String selectedPayloadId;
  final bool isLoading;
  final String? errorMessage;

  const M3PayloadSelectionState({
    this.catalogue = const [],
    this.selectedPayloadId = kM3DefaultPayloadId,
    this.isLoading = false,
    this.errorMessage,
  });

  M3PayloadDescriptor? get selectedDescriptor {
    for (final item in catalogue) {
      if (item.id == selectedPayloadId) return item;
    }
    return null;
  }

  M3PayloadSelectionState copyWith({
    List<M3PayloadDescriptor>? catalogue,
    String? selectedPayloadId,
    bool? isLoading,
    String? errorMessage,
    bool clearError = false,
  }) {
    return M3PayloadSelectionState(
      catalogue: catalogue ?? this.catalogue,
      selectedPayloadId: selectedPayloadId ?? this.selectedPayloadId,
      isLoading: isLoading ?? this.isLoading,
      errorMessage: clearError ? null : (errorMessage ?? this.errorMessage),
    );
  }
}
