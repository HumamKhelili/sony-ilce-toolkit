import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:sony_ilce_toolkit/core/channel/camera_event_channel.dart';
import 'package:sony_ilce_toolkit/core/channel/camera_platform_channel.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_connection_screen.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';

class _FakePlatformChannel implements CameraPlatformChannel {
  List<Map<dynamic, dynamic>> devices = [];
  Map<dynamic, dynamic> initialM2Status = {};
  Map<dynamic, dynamic> initialM3Status = {};
  Map<dynamic, dynamic> cancelM3Response = {'cancelAccepted': true};
  int startM3Calls = 0;
  int returnToNormalCalls = 0;
  String? lastPayloadId;
  List<Map<dynamic, dynamic>> payloadCatalogue = _sampleNativeCatalogue();
  Map<dynamic, dynamic> connectionStatus = {
    'isConnected': true,
    'deviceId': 2001,
    'deviceName': 'Sony Service Mode',
    'vendorId': 0x054C,
    'productId': 0x0336,
    'fileDescriptor': 42,
  };
  bool? lastConfirmed;
  bool? lastOpenAfterDeploy;
  bool? lastIncludeKernelModule;
  Object? startM3Error;
  int cancelM3Calls = 0;

  @override
  Future<bool> requestUsbPermission(int deviceId) async => true;

  @override
  Future<List<Map<dynamic, dynamic>>> listUsbDevices() async => devices;

  @override
  Future<Map<dynamic, dynamic>> openUsbDevice(int deviceId) async => {
        'success': true,
        'deviceId': deviceId,
        'deviceName': 'Sony Service Mode',
        'vendorId': 0x054C,
        'productId': 0x0336,
        'fileDescriptor': 42,
      };

  @override
  Future<Map<dynamic, dynamic>> closeUsbDevice() async => {'success': true};

  @override
  Future<bool> isUsbOperationBusy() async => false;

  @override
  Future<Map<dynamic, dynamic>> getConnectionStatus() async => connectionStatus;

  @override
  Future<Map<dynamic, dynamic>> getPlatformInfo() async => {};

  @override
  Future<Map<dynamic, dynamic>> startM1Switch() async => {'accepted': true};

  @override
  Future<Map<dynamic, dynamic>> startReturnToNormalUsbMode() async {
    returnToNormalCalls++;
    return {'accepted': true, 'state': 'STOPPING_SERVICE_MODE'};
  }

  @override
  Future<Map<dynamic, dynamic>> cancelM1Switch() async => {};

  @override
  Future<Map<dynamic, dynamic>> getM1Status() async => {};

  @override
  Future<Map<dynamic, dynamic>> startM2Probe() async => {'accepted': true};

  @override
  Future<Map<dynamic, dynamic>> cancelM2Probe() async => {};

  @override
  Future<Map<dynamic, dynamic>> getM2Status() async => initialM2Status;

  @override
  Future<Map<dynamic, dynamic>> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
    bool includeKernelModule = false,
    String? payloadId,
  }) async {
    startM3Calls++;
    lastConfirmed = userConfirmedMutations;
    lastOpenAfterDeploy = openAfterDeploy;
    lastIncludeKernelModule = includeKernelModule;
    lastPayloadId = payloadId;
    final err = startM3Error;
    if (err != null) throw err;
    return {'accepted': true, 'state': 'VALIDATING_LOCAL_SO'};
  }

  @override
  Future<List<Map<dynamic, dynamic>>> listM3Payloads() async => payloadCatalogue;

  @override
  Future<Map<dynamic, dynamic>> cancelM3Deploy() async {
    cancelM3Calls++;
    return cancelM3Response;
  }

  @override
  Future<Map<dynamic, dynamic>> getM3Status() async => initialM3Status;
}

class _FakeEventChannel implements CameraEventChannel {
  final StreamController<dynamic> controller =
      StreamController<dynamic>.broadcast();

  @override
  Stream<dynamic> get eventStream => controller.stream;

  Future<void> close() => controller.close();
}

Map<String, dynamic> _readyM2Status({
  String modelName = 'ILCE-7RM3',
  String compat = 'compatible',
  bool fwVerified = true,
  bool pingOk = true,
}) =>
    {
      'state': 'READY',
      'message': 'M2 ready',
      'deviceId': 2001,
      'vendorId': 0x054C,
      'productId': 0x0336,
      'pingOk': pingOk,
      'report': {
        'modelName': modelName,
        'compatibilityStatus': compat,
        'firmwareVerified': fwVerified,
        'imElfPid': 158,
      },
    };

List<Map<dynamic, dynamic>> _sampleNativeCatalogue() => [
      {
        'id': 'v363_full',
        'releaseVersion': 'v3.6.3',
        'displayName': 'Full (v3.6.3)',
        'sizeBytes': 1113712,
        'sha256': '0186E5F591DF13BED4CE9FBE82B039D9ED372AD414B77AC7939078FCE9114F98',
        'buildProfile': 'full_upstream_v363',
'features': [
          "Dual HUD: electronic level + histogram",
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
          "Custom 3D LUT monitoring and style packs — requires optional kernel module",
          "14-bit Bulb RAW — requires optional kernel module",
          "RAW-processing bypass controls — requires optional kernel module",
          "Native 4:3 photo aspect ratio — requires optional kernel module",
          "STAPLE subject lock/tracking enhancement",
          "5 GHz Wi-Fi hotspot and HD live view",
          "Focus bracketing",
          "Video bitrate, codec, GOP and denoise controls",
          "Rear LCD color calibration",
          "Extended long-exposure shutter intervals — requires optional kernel module",
          "Performance optimizations",
          "Rear LCD 60 fps live view (NTSC) / 50 fps (PAL)",
          "EV dial remapping",
          "In-camera JPEG double exposure",
          "Flash exposure simulation with TTL/HSS retained",
          "Gyroflow 2.0 gyro logs (.AGYR / .GCSV)",
          "Visual-trigger capture (lightning / motion)",
          "White-balance extension pack — requires optional kernel module",
          "USB 3.0 PTP RAW output — requires optional kernel module; off by default",
          "LA-EA5 A-mount AF enhancement — requires optional kernel module",
          "2×2 pixel binning to 10 MP — off by default",
          "Background FTP upload"
        ],
        'description': 'Official upstream v3.6.3 Full payload.',
        'transportMode': 'MULTI_CHUNK',
        'requiresKernelModule': false,
        'kernelModuleAvailable': true,
        'kernelModuleSizeBytes': 51088,
        'lutBundleAvailable': true,
        'dualHudAvailable': false,
        'compatibility': 'ILCE-7RM3 (FW 3.10)',
        'validationStatus': 'PHYSICALLY_VALIDATED',
      },
    ];

void main() {
  test('isM2ReadyForM3 enforces ILCE-7RM3, compatible, firmwareVerified, and PING OK', () {
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status())), isTrue);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(modelName: 'ILCE-7M3'))), isFalse);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(compat: 'unknown'))), isFalse);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(fwVerified: false))), isFalse);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(pingOk: false))), isFalse);
  });

  test('M3SessionStatus parses loaded and poisoned snapshots truthfully', () {
    final loaded = M3SessionStatus.fromMap({
      'state': 'M3_LOADED',
      'message': 'Loaded',
      'deviceId': 2001,
      'slotPath': '/tmp_bt/addon_ram.so',
      'pid': 158,
      'dlopenHandleHex': '0x12345678',
      'addonLogTail': 'ok',
      'warnings': ['No dlclose until power-cycle'],
      'openAfterDeploy': true,
    });
    expect(loaded.isLoaded, isTrue);
    expect(loaded.isRunning, isFalse);
    expect(loaded.isPoisonedRebootRequired, isFalse);
    expect(loaded.slotPath, '/tmp_bt/addon_ram.so');
    expect(loaded.pid, 158);
    expect(loaded.dlopenHandleHex, '0x12345678');
    expect(loaded.warnings, ['No dlclose until power-cycle']);
    expect(loaded.openAfterDeploy, isTrue);

    final poisoned = M3SessionStatus.fromMap({
      'state': 'POISONED_REBOOT_REQUIRED',
      'message': 'Timeout during ptrace',
      'errorCode': 'PTRACER_TIMEOUT',
      'poisonedRebootRequired': true,
      'munmapSkipped': true,
    });
    expect(poisoned.isPoisonedRebootRequired, isTrue);
    expect(poisoned.munmapSkipped, isTrue);
    expect(poisoned.errorCode, 'PTRACER_TIMEOUT');
  });

  test('M3Notifier handles confirmation, events, cancel, and in-progress errors safely', () async {
    final platform = _FakePlatformChannel()
      ..initialM3Status = {'state': 'IDLE', 'message': 'Idle'};
    final events = _FakeEventChannel();
    addTearDown(events.close);

    final notifier = M3Notifier(platform, events);
    addTearDown(notifier.dispose);
    await Future<void>.delayed(Duration.zero);

    expect(await notifier.startM3Deploy(userConfirmedMutations: false), isFalse);
    expect(platform.startM3Calls, 0);

    expect(
      await notifier.startM3Deploy(
        userConfirmedMutations: true,
        openAfterDeploy: true,
      ),
      isTrue,
    );
    expect(platform.startM3Calls, 1);
    expect(platform.lastConfirmed, isTrue);
    expect(platform.lastOpenAfterDeploy, isTrue);

    events.controller.add({
      'event': 'm3StateChanged',
      'state': 'UPLOADING_PAYLOAD',
      'message': 'Uploading...',
      'cancelAllowed': true,
    });
    await Future<void>.delayed(Duration.zero);
    expect(notifier.state.isRunning, isTrue);
    expect(notifier.state.cancelAllowed, isTrue);

    platform.startM3Error = PlatformException(code: 'M3_ALREADY_IN_PROGRESS', message: 'busy');
    expect(await notifier.startM3Deploy(userConfirmedMutations: true), isFalse);
    expect(notifier.state.state, 'UPLOADING_PAYLOAD');

    final cancelOut = await notifier.cancelM3Deploy();
    expect(cancelOut['cancelAccepted'], isTrue);
    expect(platform.cancelM3Calls, 1);

    platform.startM3Error = PlatformException(code: 'POISONED_REBOOT_REQUIRED', message: 'power cycle');
    expect(await notifier.startM3Deploy(userConfirmedMutations: true), isFalse);
    expect(notifier.state.isPoisonedRebootRequired, isTrue);
  });

  testWidgets('guided screen previews a flavor, requires fresh disclosure, and recovers after poison',
      (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 1800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final platform = _FakePlatformChannel()
      ..initialM2Status = _readyM2Status()
      ..devices = [
        {
          'deviceId': 2001,
          'deviceName': 'Sony Service Mode',
          'vendorId': 0x054C,
          'productId': 0x0336,
          'hasPermission': true,
        },
      ];
    final events = _FakeEventChannel();
    addTearDown(events.close);
    final container = ProviderContainer(
      overrides: [
        cameraPlatformChannelProvider.overrideWithValue(platform),
        cameraEventChannelProvider.overrideWithValue(events),
      ],
    );
    addTearDown(container.dispose);

    container.read(cameraProvider.notifier).applyServiceModeConnected(
      deviceId: 2001,
      deviceName: 'Sony Service Mode',
      vendorId: 0x054C,
      productId: 0x0336,
      fileDescriptor: 42,
    );

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const MaterialApp(home: CameraConnectionScreen()),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('Camera ready'), findsOneWidget);
    expect(find.text('Full'), findsOneWidget);
    expect(find.text('Video'), findsOneWidget);
    expect(find.text('Photo'), findsOneWidget);
    expect(find.text('Lite'), findsOneWidget);

    await tester.tap(find.text('Full'));
    await tester.pumpAndSettle();
    expect(find.text('Full (v3.6.3)'), findsOneWidget);
    expect(find.text('See all features'), findsOneWidget);

    await tester.tap(find.text('See all features'));
    await tester.pumpAndSettle();
    expect(find.text('Upstream release v3.6.3'), findsOneWidget);
    expect(find.textContaining('Dual HUD: electronic level + histogram'), findsOneWidget);
    expect(find.textContaining('loads the userspace extension together with the pinned a7r3_fl4.ko'), findsOneWidget);
    expect(find.textContaining('Dual HUD remains in pass-through mode'), findsOneWidget);
    await tester.drag(find.byType(ListView).first, const Offset(0, -900));
    await tester.pumpAndSettle();
    expect(find.textContaining('Full deployment includes the required kernel module'), findsWidgets);
    await tester.drag(find.byType(ListView).first, const Offset(0, -1600));
    await tester.pumpAndSettle();
    expect(find.text('Background FTP upload'), findsOneWidget);
    await tester.tap(find.text('Close'));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Select this flavor'));
    await tester.pumpAndSettle();
    expect(find.text('Deploy'), findsOneWidget);

    await tester.tap(find.text('Deploy'));
    await tester.pumpAndSettle();
    expect(find.text('Before you deploy'), findsOneWidget);
    expect(find.textContaining('a7r3_fl4.ko (51,088 bytes)'), findsOneWidget);
    expect(find.textContaining('default-18.bin (38,832 bytes)'), findsOneWidget);
    expect(find.textContaining('does not call rmmod or dlclose'), findsOneWidget);
    expect(find.textContaining('KMOD path awaits physical validation'), findsOneWidget);
    final confirmLabel = find.text('I understand these risks and authorize this deployment once.');
    await tester.ensureVisible(confirmLabel);
    await tester.tap(confirmLabel);
    await tester.pumpAndSettle();

    await tester.tap(find.text('Accept & Deploy'));
    events.controller.add({
      'event': 'm3StateChanged',
      'state': 'UPLOADING_PAYLOAD',
      'message': 'Uploading selected extension…',
      'cancelAllowed': true,
      'payloadId': 'v363_full',
      'releaseVersion': 'v3.6.3',
    });
    await tester.pump(const Duration(milliseconds: 350));
    expect(platform.startM3Calls, 1);
    expect(platform.lastConfirmed, isTrue);
    expect(platform.lastOpenAfterDeploy, isFalse);
    expect(platform.lastIncludeKernelModule, isTrue);
    expect(platform.lastPayloadId, 'v363_full');

    events.controller.add({
      'event': 'm3StateChanged',
      'state': 'POISONED_REBOOT_REQUIRED',
      'message': 'Ptrace timed out.',
      'errorCode': 'PTRACER_TIMEOUT',
      'poisonedRebootRequired': true,
      'munmapSkipped': true,
    });
    await tester.pump(const Duration(milliseconds: 350));

    expect(platform.returnToNormalCalls, 1);
    expect(find.text('Camera recovery required'), findsOneWidget);
    expect(find.textContaining('power-cycle'), findsWidgets);
    expect(find.text('Deploy'), findsNothing);
  });
  testWidgets('refusing disclosure restores normal USB mode without deploying', (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 1800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final platform = _FakePlatformChannel()
      ..initialM2Status = _readyM2Status()
      ..devices = [
        {
          'deviceId': 2001,
          'deviceName': 'Sony Service Mode',
          'vendorId': 0x054C,
          'productId': 0x0336,
          'hasPermission': true,
        },
      ];
    final events = _FakeEventChannel();
    addTearDown(events.close);
    final container = ProviderContainer(
      overrides: [
        cameraPlatformChannelProvider.overrideWithValue(platform),
        cameraEventChannelProvider.overrideWithValue(events),
      ],
    );
    addTearDown(container.dispose);
    container.read(cameraProvider.notifier).applyServiceModeConnected(
      deviceId: 2001,
      deviceName: 'Sony Service Mode',
      vendorId: 0x054C,
      productId: 0x0336,
      fileDescriptor: 42,
    );

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const MaterialApp(home: CameraConnectionScreen()),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(find.text('Full'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Select this flavor'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Deploy'));
    await tester.pumpAndSettle();
    expect(find.text('Before you deploy'), findsOneWidget);

    await tester.tap(find.text('Refuse'));
    await tester.pump(const Duration(milliseconds: 200));
    expect(platform.returnToNormalCalls, 1);
    expect(platform.startM3Calls, 0);
    expect(find.text('Restoring camera'), findsOneWidget);

    platform.connectionStatus = {
      'isConnected': true,
      'deviceId': 2002,
      'deviceName': 'Sony Mass Storage',
      'vendorId': 0x054C,
      'productId': 0x0BFF,
      'fileDescriptor': 43,
    };
    platform.devices = [
      {
        'deviceId': 2002,
        'deviceName': 'Sony Mass Storage',
        'vendorId': 0x054C,
        'productId': 0x0BFF,
        'hasPermission': true,
      },
    ];
    events.controller.add({
      'event': 'm1StateChanged',
      'state': 'NORMAL_USB_MODE_READY',
      'message': 'Camera returned to Mass Storage.',
      'deviceId': 2002,
      'deviceName': 'Sony Mass Storage',
      'vendorId': 0x054C,
      'productId': 0x0BFF,
      'fileDescriptor': 43,
    });
    await tester.pump(const Duration(milliseconds: 120));
    await tester.pumpAndSettle();

    expect(find.text('No changes made'), findsOneWidget);
    expect(find.textContaining('No extension was loaded'), findsOneWidget);
    expect(platform.startM3Calls, 0);
  });

  testWidgets('successful deployment restores and verifies normal USB before success', (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 1800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final platform = _FakePlatformChannel()
      ..initialM2Status = _readyM2Status()
      ..devices = [
        {
          'deviceId': 2001,
          'deviceName': 'Sony Service Mode',
          'vendorId': 0x054C,
          'productId': 0x0336,
          'hasPermission': true,
        },
      ];
    final events = _FakeEventChannel();
    addTearDown(events.close);
    final container = ProviderContainer(
      overrides: [
        cameraPlatformChannelProvider.overrideWithValue(platform),
        cameraEventChannelProvider.overrideWithValue(events),
      ],
    );
    addTearDown(container.dispose);
    container.read(cameraProvider.notifier).applyServiceModeConnected(
      deviceId: 2001,
      deviceName: 'Sony Service Mode',
      vendorId: 0x054C,
      productId: 0x0336,
      fileDescriptor: 42,
    );

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const MaterialApp(home: CameraConnectionScreen()),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(find.text('Full'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Select this flavor'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Deploy'));
    await tester.pumpAndSettle();

    final consent = find.text('I understand these risks and authorize this deployment once.');
    await tester.ensureVisible(consent);
    await tester.tap(consent);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Accept & Deploy'));
    await tester.pump(const Duration(milliseconds: 200));
    expect(platform.startM3Calls, 1);

    events.controller.add({
      'event': 'm3StateChanged',
      'state': 'M3_LOADED',
      'message': 'Extension loaded in RAM.',
      'payloadId': 'v363_full',
      'releaseVersion': 'v3.6.3',
      'pid': 158,
      'dlopenHandleHex': '0x1234',
    });
    await tester.pump(const Duration(milliseconds: 200));
    expect(platform.returnToNormalCalls, 1);
    expect(find.text('Restoring camera'), findsOneWidget);
    expect(find.text('You’re all set'), findsNothing);

    platform.connectionStatus = {
      'isConnected': true,
      'deviceId': 2002,
      'deviceName': 'Sony Mass Storage',
      'vendorId': 0x054C,
      'productId': 0x0BFF,
      'fileDescriptor': 43,
    };
    platform.devices = [
      {
        'deviceId': 2002,
        'deviceName': 'Sony Mass Storage',
        'vendorId': 0x054C,
        'productId': 0x0BFF,
        'hasPermission': true,
      },
    ];
    events.controller.add({
      'event': 'm1StateChanged',
      'state': 'NORMAL_USB_MODE_READY',
      'message': 'Camera returned to Mass Storage.',
      'deviceId': 2002,
      'deviceName': 'Sony Mass Storage',
      'vendorId': 0x054C,
      'productId': 0x0BFF,
      'fileDescriptor': 43,
    });
    await tester.pump(const Duration(milliseconds: 120));
    await tester.pumpAndSettle();

    expect(find.text('You’re all set'), findsOneWidget);
    expect(find.textContaining('safely disconnect'), findsOneWidget);
  });

}
