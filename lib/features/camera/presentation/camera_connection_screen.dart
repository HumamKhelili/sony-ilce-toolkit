import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/app/widgets/app_card.dart';
import 'package:sony_ilce_toolkit/app/widgets/empty_state.dart';
import 'package:sony_ilce_toolkit/app/widgets/error_banner.dart';
import 'package:sony_ilce_toolkit/app/widgets/status_chip.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/camera_connection_state.dart';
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
    final notifier = ref.read(cameraProvider.notifier);
    final m1Notifier = ref.read(m1StatusProvider.notifier);
    final devices = notifier.detectedDevices;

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
              _buildM1ControlCard(context, connectionState, m1Status, m1Notifier),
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
                                    Row(
                                      children: [
                                        StatusChip(
                                          label: device.isSonyCamera ? 'Sony Alpha' : 'Generic USB',
                                          color: device.isSonyCamera ? Colors.orange : Colors.grey,
                                        ),
                                        const SizedBox(width: 8),
                                        const StatusChip(
                                          label: 'Firmware: Unknown',
                                          color: Colors.blueGrey,
                                          icon: Icons.help_outline,
                                        ),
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
    M1Notifier m1Notifier,
  ) {
    final isConnectedMsc = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0BFF;
    final isConnectedService = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0336;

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
              if (!m1Status.isRunning && isConnectedMsc)
                ElevatedButton.icon(
                  onPressed: () => m1Notifier.startM1Switch(),
                  icon: const Icon(Icons.bolt),
                  label: const Text('Switch to Service Mode'),
                ),
              if (!m1Status.isRunning && isConnectedService)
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
}
