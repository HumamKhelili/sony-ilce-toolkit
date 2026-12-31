import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:sony_ilce_toolkit/core/channel/camera_event_channel.dart';
import 'package:sony_ilce_toolkit/core/channel/camera_platform_channel.dart';
import 'package:sony_ilce_toolkit/core/logging/app_logger.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_connection_state.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_device.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_firmware.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_payload_catalog.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';

final cameraPlatformChannelProvider = Provider((ref) => CameraPlatformChannel());
final cameraEventChannelProvider = Provider((ref) => CameraEventChannel());

class M1SwitchStatus {
  final String state;
  final String message;
  final String? errorCode;
  final int? deviceId;
  final String? deviceName;
  final int? vendorId;
  final int? productId;
  final int? fileDescriptor;

  const M1SwitchStatus({
    this.state = 'IDLE',
    this.message = 'Idle',
    this.errorCode,
    this.deviceId,
    this.deviceName,
    this.vendorId,
    this.productId,
    this.fileDescriptor,
  });

  bool get isRunning => const {
        'VALIDATING_CAMERA',
        'M1_AUTHENTICATING',
        'WAITING_FOR_MSC_DETACH',
        'WAITING_FOR_SERVICE_MODE',
        'SERVICE_MODE_PERMISSION_PENDING',
        'CONNECTING_SERVICE_MODE',
        'STOPPING_SERVICE_MODE',
        'WAITING_FOR_SERVICE_MODE_DETACH',
        'WAITING_FOR_MSC_RETURN',
        'MSC_PERMISSION_PENDING',
        'CONNECTING_MSC',
      }.contains(state);

  bool get isServiceModeReady => state == 'SERVICE_MODE_READY';
  bool get isNormalUsbModeReady => state == 'NORMAL_USB_MODE_READY';
  bool get isFailed => state == 'FAILED';
  bool get isCancelled => state == 'CANCELLED';

  factory M1SwitchStatus.fromMap(Map<dynamic, dynamic> map) {
    return M1SwitchStatus(
      state: map['state'] as String? ?? 'IDLE',
      message: map['message'] as String? ?? '',
      errorCode: map['errorCode'] as String?,
      deviceId: (map['deviceId'] as num?)?.toInt(),
      deviceName: map['deviceName'] as String?,
      vendorId: (map['vendorId'] as num?)?.toInt(),
      productId: (map['productId'] as num?)?.toInt(),
      fileDescriptor: (map['fileDescriptor'] as num?)?.toInt(),
    );
  }
}

class CameraNotifier extends StateNotifier<CameraConnectionState> {
  final CameraPlatformChannel _platformChannel;
  List<CameraDevice> _detectedDevices = [];

  CameraNotifier(this._platformChannel) : super(const Disconnected());

  List<CameraDevice> get detectedDevices => _detectedDevices;

  Future<void> listDevices() async {
    try {
      AppLogger.i('Enumerating USB devices...');
      final rawDevices = await _platformChannel.listUsbDevices();
      _detectedDevices = rawDevices.map((map) {
        final deviceId = map['deviceId'] as int? ?? 0;
        final name = map['deviceName'] as String? ?? 'Unknown USB Device';
        final vendorId = map['vendorId'] as int? ?? 0;
        final productId = map['productId'] as int? ?? 0;
        final isSony = vendorId == 0x054C; // Sony vendor ID

        return CameraDevice(
          deviceId: deviceId,
          deviceName: name,
          vendorId: vendorId,
          vendorIdHex: '0x${vendorId.toRadixString(16).padLeft(4, '0').toUpperCase()}',
          productId: productId,
          productIdHex: '0x${productId.toRadixString(16).padLeft(4, '0').toUpperCase()}',
          isSonyCamera: isSony,
          hasPermission: map['hasPermission'] as bool? ?? false,
          serialNumber: map['serialNumber'] as String?,
          manufacturerName: map['manufacturerName'] as String? ??
              (isSony ? 'Sony Corporation' : 'Generic'),
          productName: map['productName'] as String? ?? name,
          firmware: const CameraFirmware(
            version: 'Unknown',
            compatibilityStatus: CompatibilityStatus.unknown,
            isVerified: false,
          ),
        );
      }).toList();

      AppLogger.i('Found ${_detectedDevices.length} USB devices.');
      final current = state;
      if (current is Disconnected) {
        // ignore: prefer_const_constructors
        state = Disconnected();
      } else if (current is Connected) {
        state = Connected(
          deviceId: current.deviceId,
          deviceName: current.deviceName,
          vendorId: current.vendorId,
          productId: current.productId,
          fileDescriptor: current.fileDescriptor,
        );
      } else if (current is Connecting) {
        state = Connecting(current.deviceId);
      } else if (current is PermissionPending) {
        state = PermissionPending(current.deviceId);
      } else if (current is ConnectionErrorState) {
        state = ConnectionErrorState(current.code, current.message);
      }
    } catch (e, st) {
      AppLogger.e('Failed to list USB devices', error: e, stackTrace: st);
      state = ConnectionErrorState('LIST_ERROR', e.toString());
    }
  }

  Future<void> connectDevice(CameraDevice device) async {
    if (!device.hasPermission) {
      state = PermissionPending(device.deviceId);
      try {
        final granted = await _platformChannel.requestUsbPermission(device.deviceId);
        if (!granted) {
          state = const ConnectionErrorState(
            'PERMISSION_DENIED',
            'USB access was not granted. Allow access in the Android prompt and try again.',
          );
          return;
        }
      } catch (e) {
        state = ConnectionErrorState('PERMISSION_REQUEST_FAILED', e.toString());
        return;
      }
    }
    await openDevice(device.deviceId);
  }

  Future<void> openDevice(int deviceId) async {
    state = Connecting(deviceId);
    try {
      AppLogger.i('Opening USB device ID: $deviceId');
      final result = await _platformChannel.openUsbDevice(deviceId);
      final success = result['success'] as bool? ?? false;
      if (success) {
        final deviceName = result['deviceName'] as String? ?? 'Sony Alpha Camera';
        final vendorId = result['vendorId'] as int? ?? 0x054C;
        final productId = result['productId'] as int? ?? 0x05DC;
        final fd = result['fileDescriptor'] as int?;

        state = Connected(
          deviceId: deviceId,
          deviceName: deviceName,
          vendorId: vendorId,
          productId: productId,
          fileDescriptor: fd,
        );
        AppLogger.i('Successfully connected to $deviceName (Firmware remains UNKNOWN until verified handshake).');
      } else {
        final errorMsg = result['error'] as String? ?? 'Failed to open USB device';
        state = ConnectionErrorState('OPEN_FAILED', errorMsg);
      }
    } catch (e, st) {
      AppLogger.e('Exception opening USB device', error: e, stackTrace: st);
      state = ConnectionErrorState('EXCEPTION', e.toString());
    }
  }

  Future<void> closeDevice() async {
    try {
      AppLogger.i('Closing USB device connection...');
      await _platformChannel.closeUsbDevice();
      state = const Disconnected();
      AppLogger.i('Device connection closed.');
    } catch (e, st) {
      AppLogger.e('Error closing USB device', error: e, stackTrace: st);
      state = const Disconnected();
    }
  }

  Future<void> checkStatus() async {
    try {
      final status = await _platformChannel.getConnectionStatus();
      final isConnected = status['isConnected'] as bool? ?? false;
      if (!isConnected) {
        if (state is Connected) state = const Disconnected();
        return;
      }
      final deviceId = (status['deviceId'] as num?)?.toInt();
      if (deviceId == null) return;
      state = Connected(
        deviceId: deviceId,
        deviceName: status['deviceName'] as String? ?? 'Sony camera',
        vendorId: (status['vendorId'] as num?)?.toInt() ?? 0,
        productId: (status['productId'] as num?)?.toInt() ?? 0,
        fileDescriptor: (status['fileDescriptor'] as num?)?.toInt(),
      );
    } catch (e) {
      AppLogger.w('Failed to get connection status: $e');
    }
  }

  void applyServiceModeConnected({
    required int deviceId,
    required String deviceName,
    required int vendorId,
    required int productId,
    int? fileDescriptor,
  }) {
    state = Connected(
      deviceId: deviceId,
      deviceName: deviceName,
      vendorId: vendorId,
      productId: productId,
      fileDescriptor: fileDescriptor,
    );
  }

  void applyDisconnected() {
    state = const Disconnected();
  }
}

class M1Notifier extends StateNotifier<M1SwitchStatus> {
  final CameraPlatformChannel _platformChannel;
  final CameraEventChannel _eventChannel;
  final CameraNotifier _cameraNotifier;
  StreamSubscription<dynamic>? _eventSub;

  M1Notifier(this._platformChannel, this._eventChannel, this._cameraNotifier)
      : super(const M1SwitchStatus()) {
    _listenEvents();
    unawaited(syncStatus());
  }

  Future<void> syncStatus() async {
    try {
      final map = await _platformChannel.getM1Status();
      if (mounted && map.isNotEmpty) {
        state = M1SwitchStatus.fromMap(map);
      }
    } catch (e) {
      AppLogger.w('Failed to sync M1 status: $e');
    }
  }

  void _listenEvents() {
    _eventSub = _eventChannel.eventStream.listen(
          (event) {
        if (event is! Map) return;
        final eventName = event['event'] as String?;
        if (eventName == 'm1StateChanged') {
          final next = M1SwitchStatus.fromMap(event);
          if (next.isServiceModeReady && next.deviceId != null) {
            // Publish the new USB identity before notifying M1 listeners. The
            // screen may start M2 immediately when SERVICE_MODE_READY arrives.
            _cameraNotifier.applyServiceModeConnected(
              deviceId: next.deviceId!,
              deviceName: next.deviceName ?? 'Sony Service Mode (0x0336)',
              vendorId: next.vendorId ?? 0x054C,
              productId: next.productId ?? 0x0336,
              fileDescriptor: next.fileDescriptor,
            );
            state = next;
            unawaited(_cameraNotifier.listDevices());
          } else if (next.isNormalUsbModeReady && next.deviceId != null) {
            _cameraNotifier.applyServiceModeConnected(
              deviceId: next.deviceId!,
              deviceName: next.deviceName ?? 'Sony Mass Storage (0x0BFF)',
              vendorId: next.vendorId ?? 0x054C,
              productId: next.productId ?? 0x0BFF,
              fileDescriptor: next.fileDescriptor,
            );
            state = next;
            unawaited(_cameraNotifier.listDevices());
          } else {
            state = next;
          }
        } else if (eventName == 'usbConnectionClosed') {
          if (!state.isRunning) {
            _cameraNotifier.applyDisconnected();
          }
        } else if (eventName == 'usbDeviceAttached' ||
            eventName == 'usbDeviceDetached') {
          if (!state.isRunning) {
            unawaited(_cameraNotifier.listDevices());
          }
        }
      },
      onError: (err) {
        AppLogger.w('USB EventChannel stream error: $err');
      },
    );
  }

  Future<bool> startM1Switch() async {
    try {
      final result = await _platformChannel.startM1Switch();
      return result['accepted'] == true;
    } catch (e, st) {
      AppLogger.e('Failed to start M1 Service Mode switch', error: e, stackTrace: st);
      if (mounted) {
        state = M1SwitchStatus(
          state: 'FAILED',
          message: e.toString(),
          errorCode: 'M1_START_ERROR',
        );
      }
      return false;
    }
  }

  Future<bool> startReturnToNormalUsbMode() async {
    try {
      final result = await _platformChannel.startReturnToNormalUsbMode();
      return result['accepted'] == true;
    } catch (e, st) {
      AppLogger.e('Failed to start Return to Normal USB Mode', error: e, stackTrace: st);
      if (mounted) {
        state = M1SwitchStatus(
          state: 'FAILED',
          message: e.toString(),
          errorCode: 'M1_STOP_ERROR',
        );
      }
      return false;
    }
  }

  Future<void> cancelM1Switch() async {
    try {
      final map = await _platformChannel.cancelM1Switch();
      if (map.isNotEmpty) {
        state = M1SwitchStatus.fromMap(map);
      }
    } catch (e) {
      AppLogger.w('Failed to cancel M1 switch: $e');
    }
  }

  @override
  void dispose() {
    _eventSub?.cancel();
    super.dispose();
  }
}

class M2Notifier extends StateNotifier<M2SessionStatus> {
  final CameraPlatformChannel _platformChannel;
  final CameraEventChannel _eventChannel;
  StreamSubscription<dynamic>? _eventSub;

  M2Notifier(this._platformChannel, this._eventChannel)
      : super(const M2SessionStatus()) {
    _listenEvents();
    unawaited(refreshStatus());
  }

  void _listenEvents() {
    _eventSub = _eventChannel.eventStream.listen(
      (event) {
        if (event is! Map) return;
        if (event['event'] == 'm2StateChanged' && mounted) {
          state = M2SessionStatus.fromMap(event);
        }
      },
      onError: (err) {
        AppLogger.w('M2 EventChannel stream error: $err');
      },
    );
  }

  Future<void> refreshStatus() async {
    try {
      final map = await _platformChannel.getM2Status();
      if (mounted && map.isNotEmpty) {
        state = M2SessionStatus.fromMap(map);
      }
    } catch (e) {
      AppLogger.w('Failed to get M2 status: $e');
    }
  }

  Future<bool> startM2Probe() async {
    try {
      final result = await _platformChannel.startM2Probe();
      return result['accepted'] == true;
    } on PlatformException catch (e, st) {
      AppLogger.w('M2 probe rejected [${e.code}]: ${e.message}');
      if (e.code == 'M2_ALREADY_IN_PROGRESS' || e.code == 'USB_OPERATION_IN_PROGRESS') {
        return false;
      }
      AppLogger.e('Failed to start M2 read-only probe', error: e, stackTrace: st);
      if (mounted) {
        state = M2SessionStatus(
          state: 'FAILED',
          message: e.message ?? e.toString(),
          errorCode: e.code,
        );
      }
      return false;
    } catch (e, st) {
      AppLogger.e('Failed to start M2 read-only probe', error: e, stackTrace: st);
      if (mounted) {
        state = M2SessionStatus(
          state: 'FAILED',
          message: e.toString(),
          errorCode: 'M2_START_ERROR',
        );
      }
      return false;
    }
  }

  Future<void> cancelM2Probe() async {
    try {
      final map = await _platformChannel.cancelM2Probe();
      if (mounted && map.isNotEmpty) {
        state = M2SessionStatus.fromMap(map);
      }
    } catch (e) {
      AppLogger.w('Failed to cancel M2 probe: $e');
    }
  }

  @override
  void dispose() {
    _eventSub?.cancel();
    super.dispose();
  }
}

final cameraProvider = StateNotifierProvider<CameraNotifier, CameraConnectionState>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  return CameraNotifier(platformChannel);
});

final m1StatusProvider = StateNotifierProvider<M1Notifier, M1SwitchStatus>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  final eventChannel = ref.watch(cameraEventChannelProvider);
  final cameraNotifier = ref.watch(cameraProvider.notifier);
  return M1Notifier(platformChannel, eventChannel, cameraNotifier);
});

class M3Notifier extends StateNotifier<M3SessionStatus> {
  final CameraPlatformChannel _platformChannel;
  final CameraEventChannel _eventChannel;
  StreamSubscription<dynamic>? _subscription;

  M3Notifier(this._platformChannel, this._eventChannel)
      : super(const M3SessionStatus()) {
    _listen();
    unawaited(syncStatus());
  }

  void _listen() {
    _subscription = _eventChannel.eventStream.listen(
      (event) {
        if (!mounted || event is! Map) return;
        if (event['event'] != 'm3StateChanged') return;
        state = M3SessionStatus.fromMap(event);
      },
      onError: (Object err) {
        AppLogger.w('M3 event stream error: $err');
      },
    );
  }

  Future<void> syncStatus() async {
    try {
      final map = await _platformChannel.getM3Status();
      if (!mounted || map.isEmpty) return;
      state = M3SessionStatus.fromMap(map);
    } catch (e) {
      AppLogger.w('Failed to sync M3 status: $e');
    }
  }

  Future<bool> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
    bool includeKernelModule = false,
    String? payloadId,
  }) async {
    if (!userConfirmedMutations) {
      return false;
    }
    final frozenPayloadId = payloadId;
    try {
      final res = await _platformChannel.startM3Deploy(
        userConfirmedMutations: true,
        openAfterDeploy: openAfterDeploy,
        includeKernelModule: includeKernelModule,
        payloadId: frozenPayloadId,
      );
      return res['accepted'] == true;
    } on PlatformException catch (e) {
      if (e.code == 'M3_ALREADY_IN_PROGRESS' ||
          e.code == 'USB_OPERATION_IN_PROGRESS') {
        return false;
      }
      if (mounted) {
        final poisoned = e.code == 'POISONED_REBOOT_REQUIRED';
        state = M3SessionStatus(
          state: poisoned ? 'POISONED_REBOOT_REQUIRED' : 'FAILED',
          message: e.message ?? e.code,
          errorCode: e.code,
          poisonedRebootRequired: poisoned,
          munmapSkipped: poisoned,
          payloadId: frozenPayloadId,
        );
      }
      return false;
    } catch (e) {
      if (mounted) {
        state = M3SessionStatus(
          state: 'FAILED',
          message: e.toString(),
          errorCode: 'M3_START_ERROR',
          payloadId: frozenPayloadId,
        );
      }
      return false;
    }
  }

  Future<Map<String, dynamic>> cancelM3Deploy() async {
    try {
      final res = await _platformChannel.cancelM3Deploy();
      return {
        'cancelAccepted': res['cancelAccepted'] == true,
        'cancelMessage': res['cancelMessage'] as String?,
      };
    } catch (e) {
      return {
        'cancelAccepted': false,
        'cancelMessage': e.toString(),
      };
    }
  }

  @override
  void dispose() {
    _subscription?.cancel();
    super.dispose();
  }
}

class M3PayloadSelectionNotifier extends StateNotifier<M3PayloadSelectionState> {
  final CameraPlatformChannel _platformChannel;
  final bool Function() _isDeployRunning;

  M3PayloadSelectionNotifier(
    this._platformChannel, {
    required bool Function() isDeployRunning,
  })  : _isDeployRunning = isDeployRunning,
        super(const M3PayloadSelectionState()) {
    unawaited(refreshCatalogue());
  }

  Future<void> refreshCatalogue() async {
    if (!mounted) return;
    state = state.copyWith(isLoading: true, clearError: true);
    try {
      final raw = await _platformChannel.listM3Payloads();
      final items = raw
          .map(M3PayloadDescriptor.fromMap)
          .where((item) => item.id.isNotEmpty)
          .toList(growable: false);
      if (!mounted) return;
      final selectedStillValid = items.any((item) => item.id == state.selectedPayloadId);
      final nextSelected = selectedStillValid
          ? state.selectedPayloadId
          : (items.any((item) => item.id == kM3DefaultPayloadId)
              ? kM3DefaultPayloadId
              : (items.isNotEmpty ? items.first.id : state.selectedPayloadId));
      state = state.copyWith(
        catalogue: items,
        selectedPayloadId: nextSelected,
        isLoading: false,
        clearError: true,
      );
    } catch (e) {
      if (!mounted) return;
      state = state.copyWith(
        isLoading: false,
        errorMessage: 'Failed to load M3 payload catalogue: $e',
      );
    }
  }

  /// Selects a flavor locally without triggering deployment.
  /// Returns false if a deployment is active or the payloadId is not in the catalogue.
  bool selectPayload(String payloadId) {
    if (_isDeployRunning() || state.catalogue.isEmpty) {
      return false;
    }
    final normalized = payloadId.trim();
    if (normalized.isEmpty) {
      return false;
    }
    if (state.catalogue.isNotEmpty &&
        !state.catalogue.any((item) => item.id == normalized)) {
      return false;
    }
    state = state.copyWith(selectedPayloadId: normalized);
    return true;
  }
}

final m2StatusProvider = StateNotifierProvider<M2Notifier, M2SessionStatus>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  final eventChannel = ref.watch(cameraEventChannelProvider);
  return M2Notifier(platformChannel, eventChannel);
});

final m3StatusProvider = StateNotifierProvider<M3Notifier, M3SessionStatus>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  final eventChannel = ref.watch(cameraEventChannelProvider);
  return M3Notifier(platformChannel, eventChannel);
});

final m3PayloadSelectionProvider =
    StateNotifierProvider<M3PayloadSelectionNotifier, M3PayloadSelectionState>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  return M3PayloadSelectionNotifier(
    platformChannel,
    isDeployRunning: () => ref.read(m3StatusProvider).isRunning,
  );
});
