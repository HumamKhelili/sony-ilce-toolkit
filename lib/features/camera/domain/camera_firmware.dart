enum CompatibilityStatus {
  unknown,
  unverified,
  compatible,
  incompatible,
}

class CameraFirmware {
  final String version;
  final String model;
  final CompatibilityStatus compatibilityStatus;
  final bool isVerified;
  final String? buildNumber;

  const CameraFirmware({
    this.version = 'Unknown',
    this.model = 'Sony Alpha',
    this.compatibilityStatus = CompatibilityStatus.unknown,
    this.isVerified = false,
    this.buildNumber,
  });

  factory CameraFirmware.unknown() => const CameraFirmware(
        version: 'Unknown',
        compatibilityStatus: CompatibilityStatus.unknown,
        isVerified: false,
      );
}
