import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:sony_ilce_toolkit/core/channel/camera_event_channel.dart';
import 'package:sony_ilce_toolkit/core/channel/camera_platform_channel.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_payload_catalog.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';

class _SelectionFakePlatformChannel implements CameraPlatformChannel {
  List<Map<dynamic, dynamic>> catalogue = [];
  int startM3Calls = 0;
  String? lastPayloadId;
  bool? lastIncludeKernelModule;
  Object? startM3Error;

  @override
  Future<List<Map<dynamic, dynamic>>> listM3Payloads() async => catalogue;

  @override
  Future<Map<dynamic, dynamic>> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
    bool includeKernelModule = false,
    String? payloadId,
  }) async {
    startM3Calls++;
    lastPayloadId = payloadId;
    lastIncludeKernelModule = includeKernelModule;
    final err = startM3Error;
    if (err != null) throw err;
    return {'accepted': true, 'state': 'VALIDATING_LOCAL_SO'};
  }

  @override
  Future<Map<dynamic, dynamic>> cancelM3Deploy() async => {'cancelAccepted': false};

  @override
  Future<Map<dynamic, dynamic>> getM3Status() async => {};

  @override
  Future<List<Map<dynamic, dynamic>>> listUsbDevices() async => const [];
  @override
  Future<Map<dynamic, dynamic>> openUsbDevice(int deviceId) async => {};
  @override
  Future<Map<dynamic, dynamic>> closeUsbDevice() async => {};
  @override
  Future<Map<dynamic, dynamic>> getConnectionStatus() async => {};
  @override
  Future<Map<dynamic, dynamic>> getPlatformInfo() async => {};
  @override
  Future<Map<dynamic, dynamic>> startM1Switch() async => {};
  @override
  Future<Map<dynamic, dynamic>> startReturnToNormalUsbMode() async => {};
  @override
  Future<Map<dynamic, dynamic>> cancelM1Switch() async => {};
  @override
  Future<Map<dynamic, dynamic>> getM1Status() async => {};
  @override
  Future<Map<dynamic, dynamic>> startM2Probe() async => {};
  @override
  Future<Map<dynamic, dynamic>> cancelM2Probe() async => {};
  @override
  Future<Map<dynamic, dynamic>> getM2Status() async => {};
}

class _FakeEventChannel implements CameraEventChannel {
  final StreamController<dynamic> controller = StreamController<dynamic>.broadcast();
  @override
  Stream<dynamic> get eventStream => controller.stream;
  Future<void> close() => controller.close();
}

List<Map<String, dynamic>> _sampleNativeCatalogue() => [
      {
        'id': 'v363_full',
        'releaseVersion': 'v3.6.3',
        'displayName': 'Full (v3.6.3)',
        'sizeBytes': 1113712,
        'sha256': '0186E5F591DF13BED4CE9FBE82B039D9ED372AD414B77AC7939078FCE9114F98',
        'buildProfile': 'full_upstream_v363',
        'features': ['upstream_v363_full', 'i18n_en_zh', 'usb_raw_out_default_off'],
        'description': 'Official upstream v3.6.3 prebuilt Full payload.',
        'transportMode': 'MULTI_CHUNK',
        'requiresKernelModule': false,
        'kernelModuleAvailable': true,
        'kernelModuleSizeBytes': 51088,
        'lutBundleAvailable': true,
        'dualHudAvailable': false,
        'compatibility': 'ILCE-7RM3 (FW 3.10)',
        'validationStatus': 'BUNDLED_NOT_CAMERA_TESTED',
      },
      {
        'id': 'legacy_en',
        'releaseVersion': 'legacy_3_10',
        'displayName': 'Legacy EN (M3 v1)',
        'sizeBytes': 469500,
        'sha256': '5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A',
        'buildProfile': 'legacy_en_ram_v1',
        'features': ['english_ui', 'ram_extension_menu_v1'],
        'description': 'Legacy M3 v1 baseline payload.',
        'transportMode': 'SINGLE_CHUNK',
        'requiresKernelModule': false,
        'kernelModuleAvailable': false,
        'kernelModuleSizeBytes': null,
        'lutBundleAvailable': true,
        'dualHudAvailable': true,
        'compatibility': 'ILCE-7RM3 (FW 3.10)',
        'validationStatus': 'PHYSICALLY_VALIDATED',
      },
    ];

void main() {
  test('M3PayloadSelectionNotifier loads catalogue and selects locally without deploying', () async {
    final fake = _SelectionFakePlatformChannel()..catalogue = _sampleNativeCatalogue();
    var deployRunning = false;

    final notifier = M3PayloadSelectionNotifier(
      fake,
      isDeployRunning: () => deployRunning,
    );
    await notifier.refreshCatalogue();

    expect(notifier.state.catalogue.length, 2);
    expect(notifier.state.selectedPayloadId, kM3DefaultPayloadId);
    expect(notifier.state.selectedDescriptor?.isPhysicallyValidated, true);
    expect(fake.startM3Calls, 0);

    // Valid switch succeeds without triggering deploy
    expect(notifier.selectPayload('v363_full'), true);
    expect(notifier.state.selectedPayloadId, 'v363_full');
    expect(notifier.state.selectedDescriptor?.isMultiChunk, true);
    expect(notifier.state.selectedDescriptor?.kernelModuleAvailable, true);
    expect(fake.startM3Calls, 0);

    // Unknown ID rejected
    expect(notifier.selectPayload('../bad'), false);
    expect(notifier.state.selectedPayloadId, 'v363_full');

    // Selection locked while deployment is active
    deployRunning = true;
    expect(notifier.selectPayload('legacy_en'), false);
    expect(notifier.state.selectedPayloadId, 'v363_full');
  });

  test('M3Notifier forwards exact payloadId and surfaces native validation errors', () async {
    final fakePlatform = _SelectionFakePlatformChannel()..catalogue = _sampleNativeCatalogue();
    final fakeEvents = _FakeEventChannel();
    addTearDown(fakeEvents.close);

    final container = ProviderContainer(
      overrides: [
        cameraPlatformChannelProvider.overrideWithValue(fakePlatform),
        cameraEventChannelProvider.overrideWithValue(fakeEvents),
      ],
    );
    addTearDown(container.dispose);

    final m3 = container.read(m3StatusProvider.notifier);
    final accepted = await m3.startM3Deploy(
      userConfirmedMutations: true,
      includeKernelModule: true,
      payloadId: 'v363_full',
    );
    expect(accepted, true);
    expect(fakePlatform.startM3Calls, 1);
    expect(fakePlatform.lastPayloadId, 'v363_full');
    expect(fakePlatform.lastIncludeKernelModule, true);

    // Native rejection preserves exact errorCode and payloadId
    fakePlatform.startM3Error = PlatformException(
      code: 'KMOD_UNAVAILABLE_FOR_RELEASE_SET',
      message: 'Kernel module unavailable for legacy_3_10',
    );
    final rejected = await m3.startM3Deploy(
      userConfirmedMutations: true,
      includeKernelModule: true,
      payloadId: 'legacy_en',
    );
    expect(rejected, false);
    final status = container.read(m3StatusProvider);
    expect(status.isFailed, true);
    expect(status.errorCode, 'KMOD_UNAVAILABLE_FOR_RELEASE_SET');
    expect(status.payloadId, 'legacy_en');
  });

  test('M3SessionStatus parses payloadId, releaseVersion, and LOADING_KERNEL_MODULE', () {
    final status = M3SessionStatus.fromMap({
      'state': 'LOADING_KERNEL_MODULE',
      'message': 'Loading a7r3_fl4.ko',
      'payloadId': 'v363_full',
      'releaseVersion': 'v3.6.3',
    });
    expect(status.isRunning, true);
    expect(status.payloadId, 'v363_full');
    expect(status.releaseVersion, 'v3.6.3');
  });
}
