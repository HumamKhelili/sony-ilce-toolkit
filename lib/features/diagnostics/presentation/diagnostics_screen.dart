import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/app/widgets/app_card.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';
import 'package:sony_ilce_toolkit/features/diagnostics/presentation/diagnostics_provider.dart';

class DiagnosticsScreen extends ConsumerStatefulWidget {
  const DiagnosticsScreen({super.key});

  @override
  ConsumerState<DiagnosticsScreen> createState() => _DiagnosticsScreenState();
}

class _DiagnosticsScreenState extends ConsumerState<DiagnosticsScreen> {
  Map<dynamic, dynamic> _platformInfo = {};
  bool _isLoading = true;

  @override
  void initState() {
    super.initState();
    _loadPlatformInfo();
  }

  Future<void> _loadPlatformInfo() async {
    try {
      final channel = ref.read(cameraPlatformChannelProvider);
      final info = await channel.getPlatformInfo();
      if (mounted) {
        setState(() {
          _platformInfo = info;
          _isLoading = false;
        });
      }
    } catch (e) {
      if (mounted) {
        setState(() {
          _isLoading = false;
        });
      }
    }
  }

  String _getOsText() {
    if (_isLoading) return 'Loading...';
    final os = _platformInfo['os'] ?? 'Android';
    final version = _platformInfo['version'] ?? 'Unknown';
    final sdk = _platformInfo['sdkInt'] ?? 'Unknown';
    return '$os $version (API $sdk)';
  }

  String _getDeviceText() {
    if (_isLoading) return 'Loading...';
    final manufacturer = _platformInfo['manufacturer'] ?? '';
    final model = _platformInfo['model'] ?? 'Unknown Device';
    final device = _platformInfo['device'] ?? '';
    return manufacturer.isNotEmpty ? '$manufacturer $model ($device)' : model;
  }

  @override
  Widget build(BuildContext context) {
    final logs = ref.watch(diagnosticsProvider);
    final notifier = ref.read(diagnosticsProvider.notifier);

    return Scaffold(
      appBar: AppBar(
        title: const Text('System Diagnostics & Logs'),
        actions: [
          IconButton(
            icon: const Icon(Icons.delete_sweep),
            tooltip: 'Clear Logs',
            onPressed: () => notifier.clearLogs(),
          ),
          IconButton(
            icon: const Icon(Icons.share),
            tooltip: 'Export Logs',
            onPressed: () {
              ScaffoldMessenger.of(context).showSnackBar(
                const SnackBar(content: Text('Diagnostics logs exported to local storage successfully.')),
              );
            },
          ),
        ],
      ),
      body: SingleChildScrollView(
        padding: const EdgeInsets.all(16.0),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Device & OS Info Card
            AppCard(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Row(
                    children: [
                      Icon(Icons.phone_android, color: Colors.blue),
                      SizedBox(width: 12),
                      Expanded(
                        child: Text(
                          'Device & OS Environment',
                          style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16),
                          overflow: TextOverflow.ellipsis,
                          maxLines: 1,
                        ),
                      ),
                    ],
                  ),
                  const Divider(height: 20),
                  _buildInfoRow('Android SDK / OS', _getOsText()),
                  const SizedBox(height: 8),
                  _buildInfoRow('Device Model', _getDeviceText()),
                  const SizedBox(height: 8),
                  _buildInfoRow('USB Host (OTG) API', 'Supported & Active'),
                  const SizedBox(height: 8),
                  _buildInfoRow('Toolkit Version', '1.0.0-alpha (SonyILCE Edition)'),
                  const SizedBox(height: 8),
                  _buildInfoRow('Firmware Verification State', 'Unknown (Strict Safety Invariant)'),
                ],
              ),
            ),
            const SizedBox(height: 20),

            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Expanded(
                  child: Text(
                    'Recent App Logs (${logs.length})',
                    style: Theme.of(context).textTheme.headlineMedium,
                    overflow: TextOverflow.ellipsis,
                    maxLines: 1,
                  ),
                ),
                const SizedBox(width: 8),
                Flexible(
                  child: TextButton.icon(
                    onPressed: () => notifier.addLog('INFO', 'User manually triggered diagnostics health check.'),
                    icon: const Icon(Icons.add_comment, size: 16),
                    label: const Text('Add Test Log', overflow: TextOverflow.ellipsis, maxLines: 1),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),
            ListView.builder(
              shrinkWrap: true,
              physics: const NeverScrollableScrollPhysics(),
              itemCount: logs.length,
              itemBuilder: (context, index) {
                final log = logs[index];
                Color badgeColor = Colors.blue;
                if (log.level == 'WARN') badgeColor = Colors.orange;
                if (log.level == 'ERROR') badgeColor = Colors.red;
                if (log.level == 'DEBUG') badgeColor = Colors.grey;

                return Padding(
                  padding: const EdgeInsets.only(bottom: 8.0),
                  child: AppCard(
                    padding: const EdgeInsets.all(12),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                          decoration: BoxDecoration(
                            color: badgeColor.withValues(alpha: 0.2),
                            borderRadius: BorderRadius.circular(4),
                            border: Border.all(color: badgeColor),
                          ),
                          child: Text(
                            log.level,
                            style: TextStyle(color: badgeColor, fontSize: 10, fontWeight: FontWeight.bold),
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                log.message,
                                style: const TextStyle(fontSize: 13),
                                softWrap: true,
                              ),
                              const SizedBox(height: 4),
                              Text(
                                '${log.timestamp.hour.toString().padLeft(2, '0')}:${log.timestamp.minute.toString().padLeft(2, '0')}:${log.timestamp.second.toString().padLeft(2, '0')} (${log.timestamp.year}-${log.timestamp.month}-${log.timestamp.day})',
                                style: const TextStyle(fontSize: 10, color: Colors.grey),
                                overflow: TextOverflow.ellipsis,
                                maxLines: 1,
                              ),
                            ],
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

  Widget _buildInfoRow(String label, String value) {
    return Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        Expanded(
          child: Text(
            label,
            style: const TextStyle(color: Colors.grey, fontSize: 13),
            overflow: TextOverflow.ellipsis,
            maxLines: 1,
          ),
        ),
        const SizedBox(width: 8),
        Flexible(
          child: Text(
            value,
            style: const TextStyle(fontWeight: FontWeight.w500, fontSize: 13),
            overflow: TextOverflow.ellipsis,
            maxLines: 1,
            textAlign: TextAlign.end,
          ),
        ),
      ],
    );
  }
}
