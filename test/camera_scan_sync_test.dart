import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:sony_ilce_toolkit/core/channel/camera_platform_channel.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_connection_state.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_connection_screen.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';

class FakeCameraPlatformChannel implements CameraPlatformChannel {
  final List<Map<String, dynamic>> mockDevices;

  FakeCameraPlatformChannel(this.mockDevices);

  int permissionRequestCalls = 0;
  int openDeviceCalls = 0;
  bool permissionGranted = true;

  @override
  Future<bool> requestUsbPermission(int deviceId) async {
    permissionRequestCalls++;
    return permissionGranted;
  }

  @override
  Future<List<Map<dynamic, dynamic>>> listUsbDevices() async {
    return mockDevices;
  }

  @override
  Future<Map<dynamic, dynamic>> closeUsbDevice() async => {};

  @override
  Future<bool> isUsbOperationBusy() async => false;

  @override
  Future<Map<dynamic, dynamic>> getConnectionStatus() async => {};

  @override
  Future<Map<dynamic, dynamic>> getM1Status() async => {};

  @override
  Future<Map<dynamic, dynamic>> getPlatformInfo() async => {};

  @override
  Future<Map<dynamic, dynamic>> openUsbDevice(int deviceId) async {
    openDeviceCalls++;
    return {
      'success': true,
      'deviceId': deviceId,
      'deviceName': 'Sony ILCE-7RM3',
      'vendorId': 0x054C,
      'productId': 0x0BFF,
      'fileDescriptor': 42,
    };
  }

  @override
  Future<Map<dynamic, dynamic>> startM1Switch() async => {};

  @override
  Future<Map<dynamic, dynamic>> startReturnToNormalUsbMode() async => {};

  @override
  Future<Map<dynamic, dynamic>> cancelM1Switch() async => {};

  @override
  Future<Map<dynamic, dynamic>> startM2Probe() async => {};

  @override
  Future<Map<dynamic, dynamic>> cancelM2Probe() async => {};

  @override
  Future<Map<dynamic, dynamic>> getM2Status() async => {};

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

void main() {
  test('listDevices notifies state listeners immediately on scan completion', () async {
    final fakeChannel = FakeCameraPlatformChannel([
      {
        'deviceId': 1004,
        'deviceName': 'Sony ILCE-7RM3',
        'vendorId': 0x054C,
        'productId': 0x0BFF,
      }
    ]);

    final notifier = CameraNotifier(fakeChannel);
    int notificationCount = 0;

    notifier.addListener((state) {
      notificationCount++;
    });

    final initialCount = notificationCount;

    expect(notifier.detectedDevices, isEmpty);
    expect(notifier.state, isA<Disconnected>());

    await notifier.listDevices();

    expect(notificationCount - initialCount, equals(1));
    expect(notifier.detectedDevices.length, equals(1));
    expect(notifier.detectedDevices.first.deviceName, equals('Sony ILCE-7RM3'));
    expect(notifier.state, isA<Disconnected>());
  });

  testWidgets('CameraConnectionScreen updates device list on initial scan without route navigation',
      (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    final fakeChannel = FakeCameraPlatformChannel([
      {
        'deviceId': 1004,
        'deviceName': 'Sony ILCE-7RM3',
        'vendorId': 0x054C,
        'productId': 0x0BFF,
      }
    ]);

    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          cameraPlatformChannelProvider.overrideWithValue(fakeChannel),
        ],
        child: const MaterialApp(
          home: CameraConnectionScreen(),
        ),
      ),
    );

    await tester.pumpAndSettle();

    expect(find.text('Sony ILCE-7RM3'), findsOneWidget);
    expect(find.text('Camera detected'), findsOneWidget);
    expect(find.text('Connect'), findsOneWidget);
    expect(find.text('No USB Devices Detected'), findsNothing);

    await tester.tap(find.text('Connect'));
    await tester.pumpAndSettle();
    expect(fakeChannel.permissionRequestCalls, 1);
    expect(fakeChannel.openDeviceCalls, 1);
    expect(find.text('Camera connected'), findsOneWidget);
    expect(find.text('Start'), findsOneWidget);
  });

  testWidgets('USB permission denial prevents opening the camera and explains retry',
      (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    final fakeChannel = FakeCameraPlatformChannel([
      {
        'deviceId': 1004,
        'deviceName': 'Sony ILCE-7RM3',
        'vendorId': 0x054C,
        'productId': 0x0BFF,
        'hasPermission': false,
      }
    ])..permissionGranted = false;

    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          cameraPlatformChannelProvider.overrideWithValue(fakeChannel),
        ],
        child: const MaterialApp(home: CameraConnectionScreen()),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(find.text('Connect'));
    await tester.pumpAndSettle();

    expect(fakeChannel.permissionRequestCalls, 1);
    expect(fakeChannel.openDeviceCalls, 0);
    expect(find.textContaining('USB access was not granted'), findsOneWidget);
    expect(find.text('Try again'), findsOneWidget);
  });
}
