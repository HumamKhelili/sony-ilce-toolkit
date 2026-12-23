import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/app/widgets/app_card.dart';
import 'package:sony_ilce_toolkit/app/widgets/empty_state.dart';
import 'package:sony_ilce_toolkit/app/widgets/error_banner.dart';
import 'package:sony_ilce_toolkit/app/widgets/status_chip.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_connection_state.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_device.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_firmware.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';

class CameraConnectionScreen extends ConsumerStatefulWidget {
  const CameraConnectionScreen({super.key});

  @override
  ConsumerState<CameraConnectionScreen> createState() => _CameraConnectionScreenState();
}

class _CameraConnectionScreenState extends ConsumerState<CameraConnectionScreen> {
  @override
  void initState() {
    super.initState();
    Future.microtask(() => ref.read(cameraProvider.notifier).listDevices());
  }

  @override
  Widget build(BuildContext context) {
    final connectionState = ref.watch(cameraProvider);
    final m1Status = ref.watch(m1StatusProvider);
    final m2Status = ref.watch(m2StatusProvider);
    final m3Status = ref.watch(m3StatusProvider);
    final notifier = ref.read(cameraProvider.notifier);
    final m1Notifier = ref.read(m1StatusProvider.notifier);
    final m2Notifier = ref.read(m2StatusProvider.notifier);
    final m3Notifier = ref.read(m3StatusProvider.notifier);
    final devices = notifier.detectedDevices;
    final isConnectedService = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0336;

    return Scaffold(
      appBar: AppBar(
        title: const Text('Camera USB Connection'),
        actions: [
          IconButton(
            icon: const Icon(Icons.refresh),
            tooltip: 'Enumerate USB Devices',
            onPressed: () => notifier.listDevices(),
          ),
        ],
      ),
      body: SingleChildScrollView(
        padding: const EdgeInsets.all(16.0),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Current Connection Status Card
            _buildStatusHeader(context, connectionState),
            if (connectionState is Connected || m1Status.state != 'IDLE') ...[
              const SizedBox(height: 12),
              _buildM1ControlCard(context, connectionState, m1Status, m2Status, m1Notifier),
            ],
            if (isConnectedService || m2Status.state != 'IDLE') ...[
              const SizedBox(height: 12),
              _buildM2ProbeCard(context, connectionState, m1Status, m2Status, m2Notifier),
            ],
            if (isConnectedService || m3Status.state != 'IDLE') ...[
              const SizedBox(height: 12),
              _buildM3DeployCard(context, connectionState, m1Status, m2Status, m3Status, m3Notifier),
            ],
            const SizedBox(height: 20),
            Text(
              'Detected USB Devices (${devices.length})',
              style: Theme.of(context).textTheme.headlineMedium,
              overflow: TextOverflow.ellipsis,
              maxLines: 1,
            ),
            const SizedBox(height: 8),
            Text(
              'Select a compatible Sony Alpha camera to establish connection. USB hardware detection does not grant firmware verification until secure handshake.',
              style: Theme.of(context).textTheme.bodySmall,
              softWrap: true,
            ),
            const SizedBox(height: 12),
            devices.isEmpty
                ? EmptyState(
                    icon: Icons.usb_off,
                    title: 'No USB Devices Detected',
                    message: 'Plug in your Sony camera via USB OTG cable and tap Refresh.',
                    actionLabel: 'Scan USB Devices',
                    onAction: () => notifier.listDevices(),
                  )
                : ListView.builder(
                    shrinkWrap: true,
                    physics: const NeverScrollableScrollPhysics(),
                    itemCount: devices.length,
                    itemBuilder: (context, index) {
                      final device = devices[index];
                      final isConnected = connectionState is Connected && connectionState.deviceId == device.deviceId;

                      return Padding(
                        padding: const EdgeInsets.only(bottom: 12.0),
                        child: AppCard(
                          backgroundColor: isConnected ? Colors.green.withValues(alpha: 0.1) : null,
                          child: Row(
                            children: [
                              Icon(
                                device.isSonyCamera ? Icons.camera_alt : Icons.device_hub,
                                color: device.isSonyCamera ? Theme.of(context).colorScheme.primary : Colors.grey,
                                size: 32,
                              ),
                              const SizedBox(width: 16),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      device.deviceName,
                                      style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 16),
                                      overflow: TextOverflow.ellipsis,
                                      maxLines: 3,
                                    ),
                                    const SizedBox(height: 40),
                                    Text(
                                      'VID: ${device.vendorIdHex} | PID: ${device.productIdHex} | ID: ${device.deviceId}',
                                      style: const TextStyle(fontSize: 12),
                                      overflow: TextOverflow.ellipsis,
                                      maxLines: 5,
                                    ),
                                    const SizedBox(height: 60),
                                    Wrap(
                                      spacing: 8,
                                      runSpacing: 4,
                                      children: [
                                        StatusChip(
                                          label: device.isSonyCamera ? 'Sony Alpha' : 'Generic USB',
                                          color: device.isSonyCamera ? Colors.orange : Colors.grey,
                                        ),
                                        _buildDeviceFirmwareChip(device, m2Status),
                                      ],
                                    ),
                                  ],
                                ),
                              ),
                              const SizedBox(width: 8),
                              Flexible(
                                child: isConnected
                                    ? ElevatedButton.icon(
                                        onPressed: () => notifier.closeDevice(),
                                        icon: const Icon(Icons.link_off),
                                        label: const Text('Disconnect', overflow: TextOverflow.ellipsis, maxLines: 1),
                                        style: ElevatedButton.styleFrom(backgroundColor: Colors.red, foregroundColor: Colors.white),
                                      )
                                    : ElevatedButton.icon(
                                        onPressed: () => notifier.openDevice(device.deviceId),
                                        icon: const Icon(Icons.link),
                                        label: const Text('Connect', overflow: TextOverflow.ellipsis, maxLines: 1),
                                        style: ElevatedButton.styleFrom(
                                          backgroundColor: Theme.of(context).colorScheme.primary,
                                          foregroundColor: Theme.of(context).colorScheme.onPrimary,
                                        ),
                                      ),
                              ),
                            ],
                          ),
                        ),
                      );
                    },
                  ),
          ],
        ),
      ),
    );
  }

  Widget _buildDeviceFirmwareChip(CameraDevice device, M2SessionStatus m2Status) {
    final report = m2Status.report;
    if (report != null && m2Status.deviceId == device.deviceId) {
      final status = report.parsedCompatibilityStatus;
      final build = report.buildNumber;
      if (build != null && build.isNotEmpty) {
        return StatusChip(
          label: 'Build: $build',
          color: _compatibilityColor(status),
          icon: _compatibilityIcon(status),
        );
      }
      return StatusChip(
        label: 'Compatibility: ${report.compatibilityStatus}',
        color: _compatibilityColor(status),
        icon: _compatibilityIcon(status),
      );
    }
    return const StatusChip(
      label: 'Firmware: Unknown',
      color: Colors.blueGrey,
      icon: Icons.help_outline,
    );
  }

  Color _compatibilityColor(CompatibilityStatus status) {
    switch (status) {
      case CompatibilityStatus.compatible:
        return Colors.green;
      case CompatibilityStatus.unverified:
        return Colors.orange;
      case CompatibilityStatus.incompatible:
        return Colors.red;
      case CompatibilityStatus.unknown:
        return Colors.blueGrey;
    }
  }

  IconData _compatibilityIcon(CompatibilityStatus status) {
    switch (status) {
      case CompatibilityStatus.compatible:
        return Icons.verified_outlined;
      case CompatibilityStatus.unverified:
        return Icons.warning_amber_outlined;
      case CompatibilityStatus.incompatible:
        return Icons.block;
      case CompatibilityStatus.unknown:
        return Icons.help_outline;
    }
  }

  Widget _buildStatusHeader(BuildContext context, CameraConnectionState state) {
    if (state is Disconnected) {
      return const AppCard(
        child: Row(
          children: [
            Icon(Icons.info_outline, color: Colors.orange),
            SizedBox(width: 12),
            Expanded(
              child: Text('Camera is currently disconnected. Enumerate and select a device below to initiate PTP/USB session.'),
            ),
          ],
        ),
      );
    } else if (state is Connecting) {
      return AppCard(
        child: Row(
          children: [
            const CircularProgressIndicator(),
            const SizedBox(width: 16),
            Expanded(
              child: Text('Establishing connection to device ID ${state.deviceId}...'),
            ),
          ],
        ),
      );
    } else if (state is Connected) {
      return AppCard(
        backgroundColor: Colors.green.withValues(alpha: 0.15),
        child: Row(
          children: [
            const Icon(Icons.check_circle, color: Colors.greenAccent, size: 28),
            const SizedBox(width: 16),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('Connected to ${state.deviceName}', style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 16)),
                  const SizedBox(height: 2),
                  const Text('Session active via USB Host API. Firmware verification pending protocol handshake.'),
                ],
              ),
            ),
          ],
        ),
      );
    } else if (state is ConnectionErrorState) {
      return ErrorBanner(
        message: 'Connection Error [${state.code}]: ${state.message}',
        onRetry: () => ref.read(cameraProvider.notifier).listDevices(),
      );
    }
    return const SizedBox.shrink();
  }

  Widget _buildM1ControlCard(
    BuildContext context,
    CameraConnectionState connectionState,
    M1SwitchStatus m1Status,
    M2SessionStatus m2Status,
    M1Notifier m1Notifier,
  ) {
    final isConnectedMsc = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0BFF;
    final isConnectedService = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0336;
    final anyRunning = m1Status.isRunning || m2Status.isRunning;

    return AppCard(
      backgroundColor: (m1Status.isServiceModeReady || m1Status.isNormalUsbModeReady)
          ? Colors.green.withValues(alpha: 0.12)
          : m1Status.isFailed
              ? Colors.red.withValues(alpha: 0.1)
              : null,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                (m1Status.isServiceModeReady || m1Status.isNormalUsbModeReady)
                    ? Icons.verified
                    : m1Status.isFailed
                        ? Icons.error_outline
                        : Icons.swap_horiz,
                color: (m1Status.isServiceModeReady || m1Status.isNormalUsbModeReady)
                    ? Colors.green
                    : m1Status.isFailed
                        ? Colors.red
                        : Theme.of(context).colorScheme.primary,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  'M1 Mode Transition (${m1Status.state})',
                  style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 15),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          if (m1Status.isRunning) ...[
            const LinearProgressIndicator(),
            const SizedBox(height: 8),
          ],
          Text(
            m1Status.state == 'IDLE'
                ? (isConnectedService
                    ? 'Camera is connected in Service Mode (0x054C:0x0336).'
                    : isConnectedMsc
                        ? 'Mass Storage (0x054C:0x0BFF) active. Ready to initiate M1 Service Mode switch.'
                        : 'Connect Sony camera in Mass Storage (0x054C:0x0BFF) to switch to Service Mode.')
                : m1Status.message,
            style: Theme.of(context).textTheme.bodySmall,
          ),
          if (m1Status.errorCode != null && (m1Status.isFailed || m1Status.isCancelled)) ...[
            const SizedBox(height: 4),
            Text(
              'Code: ${m1Status.errorCode}',
              style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.redAccent),
            ),
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (!anyRunning && isConnectedMsc)
                ElevatedButton.icon(
                  onPressed: () => m1Notifier.startM1Switch(),
                  icon: const Icon(Icons.bolt),
                  label: const Text('Switch to Service Mode'),
                ),
              if (!anyRunning && isConnectedService)
                ElevatedButton.icon(
                  onPressed: () => m1Notifier.startReturnToNormalUsbMode(),
                  icon: const Icon(Icons.undo),
                  label: const Text('Return to Normal USB Mode'),
                ),
              if (m1Status.isRunning)
                OutlinedButton.icon(
                  onPressed: () => m1Notifier.cancelM1Switch(),
                  icon: const Icon(Icons.cancel),
                  label: const Text('Cancel'),
                ),
            ],
          ),
          if (isConnectedService) ...[
            const SizedBox(height: 8),
            Text(
              'Fallback: Power-cycling the camera also exits RAM-only Service Mode (not physically verified on ILCE-7RM3 FW 3.10).',
              style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.grey),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildM2ProbeCard(
    BuildContext context,
    CameraConnectionState connectionState,
    M1SwitchStatus m1Status,
    M2SessionStatus m2Status,
    M2Notifier m2Notifier,
  ) {
    final isConnectedService = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0336;
    final anyRunning = m1Status.isRunning || m2Status.isRunning;
    final report = m2Status.report;

    return AppCard(
      backgroundColor: m2Status.isReady
          ? Colors.green.withValues(alpha: 0.12)
          : m2Status.isFailed
              ? Colors.red.withValues(alpha: 0.1)
              : null,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                m2Status.isReady
                    ? Icons.terminal
                    : m2Status.isFailed
                        ? Icons.error_outline
                        : Icons.troubleshoot,
                color: m2Status.isReady
                    ? Colors.green
                    : m2Status.isFailed
                        ? Colors.red
                        : Theme.of(context).colorScheme.primary,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  'M2 Read-Only Probe (${m2Status.state})',
                  style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 15),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          if (m2Status.isRunning) ...[
            const LinearProgressIndicator(),
            const SizedBox(height: 8),
          ],
          Text(
            m2Status.state == 'IDLE'
                ? 'Authenticates Service Mode terminal, sends PING, and runs read-only checks for model/build, im.elf, and /tmp_bt.'
                : m2Status.message,
            style: Theme.of(context).textTheme.bodySmall,
          ),
          if (m2Status.errorCode != null && (m2Status.isFailed || m2Status.isCancelled)) ...[
            const SizedBox(height: 4),
            Text(
              'Code: ${m2Status.errorCode}',
              style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.redAccent),
            ),
          ],
          if (m2Status.pingOk || m2Status.terminalAlreadyOpen || report != null) ...[
            const SizedBox(height: 10),
            _buildInfoRow(
              context,
              'Terminal',
              m2Status.terminalAlreadyOpen ? 'Already open (reused)' : 'Opened fresh',
            ),
            _buildInfoRow(
              context,
              'PING',
              m2Status.pingOk
                  ? 'OK${(m2Status.pingResponse != null && m2Status.pingResponse!.isNotEmpty) ? ' (${m2Status.pingResponse})' : ''}'
                  : 'Not verified',
            ),
          ],
          if (report != null) ...[
            const SizedBox(height: 8),
            Wrap(
              spacing: 8,
              runSpacing: 4,
              children: [
                StatusChip(
                  label: 'Compatibility: ${report.compatibilityStatus}',
                  color: _compatibilityColor(report.parsedCompatibilityStatus),
                  icon: _compatibilityIcon(report.parsedCompatibilityStatus),
                ),
                StatusChip(
                  label: report.firmwareVerified ? 'Firmware: Verified' : 'Firmware: Unverified',
                  color: report.firmwareVerified ? Colors.green : Colors.blueGrey,
                ),
              ],
            ),
            const SizedBox(height: 8),
            _buildInfoRow(
              context,
              'Model',
              '${report.modelName ?? 'Unknown'}${(report.modelSource != null && report.modelSource!.isNotEmpty) ? ' (${report.modelSource})' : ''}',
            ),
            _buildInfoRow(
              context,
              'Build',
              report.buildNumber ?? 'Unknown',
            ),
            _buildInfoRow(
              context,
              'im.elf',
              _formatImElfSummary(report),
            ),
            if (report.libcBaseHex != null || report.libdlBaseHex != null)
              _buildInfoRow(
                context,
                'Core Libs',
                'libc=${report.libcBaseHex ?? 'missing'}, libdl=${report.libdlBaseHex ?? 'missing'}',
              ),
            if (report.requiredLibsFound.isNotEmpty || report.requiredLibsMissing.isNotEmpty)
              _buildInfoRow(
                context,
                'Required Libs',
                'found=${report.requiredLibsFound.length}'
                    '${report.requiredLibsMissing.isNotEmpty ? ', missing=${report.requiredLibsMissing.join(', ')}' : ''}',
              ),
            _buildInfoRow(
              context,
              '/tmp_bt',
              _formatTmpBtSummary(report),
            ),
            if (report.endpoints != null && report.endpoints!.isNotEmpty)
              _buildInfoRow(
                context,
                'Endpoints',
                report.endpoints!.entries.map((e) => '${e.key}=${e.value}').join(', '),
              ),
            if (report.warnings.isNotEmpty) ...[
              const SizedBox(height: 8),
              ...report.warnings.map(
                (w) => Padding(
                  padding: const EdgeInsets.only(bottom: 4),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Icon(Icons.warning_amber_rounded, size: 16, color: Colors.orange),
                      const SizedBox(width: 6),
                      Expanded(
                        child: Text(
                          w,
                          style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.orange),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
            if (report.tmpBtRawMounts.trim().isNotEmpty) ...[
              const SizedBox(height: 6),
              SelectableText(
                report.tmpBtRawMounts.trim(),
                style: Theme.of(context).textTheme.bodySmall?.copyWith(
                      fontFamily: 'monospace',
                      fontSize: 11,
                      color: Colors.grey,
                    ),
              ),
            ],
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (!anyRunning && isConnectedService)
                ElevatedButton.icon(
                  onPressed: () => m2Notifier.startM2Probe(),
                  icon: const Icon(Icons.play_arrow),
                  label: const Text('Run M2 Read-Only Probe'),
                ),
              if (m2Status.isRunning)
                OutlinedButton.icon(
                  onPressed: () => m2Notifier.cancelM2Probe(),
                  icon: const Icon(Icons.cancel),
                  label: const Text('Cancel Probe'),
                ),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            'Strictly read-only probe — zero writes, zero /tmp_bt changes, zero ELF loading (M3 deferred).',
            style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.grey),
          ),
        ],
      ),
    );
  }

  Widget _buildM3DeployCard(
    BuildContext context,
    CameraConnectionState connectionState,
    M1SwitchStatus m1Status,
    M2SessionStatus m2Status,
    M3SessionStatus m3Status,
    M3Notifier m3Notifier,
  ) {
    final isConnectedService = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0336;
    final anyRunning =
        m1Status.isRunning || m2Status.isRunning || m3Status.isRunning;
    final m2ReadyVerified = isM2ReadyForM3(m2Status);
    final canDeploy = isConnectedService &&
        !anyRunning &&
        m2ReadyVerified &&
        !m3Status.isPoisonedRebootRequired;

    final statusColor = m3Status.isPoisonedRebootRequired
        ? Colors.red
        : m3Status.isLoaded
            ? Colors.green
            : m3Status.isFailed
                ? Colors.red
                : m3Status.isCancelled
                    ? Colors.orange
                    : m3Status.isRunning
                        ? Colors.blue
                        : Colors.grey;

    return AppCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text(
                'M3 Pure-RAM Deploy (${m3Status.state})',
                style: Theme.of(context).textTheme.titleMedium?.copyWith(
                      fontWeight: FontWeight.bold,
                    ),
              ),
              StatusChip(label: m3Status.state, color: statusColor),
            ],
          ),
          const SizedBox(height: 6),
          Text(
            m3Status.message,
            style: Theme.of(context).textTheme.bodySmall,
          ),
          if (m3Status.isPoisonedRebootRequired) ...[
            const SizedBox(height: 8),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: Colors.red.withValues(alpha: 0.14),
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: Colors.red),
              ),
              child: const Text(
                'POISONED_REBOOT_REQUIRED: power-cycle the camera before retrying. Do not attempt munmap or another deploy.',
                style: TextStyle(color: Colors.red, fontWeight: FontWeight.w600),
              ),
            ),
          ],
          const SizedBox(height: 8),
          _buildInfoRow(
            context,
            'Payload',
            '$kM3PayloadAssetName ($kM3PayloadSizeBytes B, commit $kM3PayloadSourceCommit)',
          ),
          if (m3Status.errorCode != null)
            _buildInfoRow(context, 'Code', m3Status.errorCode!),
          if (m3Status.slotPath != null)
            _buildInfoRow(context, 'Slot', m3Status.slotPath!),
          if (m3Status.pid != null)
            _buildInfoRow(context, 'PID', m3Status.pid.toString()),
          if (m3Status.dlopenHandleHex != null)
            _buildInfoRow(context, 'dlopen', m3Status.dlopenHandleHex!),
          if (m3Status.dlerrorText != null)
            _buildInfoRow(context, 'dlerror', m3Status.dlerrorText!),
          if (m3Status.warnings.isNotEmpty) ...[
            const SizedBox(height: 6),
            ...m3Status.warnings.map(
              (w) => Padding(
                padding: const EdgeInsets.only(bottom: 3),
                child: Text(
                  'Warning: $w',
                  style: Theme.of(context)
                      .textTheme
                      .bodySmall
                      ?.copyWith(color: Colors.orange),
                ),
              ),
            ),
          ],
          if (m3Status.addonLogTail != null &&
              m3Status.addonLogTail!.trim().isNotEmpty) ...[
            const SizedBox(height: 6),
            SelectableText(
              m3Status.addonLogTail!.trim(),
              style: Theme.of(context).textTheme.bodySmall?.copyWith(
                    fontFamily: 'monospace',
                    fontSize: 11,
                  ),
            ),
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (canDeploy)
                ElevatedButton.icon(
                  onPressed: () => _handleM3DeployTap(context, m3Notifier),
                  icon: const Icon(Icons.memory),
                  label: const Text('Deploy M3 RAM Addon'),
                ),
              if (m3Status.isRunning && m3Status.cancelAllowed)
                OutlinedButton.icon(
                  onPressed: () async {
                    final outcome = await m3Notifier.cancelM3Deploy();
                    if (!mounted) return;
                    final msg = outcome['cancelMessage'] as String?;
                    if (outcome['cancelAccepted'] != true &&
                        msg != null &&
                        msg.isNotEmpty) {
                      ScaffoldMessenger.of(this.context).showSnackBar(
                        SnackBar(content: Text(msg)),
                      );
                    }
                  },
                  icon: const Icon(Icons.cancel),
                  label: const Text('Cancel Pre-Ptrace'),
                ),
              if (m3Status.isRunning && !m3Status.cancelAllowed)
                Text(
                  'Ptrace step active — cancellation locked',
                  style: Theme.of(context)
                      .textTheme
                      .bodySmall
                      ?.copyWith(color: Colors.orange),
                ),
            ],
          ),
          if (!m2ReadyVerified &&
              isConnectedService &&
              !m3Status.isPoisonedRebootRequired &&
              !m3Status.isRunning) ...[
            const SizedBox(height: 8),
            Text(
              'Requires M2 READY + PING OK + verified compatible ILCE-7RM3 firmware before deploying.',
              style: Theme.of(context)
                  .textTheme
                  .bodySmall
                  ?.copyWith(color: Colors.grey),
            ),
          ],
        ],
      ),
    );
  }

  Future<void> _handleM3DeployTap(
    BuildContext context,
    M3Notifier m3Notifier,
  ) async {
    final choice = await showDialog<Map<String, dynamic>>(
      context: context,
      barrierDismissible: false,
      builder: (_) => const _M3ConfirmationDialog(),
    );
    if (!mounted || choice == null || choice['confirmed'] != true) {
      return;
    }
    await m3Notifier.startM3Deploy(
      userConfirmedMutations: true,
      openAfterDeploy: choice['openAfterDeploy'] == true,
      includeKernelModule: choice['includeKernelModule'] == true,
    );
  }

  String _formatImElfSummary(M2RuntimeReport report) {
    final pid = report.imElfPid != null ? 'PID ${report.imElfPid}' : 'not found';
    final match = report.imElfMatchesDefault158 == null
        ? ''
        : report.imElfMatchesDefault158!
            ? ' (default 158)'
            : ' (non-default, expected 158)';
    final comm = (report.imElfComm != null && report.imElfComm!.isNotEmpty)
        ? ' [${report.imElfComm}]'
        : '';
    return '$pid$match$comm';
  }

  String _formatTmpBtSummary(M2RuntimeReport report) {
    final parts = <String>[
      'mounted=${report.tmpBtMounted ? 'yes' : 'no'}',
      'tmpfs=${report.tmpBtIsTmpfs ? 'yes' : 'no'}',
      'dir=${report.tmpBtDirExists ? 'yes' : 'no'}',
    ];
    if (report.tmpBtAvailKb != null) {
      parts.add('avail=${report.tmpBtAvailKb} KB');
    }
    return parts.join(', ');
  }

  Widget _buildInfoRow(BuildContext context, String label, String value) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 3),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 96,
            child: Text(
              '$label:',
              style: Theme.of(context).textTheme.bodySmall?.copyWith(fontWeight: FontWeight.w600),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ),
        ],
      ),
    );
  }
}

class _M3ConfirmationDialog extends StatefulWidget {
  const _M3ConfirmationDialog();

  @override
  State<_M3ConfirmationDialog> createState() => _M3ConfirmationDialogState();
}

class _M3ConfirmationDialogState extends State<_M3ConfirmationDialog> {
  bool _confirmed = false;
  bool _openAfterDeploy = false;
  bool _includeKernelModule = false;

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: const Text('Confirm M3 Pure-RAM Deploy'),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Proceeding will execute these runtime mutations on the connected ILCE-7RM3:',
              style: TextStyle(fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 8),
            const Text('1. Write "keepalive" to /sys/power/wake_lock (best-effort).'),
            const Text('2. Remount /tmp_bt tmpfs to 16M (or mount tmpfs on existing /tmp_bt).'),
            const Text('3. Upload ARM32 helper ELFs and $kM3PayloadAssetName ($kM3PayloadSizeBytes B) to /tmp_bt/.'),
            const Text('4. Attach to im.elf via ptrace (mmap2, mem_writer, cacheflush, dlopen).'),
            const SizedBox(height: 10),
            const Text(
              '• Volatile RAM only: zero flash writes and zero kernel modules (.ko).\n'
              '• No dlclose() until camera power-cycle.\n'
              '• StopSenser (0x0BFF) exits Service Mode without unloading RAM code.\n'
              '• A ptrace failure or timeout latches POISONED_REBOOT_REQUIRED and skips munmap — power-cycle the camera.\n'
              '• Keep USB OTG cable secure and battery charged. Cancellation locks at ALLOCATING_STUB_PAGE.',
              style: TextStyle(fontSize: 12),
            ),
            const SizedBox(height: 8),
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              controlAffinity: ListTileControlAffinity.leading,
              title: const Text(
                'Open extension menu immediately after load (/tmp_bt/addon_open)',
                style: TextStyle(fontSize: 13),
              ),
              value: _openAfterDeploy,
              onChanged: (v) => setState(() => _openAfterDeploy = v ?? false),
            ),
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              controlAffinity: ListTileControlAffinity.leading,
              title: const Text(
                'Load kernel module (a7r3_fl4.ko + default-18.bin + dual_hud_payload.bin) to enable Native 4:3, Bulb 14-bit RAW, Custom LUT, and STAPLE. (Hooks sys_call_table in kernel RAM; requires a battery pull to unload.)',
                style: TextStyle(fontSize: 13),
              ),
              value: _includeKernelModule,
              onChanged: (v) => setState(() => _includeKernelModule = v ?? false),
            ),
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              controlAffinity: ListTileControlAffinity.leading,
              title: const Text(
                'I understand these RAM/tmpfs mutations and want to run M3 once.',
                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
              ),
              value: _confirmed,
              onChanged: (v) => setState(() => _confirmed = v ?? false),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(null),
          child: const Text('Cancel'),
        ),
        ElevatedButton(
          onPressed: _confirmed
              ? () => Navigator.of(context).pop({
                    'confirmed': true,
                    'openAfterDeploy': _openAfterDeploy,
                    'includeKernelModule': _includeKernelModule,
                  })
              : null,
          child: const Text('Confirm & Deploy'),
        ),
      ],
    );
  }
}