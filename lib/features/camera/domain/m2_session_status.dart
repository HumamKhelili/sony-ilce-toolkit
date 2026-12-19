import 'camera_firmware.dart';

class M2RuntimeReport {
  final String? modelName;
  final String? modelSource;
  final String? buildNumber;
  final String compatibilityStatus;
  final bool firmwareVerified;
  final int? imElfPid;
  final bool? imElfMatchesDefault158;
  final String? imElfComm;
  final String? imElfExe;
  final String? libcBaseHex;
  final String? libdlBaseHex;
  final Map<String, String> requiredLibsFound;
  final List<String> requiredLibsMissing;
  final bool tmpBtMounted;
  final bool tmpBtIsTmpfs;
  final bool tmpBtDirExists;
  final int? tmpBtAvailKb;
  final String tmpBtRawMounts;
  final Map<String, dynamic>? endpoints;
  final List<String> warnings;

  const M2RuntimeReport({
    this.modelName,
    this.modelSource,
    this.buildNumber,
    this.compatibilityStatus = 'unknown',
    this.firmwareVerified = false,
    this.imElfPid,
    this.imElfMatchesDefault158,
    this.imElfComm,
    this.imElfExe,
    this.libcBaseHex,
    this.libdlBaseHex,
    this.requiredLibsFound = const {},
    this.requiredLibsMissing = const [],
    this.tmpBtMounted = false,
    this.tmpBtIsTmpfs = false,
    this.tmpBtDirExists = false,
    this.tmpBtAvailKb,
    this.tmpBtRawMounts = '',
    this.endpoints,
    this.warnings = const [],
  });

  CompatibilityStatus get parsedCompatibilityStatus {
    switch (compatibilityStatus.toLowerCase()) {
      case 'compatible':
        return CompatibilityStatus.compatible;
      case 'unverified':
        return CompatibilityStatus.unverified;
      case 'incompatible':
        return CompatibilityStatus.incompatible;
      default:
        return CompatibilityStatus.unknown;
    }
  }

  /// Truthful conversion to [CameraFirmware]. Keeps [CameraFirmware.version]
  /// as `'Unknown'` because M2 reads the camera build string, not a marketing
  /// version string.
  CameraFirmware toCameraFirmware() => CameraFirmware(
        version: 'Unknown',
        model: (modelName != null && modelName!.trim().isNotEmpty)
            ? modelName!
            : 'Sony Alpha',
        compatibilityStatus: parsedCompatibilityStatus,
        isVerified: firmwareVerified,
        buildNumber: buildNumber,
      );

  factory M2RuntimeReport.fromMap(Map<dynamic, dynamic> map) {
    return M2RuntimeReport(
      modelName: map['modelName'] as String?,
      modelSource: map['modelSource'] as String?,
      buildNumber: map['buildNumber'] as String?,
      compatibilityStatus: map['compatibilityStatus'] as String? ?? 'unknown',
      firmwareVerified: map['firmwareVerified'] as bool? ?? false,
      imElfPid: (map['imElfPid'] as num?)?.toInt(),
      imElfMatchesDefault158: map['imElfMatchesDefault158'] as bool?,
      imElfComm: map['imElfComm'] as String?,
      imElfExe: map['imElfExe'] as String?,
      libcBaseHex: map['libcBaseHex'] as String?,
      libdlBaseHex: map['libdlBaseHex'] as String?,
      requiredLibsFound: _parseStringMap(map['requiredLibsFound']),
      requiredLibsMissing: _parseStringList(map['requiredLibsMissing']),
      tmpBtMounted: map['tmpBtMounted'] as bool? ?? false,
      tmpBtIsTmpfs: map['tmpBtIsTmpfs'] as bool? ?? false,
      tmpBtDirExists: map['tmpBtDirExists'] as bool? ?? false,
      tmpBtAvailKb: (map['tmpBtAvailKb'] as num?)?.toInt(),
      tmpBtRawMounts: map['tmpBtRawMounts'] as String? ?? '',
      endpoints: _parseDynamicMap(map['endpoints']),
      warnings: _parseStringList(map['warnings']),
    );
  }

  static Map<String, String> _parseStringMap(dynamic raw) {
    if (raw is! Map) return const {};
    final out = <String, String>{};
    raw.forEach((k, v) {
      if (k != null && v != null) {
        out[k.toString()] = v.toString();
      }
    });
    return out;
  }

  static Map<String, dynamic>? _parseDynamicMap(dynamic raw) {
    if (raw is! Map) return null;
    final out = <String, dynamic>{};
    raw.forEach((k, v) {
      if (k != null) {
        out[k.toString()] = v;
      }
    });
    return out;
  }

  static List<String> _parseStringList(dynamic raw) {
    if (raw is! List) return const [];
    return raw.where((e) => e != null).map((e) => e.toString()).toList();
  }
}

class M2SessionStatus {
  final String state;
  final String message;
  final String? errorCode;
  final int? deviceId;
  final String? deviceName;
  final int? vendorId;
  final int? productId;
  final bool terminalAlreadyOpen;
  final bool pingOk;
  final String? pingResponse;
  final M2RuntimeReport? report;

  const M2SessionStatus({
    this.state = 'IDLE',
    this.message = 'Idle',
    this.errorCode,
    this.deviceId,
    this.deviceName,
    this.vendorId,
    this.productId,
    this.terminalAlreadyOpen = false,
    this.pingOk = false,
    this.pingResponse,
    this.report,
  });

  bool get isRunning => const {
        'VALIDATING',
        'PROBING_EXISTING_TERMINAL',
        'AUTHENTICATING',
        'ENABLING_TERMINAL',
        'VERIFYING_PING',
        'INSPECTING_CAMERA',
      }.contains(state);

  bool get isReady => state == 'READY';
  bool get isFailed => state == 'FAILED';
  bool get isCancelled => state == 'CANCELLED';

  factory M2SessionStatus.fromMap(Map<dynamic, dynamic> map) {
    final rawReport = map['report'];
    return M2SessionStatus(
      state: map['state'] as String? ?? 'IDLE',
      message: map['message'] as String? ?? '',
      errorCode: map['errorCode'] as String?,
      deviceId: (map['deviceId'] as num?)?.toInt(),
      deviceName: map['deviceName'] as String?,
      vendorId: (map['vendorId'] as num?)?.toInt(),
      productId: (map['productId'] as num?)?.toInt(),
      terminalAlreadyOpen: map['terminalAlreadyOpen'] as bool? ?? false,
      pingOk: map['pingOk'] as bool? ?? false,
      pingResponse: map['pingResponse'] as String?,
      report: rawReport is Map ? M2RuntimeReport.fromMap(rawReport) : null,
    );
  }
}