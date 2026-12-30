import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';

const String kM3PayloadAssetName = 'demo_native_tab7_ram_en.so';
const int kM3PayloadSizeBytes = 469500;
const String kM3PayloadSourceCommit = '14108e6';

bool isM2ReadyForM3(M2SessionStatus m2) {
  final report = m2.report;
  if (!m2.isReady || !m2.pingOk || report == null) {
    return false;
  }
  final model = report.modelName?.trim().toUpperCase() ?? '';
  final compat = report.compatibilityStatus.trim().toLowerCase();
  return model == 'ILCE-7RM3' &&
      compat == 'compatible' &&
      report.firmwareVerified;
}

class M3SessionStatus {
  final String state;
  final String message;
  final String? errorCode;
  final int? deviceId;
  final String? slotPath;
  final int? pid;
  final String? dlopenHandleHex;
  final String? dlerrorPtrHex;
  final String? dlerrorText;
  final String? addonLogTail;
  final List<String> warnings;
  final bool poisonedRebootRequired;
  final bool munmapSkipped;
  final bool cancelAllowed;
  final bool openAfterDeploy;
  final String? payloadId;
  final String? releaseVersion;

  const M3SessionStatus({
    this.state = 'IDLE',
    this.message = 'Idle',
    this.errorCode,
    this.deviceId,
    this.slotPath,
    this.pid,
    this.dlopenHandleHex,
    this.dlerrorPtrHex,
    this.dlerrorText,
    this.addonLogTail,
    this.warnings = const [],
    this.poisonedRebootRequired = false,
    this.munmapSkipped = false,
    this.cancelAllowed = false,
    this.openAfterDeploy = false,
    this.payloadId,
    this.releaseVersion,
  });

  static const Set<String> _runningStates = {
    'VALIDATING_LOCAL_SO',
    'PREPARING_TMPBT',
    'LOADING_KERNEL_MODULE',
    'VERIFYING_TARGET_PROCESS',
    'UPLOADING_HELPERS',
    'UPLOADING_PAYLOAD',
    'ALLOCATING_STUB_PAGE',
    'WRITING_STUB',
    'FLUSHING_ICACHE',
    'CALLING_DLOPEN',
    'VERIFYING_HANDLE',
    'CLEANING_STUB_PAGE',
    'READING_LOG',
  };

  bool get isRunning => _runningStates.contains(state);
  bool get isLoaded => state == 'M3_LOADED';
  bool get isFailed => state == 'FAILED';
  bool get isCancelled => state == 'CANCELLED';
  bool get isPoisonedRebootRequired =>
      poisonedRebootRequired || state == 'POISONED_REBOOT_REQUIRED';

  factory M3SessionStatus.fromMap(Map<dynamic, dynamic> map) {
    final rawWarnings = map['warnings'];
    return M3SessionStatus(
      state: map['state'] as String? ?? 'IDLE',
      message: map['message'] as String? ?? '',
      errorCode: map['errorCode'] as String?,
      deviceId: (map['deviceId'] as num?)?.toInt(),
      slotPath: map['slotPath'] as String?,
      pid: (map['pid'] as num?)?.toInt(),
      dlopenHandleHex: map['dlopenHandleHex'] as String?,
      dlerrorPtrHex: map['dlerrorPtrHex'] as String?,
      dlerrorText: map['dlerrorText'] as String?,
      addonLogTail: map['addonLogTail'] as String?,
      warnings: rawWarnings is List
          ? rawWarnings.where((e) => e != null).map((e) => e.toString()).toList()
          : const <String>[],
      poisonedRebootRequired: map['poisonedRebootRequired'] as bool? ?? false,
      munmapSkipped: map['munmapSkipped'] as bool? ?? false,
      cancelAllowed: map['cancelAllowed'] as bool? ?? false,
      openAfterDeploy: map['openAfterDeploy'] as bool? ?? false,
      payloadId: map['payloadId'] as String?,
      releaseVersion: map['releaseVersion'] as String?,
    );
  }
}
