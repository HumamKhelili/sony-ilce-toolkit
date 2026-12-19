import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/app/widgets/app_card.dart';
import 'package:sony_ilce_toolkit/app/widgets/status_chip.dart';
import 'package:sony_ilce_toolkit/features/extensions/domain/extension_status.dart';
import 'package:sony_ilce_toolkit/features/extensions/domain/extension_payload_manager.dart';
import 'package:sony_ilce_toolkit/features/extensions/presentation/extension_provider.dart';

class ExtensionModulesScreen extends ConsumerStatefulWidget {
  const ExtensionModulesScreen({super.key});

  @override
  ConsumerState<ExtensionModulesScreen> createState() => _ExtensionModulesScreenState();
}

class _ExtensionModulesScreenState extends ConsumerState<ExtensionModulesScreen> {
  ExtensionStatus? _selectedFilter;

  @override
  Widget build(BuildContext context) {
    final modules = ref.watch(extensionModulesProvider);
    final filteredModules = _selectedFilter == null
        ? modules
        : modules.where((m) => m.status == _selectedFilter).toList();

    return Scaffold(
      appBar: AppBar(
        title: const Text('Extension Modules Catalog'),
        actions: [
          PopupMenuButton<ExtensionStatus?>(
            icon: const Icon(Icons.filter_list),
            tooltip: 'Filter by Status',
            onSelected: (status) => setState(() => _selectedFilter = status),
            itemBuilder: (context) => [
              const PopupMenuItem(value: null, child: Text('All Statuses')),
              const PopupMenuItem(value: ExtensionStatus.documentedFeature, child: Text('Documented')),
              const PopupMenuItem(value: ExtensionStatus.localDocumentAvailable, child: Text('Local Available')),
              const PopupMenuItem(value: ExtensionStatus.detectedInCamera, child: Text('Detected in Camera')),
              const PopupMenuItem(value: ExtensionStatus.verifiedActive, child: Text('Verified Active')),
            ],
          ),
        ],
      ),
      body: SingleChildScrollView(
        padding: const EdgeInsets.all(16.0),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Taxonomy Explanation Banner
            AppCard(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.info, color: Theme.of(context).colorScheme.primary),
                      const SizedBox(width: 12),
                      const Expanded(
                        child: Text(
                          'Strict Extension Status Taxonomy',
                          style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16),
                          overflow: TextOverflow.ellipsis,
                          maxLines: 1,
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  const Text(
                    'Modules adhere to strict verification boundaries: Documented, Local Available, Detected in Camera, and Verified Active. Never assume unverified injection.',
                    style: TextStyle(fontSize: 13),
                    softWrap: true,
                  ),
                ],
              ),
            ),
            const SizedBox(height: 16),
            Text(
              'Catalog (${filteredModules.length} items)',
              style: Theme.of(context).textTheme.headlineMedium,
              overflow: TextOverflow.ellipsis,
              maxLines: 1,
            ),
            const SizedBox(height: 12),
            ListView.builder(
              shrinkWrap: true,
              physics: const NeverScrollableScrollPhysics(),
              itemCount: filteredModules.length,
              itemBuilder: (context, index) {
                final module = filteredModules[index];
                return Padding(
                  padding: const EdgeInsets.only(bottom: 12.0),
                  child: AppCard(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          mainAxisAlignment: MainAxisAlignment.spaceBetween,
                          children: [
                            Expanded(
                              child: Text(
                                module.name,
                                style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 18),
                                overflow: TextOverflow.ellipsis,
                                maxLines: 1,
                              ),
                            ),
                            const SizedBox(width: 8),
                            StatusChip.fromExtensionStatus(module.status),
                          ],
                        ),
                        const SizedBox(height: 8),
                        Text(
                          module.description,
                          style: const TextStyle(fontSize: 14),
                          softWrap: true,
                        ),
                        const SizedBox(height: 12),
                        Row(
                          mainAxisAlignment: MainAxisAlignment.spaceBetween,
                          children: [
                            Expanded(
                              child: Text(
                                'Version: ${module.version ?? "1.0.0"} | Author: ${module.author ?? "Unknown"}',
                                style: const TextStyle(fontSize: 12, color: Colors.grey),
                                overflow: TextOverflow.ellipsis,
                                maxLines: 1,
                              ),
                            ),
                            const SizedBox(width: 8),
                            TextButton.icon(
                              onPressed: () {
                                _showModuleDetailsDialog(context, ref, module);
                              },
                              icon: const Icon(Icons.info_outline, size: 16),
                              label: const Text('Inspect', overflow: TextOverflow.ellipsis, maxLines: 1),
                            ),
                          ],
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

  void _showModuleDetailsDialog(BuildContext context, WidgetRef ref, dynamic module) {
    showDialog(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(module.name),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(module.description),
            const SizedBox(height: 16),
            Text('ID: ${module.id}'),
            const SizedBox(height: 8),
            Text('Current Status: ${module.status.name}'),
            if (module.id == 'native_ext_menu') ...[
              const SizedBox(height: 8),
              const Text('Payload File: demo_native_tab7_ram_en.so'),
              const Text('Expected Size: 469,852 bytes'),
              const Text('SHA-256: 2394D4574F3ED5312F97A8CF172FA59BEE29E037800E6F761E2064D042DF6448', style: TextStyle(fontSize: 10, color: Colors.grey)),
            ],
            const SizedBox(height: 16),
            const Text(
              'Safety Notice: Execution or injection requires strict verification handshake with compatible camera firmware.',
              style: TextStyle(fontSize: 12, fontStyle: FontStyle.italic),
            ),
          ],
        ),
        actions: [
          if (module.id == 'native_ext_menu')
            OutlinedButton.icon(
              onPressed: () async {
                try {
                  final bytes = await ExtensionPayloadManager.loadAndVerifyPayload();
                  Navigator.pop(context);
                  ScaffoldMessenger.of(context).showSnackBar(
                    SnackBar(
                      content: Text('Payload Integrity Verified! Size: ${bytes.length} bytes, SHA-256 matched OK.'),
                      backgroundColor: Colors.green,
                    ),
                  );
                } catch (e) {
                  Navigator.pop(context);
                  ScaffoldMessenger.of(context).showSnackBar(
                    SnackBar(
                      content: Text('Payload Verification Failed: $e'),
                      backgroundColor: Colors.red,
                    ),
                  );
                }
              },
              icon: const Icon(Icons.verified, size: 16),
              label: const Text('Verify Payload'),
            ),
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('Close'),
          ),
          ElevatedButton(
            onPressed: () {
              final nextStatus = module.status == ExtensionStatus.verifiedActive
                  ? ExtensionStatus.detectedInCamera
                  : ExtensionStatus.verifiedActive;
              ref.read(extensionModulesProvider.notifier).updateModuleStatus(module.id, nextStatus);
              Navigator.pop(context);
              ScaffoldMessenger.of(context).showSnackBar(
                SnackBar(content: Text('Updated ${module.name} status to ${nextStatus.name}')),
              );
            },
            child: const Text('Toggle Verified Status'),
          ),
        ],
      ),
    );
  }
}
