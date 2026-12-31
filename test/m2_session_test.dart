import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:sony_ilce_toolkit/core/channel/camera_event_channel.dart';
import 'package:sony_ilce_toolkit/core/channel/camera_platform_channel.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_firmware.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_connection_screen.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';

class _FakePlatformChannel implements CameraPlatformChannel {
  List<Map<String, dynamic>> devices = [];
  Map<String, dynamic> initialM2Status = {};
  Map<String, dynamic> cancelM2Response = {};
  int startM2Calls = 0;
  int cancelM2Calls = 0;
  int returnToNormalCalls = 0;
  int startM1Calls = 0;
  Map<dynamic, dynamic> connectionStatus = {'isConnected': false};
  Object? startM2Error;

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
  Future<Map<dynamic, dynamic>> startM1Switch() async {
    startM1Calls++;
    return {'accepted': true};
  }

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
  Future<Map<dynamic, dynamic>> startM2Probe() async {
    startM2Calls++;
    final err = startM2Error;
    if (err != null) throw err;
    return {'accepted': true, 'state': 'VALIDATING'};
  }

  @override
  Future<Map<dynamic, dynamic>> cancelM2Probe() async {
    cancelM2Calls++;
    return cancelM2Response;
  }

  @override
  Future<Map<dynamic, dynamic>> getM2Status() async => initialM2Status;

  @override
  Future<Map<dynamic, dynamic>> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
    bool includeKernelModule = false,
    String? payloadId,
  }) async =>
      {'accepted': false};

  @override
  Future<List<Map<dynamic, dynamic>>> listM3Payloads() async => const [];

  @override
  Future<Map<dynamic, dynamic>> cancelM3Deploy() async => {'cancelAccepted': false};

  @override
  Future<Map<dynamic, dynamic>> getM3Status() async => {};
}

class _FakeEventChannel implements CameraEventChannel {
  final StreamController<dynamic> controller = StreamController<dynamic>.broadcast();

  @override
  Stream<dynamic> get eventStream => controller.stream;

  Future<void> close() => controller.close();
}

Map<String, dynamic> _readyEventMap() => {
      'event': 'm2StateChanged',
      'state': 'READY',
      'message': 'M2 read-only probe complete.',
      'errorCode': null,
      'deviceId': 2001,
      'deviceName': 'Sony Service Mode (0x0336)',
      'vendorId': 0x054C,
      'productId': 0x0336,
      'terminalAlreadyOpen': true,
      'pingOk': true,
      'pingResponse': 'M2_PING_OK',
      'report': {
        'modelName': 'ILCE-7RM3',
        'modelSource': 'ProductInfo(1,1)',
        'buildNumber': '37113_08.2019110603',
        'compatibilityStatus': 'compatible',
        'firmwareVerified': true,
        'imElfPid': 158,
        'imElfMatchesDefault158': true,
        'imElfComm': 'im.elf',
        'imElfExe': '/usr/bin/im.elf',
        'libcBaseHex': '0x40000000',
        'libdlBaseHex': '0x40100000',
        'requiredLibsFound': {'libc.so.6': '0x40000000', 'libdl.so.2': '0x40100000'},
        'requiredLibsMissing': <String>[],
        'tmpBtMounted': true,
        'tmpBtIsTmpfs': true,
        'tmpBtDirExists': true,
        'tmpBtAvailKb': 65536,
        'tmpBtRawMounts': 'tmpfs /tmp_bt tmpfs rw 0 0',
        'endpoints': {'note': 'descriptor-order'},
        'warnings': ['Sample non-fatal warning'],
      },
    };

void main() {
  test('M2SessionStatus parses READY report and keeps CameraFirmware.version truthful', () {
    final status = M2SessionStatus.fromMap(_readyEventMap());
    expect(status.isReady, isTrue);
    expect(status.isRunning, isFalse);
    expect(status.terminalAlreadyOpen, isTrue);
    expect(status.pingOk, isTrue);
    expect(status.pingResponse, 'M2_PING_OK');

    final report = status.report!;
    expect(report.modelName, 'ILCE-7RM3');
    expect(report.modelSource, 'ProductInfo(1,1)');
    expect(report.buildNumber, '37113_08.2019110603');
    expect(report.parsedCompatibilityStatus, CompatibilityStatus.compatible);
    expect(report.firmwareVerified, isTrue);
    expect(report.imElfPid, 158);
    expect(report.imElfMatchesDefault158, isTrue);
    expect(report.requiredLibsFound.length, 2);
    expect(report.requiredLibsMissing, isEmpty);
    expect(report.tmpBtMounted, isTrue);
    expect(report.tmpBtIsTmpfs, isTrue);
    expect(report.tmpBtDirExists, isTrue);
    expect(report.tmpBtAvailKb, 65536);
    expect(report.endpoints?['note'], 'descriptor-order');
    expect(report.warnings, ['Sample non-fatal warning']);

    final fw = report.toCameraFirmware();
    expect(fw.version, 'Unknown');
    expect(fw.model, 'ILCE-7RM3');
    expect(fw.buildNumber, '37113_08.2019110603');
    expect(fw.compatibilityStatus, CompatibilityStatus.compatible);
    expect(fw.isVerified, isTrue);
  });

  test('M2SessionStatus handles unknown/unverified/incompatible defaults safely', () {
    final unverified = M2SessionStatus.fromMap({
      'state': 'READY',
      'report': {
        'compatibilityStatus': 'unverified',
        'imElfPid': 200,
        'imElfMatchesDefault158': false,
        'requiredLibsMissing': ['libfoo.so'],
      },
    });
    expect(unverified.report!.parsedCompatibilityStatus, CompatibilityStatus.unverified);
    expect(unverified.report!.imElfMatchesDefault158, isFalse);
    expect(unverified.report!.tmpBtMounted, isFalse);
    expect(unverified.report!.requiredLibsMissing, ['libfoo.so']);

    final incompatible = M2RuntimeReport.fromMap({'compatibilityStatus': 'incompatible'});
    expect(incompatible.parsedCompatibilityStatus, CompatibilityStatus.incompatible);

    final fallback = M2RuntimeReport.fromMap({});
    expect(fallback.parsedCompatibilityStatus, CompatibilityStatus.unknown);
    expect(fallback.firmwareVerified, isFalse);
  });

  test('M2Notifier receives m2StateChanged events and handles start errors safely', () async {
    final platform = _FakePlatformChannel()
      ..initialM2Status = {'state': 'IDLE', 'message': 'Idle'};
    final events = _FakeEventChannel();
    addTearDown(events.close);

    final notifier = M2Notifier(platform, events);
    addTearDown(notifier.dispose);
    await Future<void>.delayed(Duration.zero);

    events.controller.add(_readyEventMap());
    await Future<void>.delayed(Duration.zero);
    expect(notifier.state.isReady, isTrue);
    expect(notifier.state.report?.buildNumber, '37113_08.2019110603');

    platform.startM2Error = PlatformException(code: 'M2_ALREADY_IN_PROGRESS', message: 'busy');
    await notifier.startM2Probe();
    expect(platform.startM2Calls, 1);
    expect(notifier.state.isReady, isTrue);

    platform.startM2Error = PlatformException(code: 'NO_ACTIVE_DEVICE', message: 'missing');
    await notifier.startM2Probe();
    expect(notifier.state.isFailed, isTrue);
    expect(notifier.state.errorCode, 'NO_ACTIVE_DEVICE');

    platform.cancelM2Response = {'state': 'CANCELLED', 'message': 'Cancelled by user', 'errorCode': 'CANCELLED'};
    await notifier.cancelM2Probe();
    expect(platform.cancelM2Calls, 1);
    expect(notifier.state.isCancelled, isTrue);
  });

  testWidgets('Start runs M1 then automatically starts M2 after Service Mode appears', (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 1400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final platform = _FakePlatformChannel()
      ..connectionStatus = {
        'isConnected': true,
        'deviceId': 2001,
        'deviceName': 'Sony Mass Storage',
        'vendorId': 0x054C,
        'productId': 0x0BFF,
        'fileDescriptor': 41,
      }
      ..devices = [
        {
          'deviceId': 2001,
          'deviceName': 'Sony Mass Storage',
          'vendorId': 0x054C,
          'productId': 0x0BFF,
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

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const MaterialApp(home: CameraConnectionScreen()),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('Camera connected'), findsOneWidget);
    expect(find.text('Start'), findsOneWidget);
    await tester.tap(find.text('Start'));
    // M1 is an asynchronous native USB task; remain in progress until the
    // native EventChannel reports the first transition state.
    await tester.pump(const Duration(milliseconds: 250));
    expect(platform.startM1Calls, 1);
    expect(platform.startM2Calls, 0);

    // M1 has switched the camera and a new USB identity has been published.
    events.controller.add({
      'event': 'm1StateChanged',
      'state': 'SERVICE_MODE_READY',
      'message': 'Service Mode connected.',
      'deviceId': 2001,
      'deviceName': 'Sony Service Mode',
      'vendorId': 0x054C,
      'productId': 0x0336,
      'fileDescriptor': 42,
    });
    await tester.pump();
    expect(platform.startM2Calls, 1);
    events.controller.add({
      'event': 'm2StateChanged',
      'state': 'AUTHENTICATING',
      'message': 'Authenticating camera session…',
      'deviceId': 2001,
    });
    // The checking state intentionally contains an indeterminate progress spinner.
    await tester.pump(const Duration(milliseconds: 250));
    expect(find.text('Checking compatibility'), findsOneWidget);

    events.controller.add(_readyEventMap());
    await tester.pumpAndSettle();
    expect(find.text('Camera ready'), findsOneWidget);
    expect(find.text('CHOOSE YOUR FLAVOR'), findsOneWidget);
    expect(find.text('Full'), findsOneWidget);

    await tester.tap(find.text('Details'));
    await tester.pumpAndSettle();
    expect(find.text('Connection diagnostics'), findsOneWidget);
    await tester.tap(find.text('Compatibility'));
    await tester.pumpAndSettle();
    expect(
      find.byWidgetPredicate(
        (widget) => widget is SelectableText && widget.data == 'Model: ILCE-7RM3',
      ),
      findsOneWidget,
    );
    expect(
      find.byWidgetPredicate(
        (widget) => widget is SelectableText && widget.data == 'PING: OK',
      ),
      findsOneWidget,
    );
  });
}
