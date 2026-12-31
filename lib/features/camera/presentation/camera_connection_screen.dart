import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';

import 'package:sony_ilce_toolkit/features/camera/domain/camera_connection_state.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_device.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_payload_catalog.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';

enum _ReturnPurpose { deploymentSuccess, deploymentFailure, refusal, manualRecovery }

class CameraConnectionScreen extends ConsumerStatefulWidget {
  const CameraConnectionScreen({super.key});

  @override
  ConsumerState<CameraConnectionScreen> createState() => _CameraConnectionScreenState();
}

class _CameraConnectionScreenState extends ConsumerState<CameraConnectionScreen>
    with WidgetsBindingObserver {
  String? _previewPayloadId;
  String? _selectedPayloadId;
  String? _workflowError;
  String? _restoreError;
  M3SessionStatus? _deploymentFailure;
  _ReturnPurpose? _returnPurpose;

  bool _startingM1 = false;
  bool _startingM2 = false;
  bool _startingDeploy = false;
  bool _returning = false;
  bool _returnStarted = false;
  bool _m2StartedForConnection = false;
  bool _deployAccepted = false;
  bool _completed = false;
  bool _refused = false;
  bool _returnVerifiedAfterFailure = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    Future<void>.microtask(_synchronizeWorkflow);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) unawaited(_synchronizeWorkflow());
  }

  Future<void> _synchronizeWorkflow() async {
    if (!mounted) return;
    await Future.wait([
      ref.read(cameraProvider.notifier).listDevices(),
      ref.read(cameraProvider.notifier).checkStatus(),
      ref.read(m1StatusProvider.notifier).syncStatus(),
      ref.read(m2StatusProvider.notifier).refreshStatus(),
      ref.read(m3StatusProvider.notifier).syncStatus(),
      ref.read(m3PayloadSelectionProvider.notifier).refreshCatalogue(),
    ]);
    if (mounted && ref.read(m1StatusProvider).isServiceModeReady) {
      _startM2ProbeIfNeeded();
    }
  }

  void _onM1Changed(M1SwitchStatus? previous, M1SwitchStatus next) {
    if (!mounted) return;

    if (_startingM1 &&
        (next.isRunning || next.isServiceModeReady || next.isNormalUsbModeReady || next.isFailed || next.isCancelled)) {
      setState(() => _startingM1 = false);
    }
    if (next.isServiceModeReady) _startM2ProbeIfNeeded();

    if (next.isNormalUsbModeReady && _returnPurpose != null) {
      scheduleMicrotask(_verifyNormalUsbRestoration);
    } else if (next.isFailed && _returnPurpose != null) {
      setState(() {
        _returning = false;
        _restoreError = next.message.isNotEmpty
            ? next.message
            : 'The camera could not be returned to normal USB mode.';
      });
    } else if (next.isFailed && _returnPurpose == null) {
      setState(() {
        _workflowError = next.message.isNotEmpty
            ? next.message
            : 'The camera could not enter Service Mode.';
      });
    } else if (next.isCancelled && _returnPurpose == null) {
      setState(() {
        _workflowError = next.message.isNotEmpty
            ? next.message
            : 'The camera mode transition was cancelled.';
      });
    }
  }

  void _onM2Changed(M2SessionStatus? previous, M2SessionStatus next) {
    if (!mounted) return;
    if (_startingM2 &&
        (next.isRunning || next.isReady || next.isFailed || next.isCancelled)) {
      setState(() => _startingM2 = false);
    }
    if (next.isReady) {
      final camera = ref.read(cameraProvider);
      final matches = camera is Connected &&
          camera.vendorId == 0x054C &&
          camera.productId == 0x0336 &&
          next.deviceId == camera.deviceId &&
          isM2ReadyForM3(next);
      setState(() {
        _workflowError = matches
            ? null
            : 'The camera was detected, but its identity or firmware could not be verified for deployment.';
      });
    } else if (next.isFailed) {
      setState(() {
        _workflowError = next.message.isNotEmpty
            ? next.message
            : 'The camera compatibility check failed.';
      });
    } else if (next.isCancelled) {
      setState(() => _workflowError = 'The camera compatibility check was cancelled.');
    }
  }

  void _onM3Changed(M3SessionStatus? previous, M3SessionStatus next) {
    if (!mounted || !_deployAccepted || _returnStarted) return;
    if (next.isLoaded) {
      _beginReturnToNormal(_ReturnPurpose.deploymentSuccess);
    } else if (next.isFailed || next.isCancelled || next.isPoisonedRebootRequired) {
      _deploymentFailure = next;
      _beginReturnToNormal(_ReturnPurpose.deploymentFailure);
    }
  }

  Future<void> _refreshDevices() async {
    setState(() {
      _workflowError = null;
      _restoreError = null;
      if (_returnVerifiedAfterFailure) {
        _deploymentFailure = null;
        _returnVerifiedAfterFailure = false;
        _deployAccepted = false;
      }
    });
    await ref.read(cameraProvider.notifier).listDevices();
  }

  Future<void> _connect(CameraDevice device) async {
    setState(() {
      _workflowError = null;
      _restoreError = null;
      _completed = false;
      _refused = false;
      _selectedPayloadId = null;
      _previewPayloadId = null;
      _m2StartedForConnection = false;
    });
    await ref.read(cameraProvider.notifier).connectDevice(device);
  }

  Future<void> _startOrCheckCamera() async {
    final camera = ref.read(cameraProvider);
    if (camera is! Connected) return;

    setState(() {
      _workflowError = null;
      _restoreError = null;
      _completed = false;
      _refused = false;
    });

    if (camera.vendorId == 0x054C && camera.productId == 0x0BFF) {
      setState(() => _startingM1 = true);
      _m2StartedForConnection = false;
      final accepted = await ref.read(m1StatusProvider.notifier).startM1Switch();
      if (!mounted) return;
      if (!accepted && !ref.read(m1StatusProvider).isRunning) {
        setState(() {
          _startingM1 = false;
          _workflowError = ref.read(m1StatusProvider).message.isNotEmpty
              ? ref.read(m1StatusProvider).message
              : 'Could not start the camera compatibility check.';
        });
      }
    } else if (camera.vendorId == 0x054C && camera.productId == 0x0336) {
      await _startM2ProbeIfNeeded(force: true);
    }
  }

  Future<void> _startM2ProbeIfNeeded({bool force = false}) async {
    if (!mounted || _startingM2) return;
    final camera = ref.read(cameraProvider);
    if (camera is! Connected ||
        camera.vendorId != 0x054C ||
        camera.productId != 0x0336) {
      return;
    }
    final current = ref.read(m2StatusProvider);
    final currentBelongsToCamera = current.deviceId == camera.deviceId;
    if (!force &&
        currentBelongsToCamera &&
        (current.isRunning || isM2ReadyForM3(current))) {
      _m2StartedForConnection = true;
      return;
    }
    if (_m2StartedForConnection && !force) return;

    _m2StartedForConnection = true;
    setState(() {
      _startingM2 = true;
      _workflowError = null;
    });
    final usbIdle = await _waitForUsbOperationIdle();
    if (!mounted) return;
    if (!usbIdle) {
      setState(() {
        _startingM2 = false;
        _workflowError =
            'The camera connection is still finishing another USB operation. Retry the compatibility check in a moment.';
      });
      return;
    }
    final accepted = await ref.read(m2StatusProvider.notifier).startM2Probe();
    if (!mounted || accepted) return;

    final latest = ref.read(m2StatusProvider);
    if (latest.isRunning || latest.isReady || latest.isFailed || latest.isCancelled) {
      if (_startingM2) setState(() => _startingM2 = false);
      return;
    }
    setState(() {
      _startingM2 = false;
      _workflowError =
          'The compatibility check could not start because another USB operation is active. Please retry.';
    });
  }

  Future<void> _showDisclosure(M3PayloadDescriptor descriptor) async {
    final accepted = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (_) => _DeploymentDisclosure(descriptor: descriptor),
    );
    if (!mounted) return;

    if (accepted != true) {
      _beginReturnToNormal(_ReturnPurpose.refusal);
      return;
    }

    setState(() {
      _deployAccepted = true;
      _returnStarted = false;
      _returnPurpose = null;
      _deploymentFailure = null;
      _workflowError = null;
      _restoreError = null;
      _startingDeploy = true;
      _completed = false;
      _refused = false;
    });

    final started = await ref.read(m3StatusProvider.notifier).startM3Deploy(
          userConfirmedMutations: true,
          openAfterDeploy: false,
          includeKernelModule: true,
          payloadId: descriptor.id,
        );
    if (!mounted) return;
    setState(() => _startingDeploy = false);

    if (!started) {
      final status = ref.read(m3StatusProvider);
      if (status.isFailed || status.isCancelled || status.isPoisonedRebootRequired) {
        _deploymentFailure = status;
        if (!_returnStarted) _beginReturnToNormal(_ReturnPurpose.deploymentFailure);
      } else {
        setState(() {
          _deployAccepted = false;
          _workflowError = 'The deployment could not be started. Check the camera connection and try again.';
        });
      }
    }
  }

  Future<void> _beginReturnToNormal(_ReturnPurpose purpose) async {
    if (!mounted || _returnStarted) return;
    _returnStarted = true;
    _returnPurpose = purpose;
    setState(() {
      _returning = true;
      _restoreError = null;
    });

    final usbIdle = await _waitForUsbOperationIdle();
    if (!mounted) return;
    if (!usbIdle) {
      setState(() {
        _returning = false;
        _restoreError =
            'Another USB operation is still finishing. Keep the camera connected, then retry returning to normal USB mode.';
      });
      return;
    }

    final camera = ref.read(cameraProvider);
    if (camera is Connected &&
        camera.vendorId == 0x054C &&
        camera.productId == 0x0BFF) {
      await _verifyNormalUsbRestoration();
      return;
    }

    final accepted = await ref.read(m1StatusProvider.notifier).startReturnToNormalUsbMode();
    if (!mounted) return;
    if (!accepted) {
      setState(() {
        _returning = false;
        _restoreError = ref.read(m1StatusProvider).message.isNotEmpty
            ? ref.read(m1StatusProvider).message
            : 'The camera could not begin its return to normal USB mode.';
      });
    }
  }

  Future<bool> _waitForUsbOperationIdle() async {
    try {
      for (var attempt = 0; attempt < 50; attempt++) {
        final busy = await ref.read(cameraPlatformChannelProvider).isUsbOperationBusy();
        if (!busy) return true;
        await Future<void>.delayed(const Duration(milliseconds: 100));
      }
      return false;
    } catch (error) {
      // Fail closed: do not issue StopSenser if the app cannot confirm that
      // the shared native USB operation slot is available.
      _workflowError = 'Could not verify that the USB connection is idle: $error';
      return false;
    }
  }

  Future<void> _verifyNormalUsbRestoration() async {
    if (!mounted || _returnPurpose == null || !_returning) return;
    // The M1 event handler publishes the newly opened Mass Storage connection
    // immediately after notifying listeners; yield before re-reading it.
    await Future<void>.delayed(const Duration(milliseconds: 80));
    await ref.read(cameraProvider.notifier).listDevices();
    await ref.read(cameraProvider.notifier).checkStatus();
    if (!mounted) return;

    final camera = ref.read(cameraProvider);
    final devices = ref.read(cameraProvider.notifier).detectedDevices;
    final verified = camera is Connected &&
        camera.vendorId == 0x054C &&
        camera.productId == 0x0BFF &&
        devices.any((device) =>
            device.deviceId == camera.deviceId &&
            device.vendorId == 0x054C &&
            device.productId == 0x0BFF);

    if (!verified) {
      setState(() {
        _returning = false;
        _restoreError =
            'The camera reported a mode change, but normal USB Mass Storage mode could not be verified.';
      });
      return;
    }

    final purpose = _returnPurpose!;
    await ref.read(cameraProvider.notifier).closeDevice();
    if (!mounted) return;

    setState(() {
      _returning = false;
      _returnPurpose = null;
      _returnStarted = false;
      _deployAccepted = false;
      _startingDeploy = false;
      _restoreError = null;
      if (purpose == _ReturnPurpose.deploymentSuccess) {
        _completed = true;
        _refused = false;
        _workflowError = null;
      } else if (purpose == _ReturnPurpose.refusal) {
        _refused = true;
        _completed = false;
        _workflowError = null;
      } else if (purpose == _ReturnPurpose.deploymentFailure) {
        _returnVerifiedAfterFailure = true;
        _workflowError = _deploymentFailure?.message.isNotEmpty == true
            ? _deploymentFailure!.message
            : 'The extension deployment did not complete.';
      }
    });
  }

  Future<void> _retryReturnToNormal() async {
    if (!mounted) return;
    _returnStarted = false;
    final purpose = _returnPurpose ??
        (_deploymentFailure != null
            ? _ReturnPurpose.deploymentFailure
            : _ReturnPurpose.manualRecovery);
    _beginReturnToNormal(purpose);
  }

  Future<void> _retryPrimaryAction(CameraDevice? detected) async {
    final camera = ref.read(cameraProvider);
    if (camera is Connected && camera.vendorId == 0x054C) {
      if (camera.productId == 0x0BFF) {
        await _startOrCheckCamera();
      } else if (camera.productId == 0x0336) {
        _m2StartedForConnection = false;
        await _startM2ProbeIfNeeded(force: true);
      }
      return;
    }
    if (detected != null) {
      await _connect(detected);
    } else {
      await _refreshDevices();
    }
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<M1SwitchStatus>(m1StatusProvider, _onM1Changed);
    ref.listen<M2SessionStatus>(m2StatusProvider, _onM2Changed);
    ref.listen<M3SessionStatus>(m3StatusProvider, _onM3Changed);

    final connection = ref.watch(cameraProvider);
    final camera = connection is Connected ? connection : null;
    final m1 = ref.watch(m1StatusProvider);
    final m2 = ref.watch(m2StatusProvider);
    final m3 = ref.watch(m3StatusProvider);
    final payloadState = ref.watch(m3PayloadSelectionProvider);
    final detectedDevices = ref.read(cameraProvider.notifier).detectedDevices;

    CameraDevice? detectedCamera;
    for (final device in detectedDevices) {
      if (device.vendorId == 0x054C &&
          (device.productId == 0x0BFF || device.productId == 0x0336)) {
        detectedCamera = device;
        break;
      }
    }

    final massStorageConnected = camera?.vendorId == 0x054C && camera?.productId == 0x0BFF;
    final serviceModeConnected = camera?.vendorId == 0x054C && camera?.productId == 0x0336;
    final m2Ready = serviceModeConnected &&
        m2.deviceId == camera?.deviceId &&
        isM2ReadyForM3(m2);
    final selectedDescriptor = _descriptorById(payloadState, _selectedPayloadId);
    final previewDescriptor = _descriptorById(payloadState, _previewPayloadId);

    final Widget workflow;
    if (_completed) {
      workflow = _buildOutcome(
        icon: LucideIcons.checkCircle,
        title: 'You’re all set',
        message:
            'The extension is loaded in camera RAM and the camera is back in normal USB mode. You can safely disconnect the cable and enjoy the Extension Menu.',
        actionLabel: 'Done',
        onAction: () => setState(() {
          _completed = false;
          _selectedPayloadId = null;
          _previewPayloadId = null;
          _deploymentFailure = null;
          _returnVerifiedAfterFailure = false;
        }),
      );
    } else if (_refused) {
      workflow = _buildOutcome(
        icon: LucideIcons.info,
        title: 'No changes made',
        message:
            'You declined the deployment. The camera has been returned to normal USB mode. No extension was loaded.',
        actionLabel: 'Done',
        onAction: () => setState(() {
          _refused = false;
          _selectedPayloadId = null;
          _previewPayloadId = null;
        }),
      );
    } else if (m3.isPoisonedRebootRequired) {
      workflow = Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _buildPoisonedState(m3, serviceModeConnected == true, recovering: _returning),
          if (_returning) ...[
            const SizedBox(height: 12),
            _buildProgress(
              title: 'Restoring camera',
              message: 'Returning to normal USB mode where possible. A full power-cycle is still required before another deployment.',
              detail: m1.message,
            ),
          ],
        ],
      );
    } else if (_returning) {
      workflow = _buildProgress(
        title: 'Restoring camera',
        message: 'Returning the camera to normal USB mode and checking the connection…',
        detail: m1.message,
      );
    } else if (_startingDeploy || m3.isRunning) {
      workflow = _buildDeploymentProgress(m3);
    } else if (_restoreError != null) {
      workflow = _buildRestoreError(_restoreError!, serviceModeConnected == true);
    } else if (_deploymentFailure != null) {
      workflow = _buildDeploymentFailure(_deploymentFailure!);
    } else if (m2Ready) {
      workflow = _buildReadyState(
        payloadState: payloadState,
        selectedDescriptor: selectedDescriptor,
        previewDescriptor: previewDescriptor,
      );
    } else if (_startingM1 || _startingM2 || m1.isRunning || m2.isRunning) {
      final checkingM2 = serviceModeConnected == true || _startingM2 || m2.isRunning;
      workflow = _buildProgress(
        title: checkingM2 ? 'Checking compatibility' : 'Connecting to camera',
        message: checkingM2
            ? 'Reading camera identity and firmware. This check does not install anything.'
            : 'Switching the camera to Service Mode. It may disconnect and reappear as a new USB device.',
        detail: checkingM2 ? m2.message : m1.message,
      );
    } else if (connection is PermissionPending || connection is Connecting) {
      final awaitingPermission = connection is PermissionPending;
      workflow = _buildProgress(
        title: awaitingPermission ? 'Allow USB access' : 'Connecting to camera',
        message: awaitingPermission
            ? 'Approve the Android USB access prompt to let the app connect to your camera.'
            : 'Opening the camera USB connection…',
        detail: awaitingPermission
            ? 'Choose the A7R III and allow access when Android asks.'
            : 'Please keep the OTG cable connected.',
      );
    } else if (_workflowError != null ||
        m1.isFailed ||
        m2.isFailed ||
        connection is ConnectionErrorState ||
        (m2.isReady && !m2Ready)) {
      final message = _workflowError ??
          (connection is ConnectionErrorState
              ? connection.message
              : m2.isFailed
                  ? m2.message
                  : m1.message.isNotEmpty
                      ? m1.message
                      : 'The camera could not be verified.');
      workflow = _buildErrorState(
        message: message,
        code: connection is ConnectionErrorState
            ? connection.code
            : m2.errorCode ?? m1.errorCode,
        detected: detectedCamera,
        serviceModeConnected: serviceModeConnected == true,
      );
    } else if (serviceModeConnected == true) {
      workflow = _buildConnectedState(
        title: 'Camera connected',
        description:
            'Start the read-only compatibility check. The camera is already in Service Mode; no extension will be deployed yet.',
        actionLabel: _startingM2 ? 'Checking…' : 'Check compatibility',
        onAction: _startingM2 ? null : () => _startM2ProbeIfNeeded(force: true),
      );
    } else if (massStorageConnected == true) {
      workflow = _buildConnectedState(
        title: 'Camera connected',
        description:
            'Start will temporarily switch the camera to Service Mode and read its identity and firmware to check compatibility. Nothing is deployed at this stage.',
        actionLabel: _startingM1 ? 'Starting…' : 'Start',
        onAction: _startingM1 ? null : _startOrCheckCamera,
      );
    } else if (detectedCamera != null) {
      workflow = _buildDetectedState(detectedCamera);
    } else {
      workflow = _buildWaitingState();
    }

    return Scaffold(
      appBar: AppBar(
        title: const Text('A7R III Extension'),
      ),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(20, 14, 20, 28),
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 520),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _buildBrandHeader(),
                  const SizedBox(height: 28),
                  AnimatedSwitcher(
                    duration: const Duration(milliseconds: 220),
                    child: KeyedSubtree(
                      key: ValueKey<String>(
                        _workflowKey(
                          completed: _completed,
                          refused: _refused,
                          returning: _returning,
                          deploying: m3.isRunning || _startingDeploy,
                          ready: m2Ready,
                          connected: camera != null,
                          detected: detectedCamera != null,
                          error: _workflowError ?? _restoreError,
                        ),
                      ),
                      child: workflow,
                    ),
                  ),
                  const SizedBox(height: 24),
                  _buildConnectionFootnote(camera, m1, m2, m3),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  String _workflowKey({
    required bool completed,
    required bool refused,
    required bool returning,
    required bool deploying,
    required bool ready,
    required bool connected,
    required bool detected,
    required String? error,
  }) {
    if (completed) return 'success';
    if (refused) return 'refused';
    if (returning) return 'restoring';
    if (deploying) return 'deploying';
    if (error != null) return 'error';
    if (ready) return 'ready';
    if (connected) return 'connected';
    if (detected) return 'detected';
    return 'waiting';
  }

  Widget _buildBrandHeader() {
    final theme = Theme.of(context);
    return Row(
      children: [
        Container(
          width: 48,
          height: 48,
          decoration: BoxDecoration(
            color: theme.colorScheme.primaryContainer,
            borderRadius: BorderRadius.circular(15),
          ),
          child: Icon(
            LucideIcons.camera,
            color: theme.colorScheme.onPrimaryContainer,
            size: 25,
          ),
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'SONY ALPHA 7R III',
                style: theme.textTheme.labelMedium?.copyWith(
                  letterSpacing: 1.2,
                  fontWeight: FontWeight.w700,
                  color: theme.colorScheme.primary,
                ),
              ),
              const SizedBox(height: 3),
              Text(
                'Camera connection',
                style: theme.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700),
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildWaitingState() => _StatePanel(
        icon: LucideIcons.usb,
        title: 'Connect your camera',
        description:
            'Connect your A7R III using USB OTG and set USB Connection to Mass Storage. Allow USB access if Android asks.',
        child: _PrimaryAction(
          label: 'Refresh',
          icon: LucideIcons.refreshCw,
          onPressed: _refreshDevices,
        ),
      );

  Widget _buildDetectedState(CameraDevice device) => _StatePanel(
        icon: LucideIcons.camera,
        title: 'Camera detected',
        description:
            'A Sony camera is connected over USB OTG. Connect to establish a secure session.',
        detail: device.deviceName,
        child: _PrimaryAction(
          label: 'Connect',
          icon: LucideIcons.arrowRight,
          onPressed: () => _connect(device),
        ),
      );

  Widget _buildConnectedState({
    required String title,
    required String description,
    required String actionLabel,
    required VoidCallback? onAction,
  }) =>
      _StatePanel(
        icon: LucideIcons.camera,
        title: title,
        description: description,
        child: _PrimaryAction(label: actionLabel, icon: LucideIcons.arrowRight, onPressed: onAction),
      );

  Widget _buildProgress({
    required String title,
    required String message,
    required String detail,
  }) =>
      _StatePanel(
        title: title,
        description: message,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 8),
            const Center(child: SizedBox.square(dimension: 38, child: CircularProgressIndicator(strokeWidth: 3))),
            const SizedBox(height: 18),
            _CurrentLogLine(message: detail.isNotEmpty ? detail : 'Please keep the camera connected.'),
          ],
        ),
      );

  Widget _buildReadyState({
    required M3PayloadSelectionState payloadState,
    required M3PayloadDescriptor? selectedDescriptor,
    required M3PayloadDescriptor? previewDescriptor,
  }) {
    final theme = Theme.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _StatePanel(
          icon: LucideIcons.shieldCheck,
          title: 'Camera ready',
          description:
              'Your ILCE-7RM3 and firmware passed the compatibility checks. Choose an extension flavor to continue.',
          child: const SizedBox.shrink(),
        ),
        const SizedBox(height: 22),
        Text(
          'CHOOSE YOUR FLAVOR',
          style: theme.textTheme.labelMedium?.copyWith(
            letterSpacing: 1.15,
            fontWeight: FontWeight.w700,
            color: theme.colorScheme.onSurfaceVariant,
          ),
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            _FlavorTile(
              label: 'Full',
              icon: LucideIcons.aperture,
              enabled: payloadState.catalogue.any((item) => item.id == 'v363_full'),
              selected: _selectedPayloadId == 'v363_full',
              onTap: () => setState(() => _previewPayloadId = 'v363_full'),
            ),
            const SizedBox(width: 8),
            _FlavorTile(
              label: 'Video',
              icon: LucideIcons.video,
              enabled: _idForFamily(payloadState, 'video') != null,
              selected: _selectedPayloadId?.contains('video') == true,
              onTap: () => setState(() => _previewPayloadId = _idForFamily(payloadState, 'video')),
            ),
            const SizedBox(width: 8),
            _FlavorTile(
              label: 'Photo',
              icon: LucideIcons.camera,
              enabled: _idForFamily(payloadState, 'photo') != null,
              selected: _selectedPayloadId?.contains('photo') == true,
              onTap: () => setState(() => _previewPayloadId = _idForFamily(payloadState, 'photo')),
            ),
            const SizedBox(width: 8),
            _FlavorTile(
              label: 'Lite',
              icon: LucideIcons.feather,
              enabled: _idForFamily(payloadState, 'lite') != null,
              selected: _selectedPayloadId?.contains('lite') == true,
              onTap: () => setState(() => _previewPayloadId = _idForFamily(payloadState, 'lite')),
            ),
          ],
        ),
        if (payloadState.isLoading) ...[
          const SizedBox(height: 14),
          const LinearProgressIndicator(),
        ],
        if (payloadState.errorMessage != null) ...[
          const SizedBox(height: 12),
          _InlineNotice(message: 'Flavor catalogue unavailable: ${payloadState.errorMessage}', isError: true),
          TextButton(
            onPressed: () => ref.read(m3PayloadSelectionProvider.notifier).refreshCatalogue(),
            child: const Text('Reload flavors'),
          ),
        ],
        if (previewDescriptor != null) ...[
          const SizedBox(height: 16),
          _FlavorPreview(
            descriptor: previewDescriptor,
            isSelected: _selectedPayloadId == previewDescriptor.id,
            onSelect: () {
              final success = ref
                  .read(m3PayloadSelectionProvider.notifier)
                  .selectPayload(previewDescriptor.id);
              if (success) setState(() => _selectedPayloadId = previewDescriptor.id);
            },
            onSeeFeatures: () => _openFeatures(previewDescriptor),
          ),
        ],
        if (selectedDescriptor != null) ...[
          const SizedBox(height: 16),
          Text(
            'Selected: ${selectedDescriptor.displayName}',
            style: theme.textTheme.bodyMedium?.copyWith(
              color: theme.colorScheme.primary,
              fontWeight: FontWeight.w600,
            ),
          ),
          const SizedBox(height: 12),
          _PrimaryAction(
            label: 'Deploy',
            icon: LucideIcons.arrowRight,
            onPressed: () => _showDisclosure(selectedDescriptor),
          ),
        ],
        if (_selectedPayloadId != null && selectedDescriptor == null) ...[
          const SizedBox(height: 12),
          const _InlineNotice(
            message: 'This flavor is no longer available. Choose an available flavor.',
            isError: true,
          ),
        ],
        if (payloadState.catalogue.isEmpty && !payloadState.isLoading) ...[
          const SizedBox(height: 12),
          const _InlineNotice(
            message: 'No validated extension flavors are currently available.',
            isError: true,
          ),
        ],
      ],
    );
  }

  Future<void> _openFeatures(M3PayloadDescriptor descriptor) async {
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetContext) {
        final theme = Theme.of(sheetContext);
        return SafeArea(
          child: FractionallySizedBox(
            heightFactor: 0.78,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(24, 8, 24, 24),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(descriptor.displayName, style: theme.textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w700)),
                  const SizedBox(height: 4),
                  Text(
                    'Upstream release ${descriptor.releaseVersion}',
                    style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.primary),
                  ),
                  const SizedBox(height: 18),
                  Text('Included features', style: theme.textTheme.titleMedium),
                  const SizedBox(height: 6),
                  Text(
                    'This Full deployment loads the userspace extension together with the pinned a7r3_fl4.ko kernel module and the default 18-look LUT bundle. KMOD-backed features in the catalogue can now use that module. Dual HUD remains in pass-through mode until this app generates and stages the camera-specific v2 runtime payload.',
                    style: theme.textTheme.bodySmall?.copyWith(
                      color: theme.colorScheme.onSurfaceVariant,
                      height: 1.35,
                    ),
                  ),
                  const SizedBox(height: 10),
                  Expanded(
                    child: descriptor.features.isEmpty
                        ? const Center(child: Text('No feature manifest is available for this flavor.'))
                        : ListView.separated(
                            itemCount: descriptor.features.length,
                            separatorBuilder: (_, __) => const Divider(height: 1),
                            itemBuilder: (_, index) => ListTile(
                              contentPadding: EdgeInsets.zero,
                              leading: Icon(LucideIcons.check, color: theme.colorScheme.primary, size: 19),
                              title: Text(_humanizeFeature(descriptor.features[index])),
                              dense: true,
                            ),
                          ),
                  ),
                  Text(
                    'Build profile: ${descriptor.buildProfile}',
                    style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
                  ),
                  const SizedBox(height: 12),
                  SizedBox(
                    width: double.infinity,
                    child: OutlinedButton(
                      onPressed: () => Navigator.of(sheetContext).pop(),
                      child: const Text('Close'),
                    ),
                  ),
                ],
              ),
            ),
          ),
        );
      },
    );
  }

  String? _idForFamily(M3PayloadSelectionState state, String family) {
    for (final item in state.catalogue) {
      if (item.id.toLowerCase().contains(family)) return item.id;
    }
    return null;
  }

  Widget _buildDeploymentProgress(M3SessionStatus status) {
    final stage = status.message.isNotEmpty ? status.message : 'Preparing deployment…';
    final logLine = status.addonLogTail?.trim().isNotEmpty == true
        ? status.addonLogTail!.trim().split('\n').last
        : stage;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _StatePanel(
          title: 'Installing extension',
          description: stage,
          child: Column(
            children: [
              const SizedBox(height: 8),
              const Center(child: SizedBox.square(dimension: 42, child: CircularProgressIndicator(strokeWidth: 3))),
              const SizedBox(height: 18),
              _CurrentLogLine(message: logLine),
            ],
          ),
        ),
        if (status.cancelAllowed) ...[
          const SizedBox(height: 14),
          OutlinedButton.icon(
            onPressed: () async {
              final result = await ref.read(m3StatusProvider.notifier).cancelM3Deploy();
              if (!mounted || result['cancelAccepted'] == true) return;
              ScaffoldMessenger.of(context).showSnackBar(
                SnackBar(content: Text(result['cancelMessage'] as String? ?? 'Cancellation is no longer available.')),
              );
            },
            icon: const Icon(Icons.stop_circle_outlined),
            label: const Text('Cancel safely'),
          ),
        ] else ...[
          const SizedBox(height: 12),
          Text(
            'Finalising — keep the camera connected. This stage cannot be safely interrupted.',
            textAlign: TextAlign.center,
            style: Theme.of(context).textTheme.bodySmall?.copyWith(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
          ),
        ],
        const SizedBox(height: 14),
        _TechnicalDetails(
          title: 'Deployment details',
          lines: [
            'State: ${status.state}',
            if (status.payloadId != null) 'Flavor: ${status.payloadId}',
            if (status.releaseVersion != null) 'Release: ${status.releaseVersion}',
            if (status.errorCode != null) 'Error: ${status.errorCode}',
            ...status.warnings,
            if (status.addonLogTail?.isNotEmpty == true) status.addonLogTail!,
          ],
        ),
      ],
    );
  }

  Widget _buildPoisonedState(
    M3SessionStatus status,
    bool serviceModeConnected, {
    bool recovering = false,
  }) {
    return _StatePanel(
      icon: LucideIcons.alertTriangle,
      title: 'Camera recovery required',
      isError: true,
      detail: _restoreError,
      description:
          'The deployment may have left the camera process in an uncertain state. Fully power-cycle the camera (power off, remove and reinsert the battery), then restart this app before trying again. The safety lock remains active for the lifetime of this app process.',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (serviceModeConnected && !recovering) ...[
            OutlinedButton(
              onPressed: () => _beginReturnToNormal(_ReturnPurpose.manualRecovery),
              child: const Text('Return to Normal USB Mode'),
            ),
            const SizedBox(height: 8),
          ],
          _TechnicalDetails(
            title: 'Technical details',
            lines: [
              'State: ${status.state}',
              if (status.errorCode != null) 'Code: ${status.errorCode}',
              if (status.message.isNotEmpty) status.message,
              if (status.munmapSkipped) 'Cleanup skipped because camera state is uncertain.',
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildDeploymentFailure(M3SessionStatus status) {
    final restored = _returnVerifiedAfterFailure;
    final camera = ref.read(cameraProvider);
    return _StatePanel(
      icon: LucideIcons.alertTriangle,
      title: 'Deployment did not complete',
      isError: true,
      description: restored
          ? 'The extension was not confirmed as loaded. The camera has been returned to normal USB mode.'
          : 'The extension was not confirmed as loaded. Check the details and restore the camera before retrying.',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _TechnicalDetails(
            title: 'What happened',
            lines: [
              if (status.errorCode != null) 'Code: ${status.errorCode}',
              status.message,
              if (status.dlerrorText != null) 'Loader: ${status.dlerrorText}',
            ],
          ),
          const SizedBox(height: 14),
          if (restored)
            _PrimaryAction(label: 'Refresh camera', icon: LucideIcons.refreshCw, onPressed: _refreshDevices)
          else if (camera is Connected && camera.productId == 0x0336)
            OutlinedButton(
              onPressed: () => _beginReturnToNormal(_ReturnPurpose.manualRecovery),
              child: const Text('Return to Normal USB Mode'),
            ),
        ],
      ),
    );
  }

  Widget _buildRestoreError(String message, bool serviceModeConnected) {
    return _StatePanel(
      icon: LucideIcons.alertTriangle,
      title: 'Normal USB mode not verified',
      isError: true,
      description: _deploymentFailure?.isLoaded == true
          ? 'The extension loaded successfully, but the camera could not be confirmed back in normal USB mode. Do not disconnect the cable yet.'
          : 'The camera has not been confirmed back in normal USB mode. Deployment was not started.',
      detail: message,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _PrimaryAction(
            label: 'Retry return to normal USB mode',
            icon: LucideIcons.rotateCcw,
            onPressed: _retryReturnToNormal,
          ),
          if (serviceModeConnected) ...[
            const SizedBox(height: 8),
            Text(
              'Keep the camera connected while recovery is attempted.',
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildErrorState({
    required String message,
    required String? code,
    required CameraDevice? detected,
    required bool serviceModeConnected,
  }) {
    final camera = ref.read(cameraProvider);
    return _StatePanel(
      icon: LucideIcons.alertTriangle,
      title: 'We couldn’t continue',
      description: message,
      isError: true,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _PrimaryAction(
            label: serviceModeConnected ? 'Retry compatibility check' : 'Try again',
            icon: LucideIcons.rotateCcw,
            onPressed: () => _retryPrimaryAction(detected),
          ),
          if (serviceModeConnected || (camera is Connected && camera.productId == 0x0336)) ...[
            const SizedBox(height: 8),
            OutlinedButton(
              onPressed: () => _beginReturnToNormal(_ReturnPurpose.manualRecovery),
              child: const Text('Return to Normal USB Mode'),
            ),
          ],
          if (code != null) ...[
            const SizedBox(height: 8),
            _TechnicalDetails(title: 'Error details', lines: ['Code: $code']),
          ],
        ],
      ),
    );
  }

  Widget _buildOutcome({
    required IconData icon,
    required String title,
    required String message,
    required String actionLabel,
    required VoidCallback onAction,
  }) =>
      _StatePanel(
        icon: icon,
        title: title,
        description: message,
        child: _PrimaryAction(label: actionLabel, icon: LucideIcons.check, onPressed: onAction),
      );

  Widget _buildConnectionFootnote(
    Connected? camera,
    M1SwitchStatus m1,
    M2SessionStatus m2,
    M3SessionStatus m3,
  ) {
    final status = camera == null
        ? 'Waiting for USB camera'
        : camera.productId == 0x0336
            ? 'Service connection active'
            : camera.productId == 0x0BFF
                ? 'Mass Storage connection active'
                : 'USB connection active';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Divider(color: Theme.of(context).dividerColor),
        Row(
          children: [
            Icon(
              camera == null ? Icons.circle_outlined : Icons.circle,
              size: 9,
              color: camera == null ? Theme.of(context).colorScheme.outline : Theme.of(context).colorScheme.primary,
            ),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                status,
                style: Theme.of(context).textTheme.bodySmall?.copyWith(
                      color: Theme.of(context).colorScheme.onSurfaceVariant,
                    ),
              ),
            ),
            TextButton(
              onPressed: () => _showTechnicalStatus(m1, m2, m3),
              child: const Text('Details'),
            ),
          ],
        ),
      ],
    );
  }

  Future<void> _showTechnicalStatus(
    M1SwitchStatus m1,
    M2SessionStatus m2,
    M3SessionStatus m3,
  ) async {
    await showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      isScrollControlled: true,
      builder: (sheetContext) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(22),
          child: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('Connection diagnostics', style: Theme.of(sheetContext).textTheme.titleLarge),
                const SizedBox(height: 14),
                _TechnicalDetails(
                  title: 'Camera transition',
                  lines: ['${m1.state}: ${m1.message}', if (m1.errorCode != null) 'Code: ${m1.errorCode}'],
                ),
                _TechnicalDetails(
                  title: 'Compatibility',
                  lines: [
                    '${m2.state}: ${m2.message}',
                    if (m2.errorCode != null) 'Code: ${m2.errorCode}',
                    if (m2.report?.modelName != null) 'Model: ${m2.report!.modelName}',
                    if (m2.report?.buildNumber != null) 'Build: ${m2.report!.buildNumber}',
                    if (m2.report != null) 'Compatibility: ${m2.report!.compatibilityStatus}',
                    'PING: ${m2.pingOk ? 'OK' : 'Not verified'}',
                  ],
                ),
                _TechnicalDetails(
                  title: 'Extension deployment',
                  lines: [
                    '${m3.state}: ${m3.message}',
                    if (m3.errorCode != null) 'Code: ${m3.errorCode}',
                    if (m3.payloadId != null) 'Flavor: ${m3.payloadId}',
                    if (m3.releaseVersion != null) 'Release: ${m3.releaseVersion}',
                    if (m3.pid != null) 'Target PID: ${m3.pid}',
                    ...m3.warnings,
                    if (m3.addonLogTail?.isNotEmpty == true) m3.addonLogTail!,
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _StatePanel extends StatelessWidget {
  const _StatePanel({
    required this.title,
    required this.description,
    required this.child,
    this.icon,
    this.detail,
    this.isError = false,
  });

  final IconData? icon;
  final String title;
  final String description;
  final String? detail;
  final Widget child;
  final bool isError;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final accent = isError ? theme.colorScheme.error : theme.colorScheme.primary;
    return Container(
      padding: const EdgeInsets.all(22),
      decoration: BoxDecoration(
        color: theme.colorScheme.surfaceContainerLow,
        borderRadius: BorderRadius.circular(24),
        border: Border.all(
          color: isError
              ? theme.colorScheme.error.withValues(alpha: 0.35)
              : theme.colorScheme.outlineVariant.withValues(alpha: 0.65),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (icon != null) ...[
            Center(
              child: Container(
                width: 64,
                height: 64,
                decoration: BoxDecoration(
                  color: accent.withValues(alpha: 0.12),
                  borderRadius: BorderRadius.circular(20),
                ),
                child: Icon(icon, size: 31, color: accent),
              ),
            ),
            const SizedBox(height: 18),
          ],
          Text(
            title,
            textAlign: TextAlign.center,
            style: theme.textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 9),
          Text(
            description,
            textAlign: TextAlign.center,
            style: theme.textTheme.bodyMedium?.copyWith(
              height: 1.45,
              color: theme.colorScheme.onSurfaceVariant,
            ),
          ),
          if (detail != null && detail!.isNotEmpty) ...[
            const SizedBox(height: 12),
            Text(
              detail!,
              textAlign: TextAlign.center,
              style: theme.textTheme.bodySmall?.copyWith(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
          ],
          if (child is! SizedBox) ...[
            const SizedBox(height: 22),
            child,
          ],
        ],
      ),
    );
  }
}

class _PrimaryAction extends StatelessWidget {
  const _PrimaryAction({
    required this.label,
    required this.icon,
    required this.onPressed,
  });

  final String label;
  final IconData icon;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) => SizedBox(
        height: 54,
        width: double.infinity,
        child: FilledButton.icon(
          onPressed: onPressed,
          icon: Icon(icon, size: 19),
          label: Text(label, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 16)),
        ),
      );
}

class _FlavorTile extends StatelessWidget {
  const _FlavorTile({
    required this.label,
    required this.icon,
    required this.enabled,
    required this.selected,
    required this.onTap,
  });

  final String label;
  final IconData icon;
  final bool enabled;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Expanded(
      child: Semantics(
        button: true,
        enabled: enabled,
        selected: selected,
        label: '$label flavor${enabled ? '' : ', unavailable'}',
        child: InkWell(
          onTap: enabled ? onTap : null,
          borderRadius: BorderRadius.circular(17),
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 160),
            height: 88,
            padding: const EdgeInsets.symmetric(vertical: 11, horizontal: 3),
            decoration: BoxDecoration(
              color: selected ? scheme.primaryContainer : scheme.surfaceContainerLow,
              borderRadius: BorderRadius.circular(17),
              border: Border.all(
                width: selected ? 1.7 : 1,
                color: selected ? scheme.primary : scheme.outlineVariant.withValues(alpha: 0.75),
              ),
            ),
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Icon(
                  icon,
                  size: 23,
                  color: !enabled
                      ? scheme.onSurface.withValues(alpha: 0.30)
                      : selected
                          ? scheme.onPrimaryContainer
                          : scheme.onSurfaceVariant,
                ),
                const SizedBox(height: 7),
                Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.labelMedium?.copyWith(
                    fontWeight: FontWeight.w700,
                    color: !enabled
                        ? scheme.onSurface.withValues(alpha: 0.36)
                        : selected
                            ? scheme.onPrimaryContainer
                            : scheme.onSurface,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _FlavorPreview extends StatelessWidget {
  const _FlavorPreview({
    required this.descriptor,
    required this.isSelected,
    required this.onSelect,
    required this.onSeeFeatures,
  });

  final M3PayloadDescriptor descriptor;
  final bool isSelected;
  final VoidCallback onSelect;
  final VoidCallback onSeeFeatures;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(20),
        border: Border.all(color: theme.colorScheme.outlineVariant),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  descriptor.displayName,
                  style: theme.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700),
                ),
              ),
              _ValidationLabel(status: descriptor.validationStatus),
            ],
          ),
          const SizedBox(height: 7),
          Text(descriptor.description, style: theme.textTheme.bodyMedium?.copyWith(height: 1.4)),
          const SizedBox(height: 14),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              _MetadataChip(label: descriptor.releaseVersion),
              _MetadataChip(label: _formatBytes(descriptor.sizeBytes)),
              _MetadataChip(label: descriptor.isMultiChunk ? 'Multi-chunk' : 'Single-chunk'),
            ],
          ),
          const SizedBox(height: 10),
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton.icon(
              onPressed: onSeeFeatures,
              icon: const Icon(LucideIcons.list, size: 17),
              label: const Text('See all features'),
              style: TextButton.styleFrom(padding: EdgeInsets.zero),
            ),
          ),
          const SizedBox(height: 4),
          SizedBox(
            height: 48,
            child: FilledButton(
              onPressed: isSelected ? null : onSelect,
              child: Text(isSelected ? 'Selected' : 'Select this flavor'),
            ),
          ),
        ],
      ),
    );
  }
}

class _ValidationLabel extends StatelessWidget {
  const _ValidationLabel({required this.status});
  final String status;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final validated = status == 'PHYSICALLY_VALIDATED';
    final color = validated ? theme.colorScheme.primary : theme.colorScheme.tertiary;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 5),
      decoration: BoxDecoration(color: color.withValues(alpha: 0.12), borderRadius: BorderRadius.circular(30)),
      child: Text(
        validated ? 'Userspace tested' : 'Not camera-tested',
        style: theme.textTheme.labelSmall?.copyWith(color: color, fontWeight: FontWeight.w700),
      ),
    );
  }
}

class _MetadataChip extends StatelessWidget {
  const _MetadataChip({required this.label});
  final String label;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: theme.colorScheme.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(30),
      ),
      child: Text(label, style: theme.textTheme.labelSmall),
    );
  }
}

class _CurrentLogLine extends StatelessWidget {
  const _CurrentLogLine({required this.message});
  final String message;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Container(
      height: 42,
      padding: const EdgeInsets.symmetric(horizontal: 11),
      decoration: BoxDecoration(
        color: theme.colorScheme.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(11),
      ),
      child: Row(
        children: [
          const SizedBox.square(dimension: 13, child: CircularProgressIndicator(strokeWidth: 1.8)),
          const SizedBox(width: 10),
          Expanded(
            child: Text(
              message,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: theme.textTheme.bodySmall?.copyWith(fontFamily: 'monospace'),
            ),
          ),
        ],
      ),
    );
  }
}

class _InlineNotice extends StatelessWidget {
  const _InlineNotice({required this.message, this.isError = false});
  final String message;
  final bool isError;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final color = isError ? theme.colorScheme.error : theme.colorScheme.primary;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: color.withValues(alpha: 0.25)),
      ),
      child: Text(message, style: theme.textTheme.bodySmall?.copyWith(color: color)),
    );
  }
}

class _TechnicalDetails extends StatelessWidget {
  const _TechnicalDetails({required this.title, required this.lines});
  final String title;
  final List<String> lines;

  @override
  Widget build(BuildContext context) {
    if (lines.isEmpty) return const SizedBox.shrink();
    final theme = Theme.of(context);
    return ExpansionTile(
      tilePadding: EdgeInsets.zero,
      childrenPadding: const EdgeInsets.only(bottom: 8),
      title: Text(title, style: theme.textTheme.titleSmall),
      children: [
        ...lines.where((line) => line.trim().isNotEmpty).map(
              (line) => Padding(
                padding: const EdgeInsets.only(bottom: 5),
                child: Align(
                  alignment: Alignment.centerLeft,
                  child: SelectableText(
                    line,
                    style: theme.textTheme.bodySmall?.copyWith(fontFamily: 'monospace'),
                  ),
                ),
              ),
            ),
      ],
    );
  }
}

class _DeploymentDisclosure extends StatefulWidget {
  const _DeploymentDisclosure({required this.descriptor});
  final M3PayloadDescriptor descriptor;

  @override
  State<_DeploymentDisclosure> createState() => _DeploymentDisclosureState();
}

class _DeploymentDisclosureState extends State<_DeploymentDisclosure> {
  bool _understood = false;

  @override
  Widget build(BuildContext context) {
    final descriptor = widget.descriptor;
    return PopScope(
      canPop: false,
      child: AlertDialog(
        title: const Text('Before you deploy'),
        content: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '${descriptor.displayName} · ${descriptor.releaseVersion}',
                style: const TextStyle(fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 4),
              Text(
                'Payload ID: ${descriptor.id}',
                style: Theme.of(context).textTheme.bodySmall,
              ),
              const SizedBox(height: 5),
              Text(
                '${_formatBytes(descriptor.sizeBytes)} · ${descriptor.validationStatus == 'PHYSICALLY_VALIDATED' ? 'Userspace payload camera-tested; KMOD path awaits physical validation' : 'Not camera-tested'}',
              ),
              const SizedBox(height: 14),
              const Text(
                "The app applies a best-effort temporary wake lock, prepares /tmp_bt (including a temporary tmpfs remount up to 16 MiB when needed), stages the selected Full extension and helper files, stages a7r3_fl4.ko (51,088 bytes) and default-18.bin (38,832 bytes), inserts the kernel module into the camera's running Linux kernel, then loads the userspace extension into im.elf.",
              ),
              const SizedBox(height: 10),
              const Text(
                "This Full run includes a7r3_fl4.ko and the default-18.bin 18-look pack. The kernel module supplies the release's kernel-dependent hooks, including 14-bit Bulb RAW, native 4:3, RAW-processing bypass, AWB extensions, and LUT processing where supported. Some controls still need to be enabled in-camera; PTP RAW remains off by default. This run does not import additional user LUT packs.",
              ),
              const SizedBox(height: 10),
              const Text(
                'This is a volatile RAM operation, not a firmware update or permanent installation. No flash write is intended. The app does not call rmmod or dlclose. Once inserted, the kernel module and loaded extension may remain active until a full cold power-cycle (power off, remove and reinsert the battery). If module insertion succeeds but a later deployment stage fails, the module may remain loaded until that power-cycle.',
              ),
              const SizedBox(height: 10),
              const Text(
                'A normal power OFF/ON did not clear the RAM-loaded extension on the physically tested ILCE-7RM3 FW 3.10. Remove and reinsert the battery for a full cold power-cycle before another clean test run.',
              ),
              const SizedBox(height: 10),
              const Text(
                'Keep the USB OTG cable secure and the camera battery charged. Once the final ptrace stage begins, deployment cannot be safely cancelled. An uncertain ptrace failure requires a full camera power-cycle before another attempt.',
              ),
              const SizedBox(height: 12),
              CheckboxListTile(
                contentPadding: EdgeInsets.zero,
                controlAffinity: ListTileControlAffinity.leading,
                value: _understood,
                onChanged: (value) => setState(() => _understood = value ?? false),
                title: const Text(
                  'I understand these risks and authorize this deployment once.',
                  style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
                ),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(false),
            child: const Text('Refuse'),
          ),
          FilledButton(
            onPressed: _understood ? () => Navigator.of(context).pop(true) : null,
            child: const Text('Accept & Deploy'),
          ),
        ],
      ),
    );
  }
}

M3PayloadDescriptor? _descriptorById(M3PayloadSelectionState state, String? id) {
  if (id == null) return null;
  for (final descriptor in state.catalogue) {
    if (descriptor.id == id) return descriptor;
  }
  return null;
}

String _formatBytes(int bytes) {
  if (bytes >= 1024 * 1024) return '${(bytes / (1024 * 1024)).toStringAsFixed(2)} MB';
  if (bytes >= 1024) return '${(bytes / 1024).toStringAsFixed(0)} KB';
  return '$bytes B';
}

String _humanizeFeature(String feature) => feature
    .replaceAll('_', ' ')
    .replaceAll('usb', 'USB')
    .replaceAll('i18n', 'Languages')
    .replaceAll('en zh', 'English / Chinese');
