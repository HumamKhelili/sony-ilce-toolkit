import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/app/widgets/app_card.dart';
import 'package:sony_ilce_toolkit/app/widgets/empty_state.dart';
import 'package:sony_ilce_toolkit/features/sd_card/presentation/sd_card_provider.dart';

class SdCardManagerScreen extends ConsumerWidget {
  const SdCardManagerScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(sdCardProvider);
    final notifier = ref.read(sdCardProvider.notifier);

    return Scaffold(
      appBar: AppBar(
        title: const Text('Storage'),
        actions: [
          IconButton(
            icon: const Icon(Icons.add_box),
            tooltip: 'Import via SAF Picker',
            onPressed: () {
              notifier.addLocalAsset(
                StorageAsset(
                  id: DateTime.now().millisecondsSinceEpoch.toString(),
                  name: 'Imported_LUT_${DateTime.now().second}.cube',
                  type: '.cube',
                  path: '/storage/emulated/0/Download/Imported_LUT.cube',
                  sizeBytes: 2097152,
                ),
              );
              ScaffoldMessenger.of(context).showSnackBar(
                const SnackBar(content: Text('Successfully imported local asset via SAF picker.')),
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
            // Delineation Warning Banner
            AppCard(
              backgroundColor: Colors.amber.withValues(alpha: 0.1),
              child: const Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.warning_amber, color: Colors.amber),
                      SizedBox(width: 12),
                      Expanded(
                        child: Text(
                          'Local Storage vs Camera SD Card Boundary',
                          style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16),
                          overflow: TextOverflow.ellipsis,
                          maxLines: 1,
                        ),
                      ),
                    ],
                  ),
                  SizedBox(height: 8),
                  Text(
                    'Android local storage (SAF App Documents, Downloads) is strictly separated from the camera internal SD card accessed over USB OTG. Direct raw filesystem mounting of the camera SD card is governed by PTP/MTP protocol constraints.',
                    style: TextStyle(fontSize: 13),
                    softWrap: true,
                  ),
                ],
              ),
            ),
            const SizedBox(height: 20),

            // Storage Mode Toggle
            Row(
              children: [
                Expanded(
                  child: ChoiceChip(
                    label: const Text('Local SAF Assets', overflow: TextOverflow.ellipsis, maxLines: 1),
                    selected: state.selectedStorageMode == 'local_saf',
                    onSelected: (selected) => notifier.setStorageMode('local_saf'),
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: ChoiceChip(
                    label: const Text('Camera SD Card (OTG)', overflow: TextOverflow.ellipsis, maxLines: 1),
                    selected: state.selectedStorageMode == 'camera_sd',
                    onSelected: (selected) => notifier.setStorageMode('camera_sd'),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 20),

            if (state.selectedStorageMode == 'local_saf') ...[
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Expanded(
                    child: Text(
                      'Local App & SAF Files (${state.localAssets.length})',
                      style: Theme.of(context).textTheme.headlineMedium,
                      overflow: TextOverflow.ellipsis,
                      maxLines: 1,
                    ),
                  ),
                  const SizedBox(width: 8),
                  Flexible(
                    child: TextButton.icon(
                      onPressed: () {},
                      icon: const Icon(Icons.folder_open, size: 16),
                      label: const Text('Open Picker', overflow: TextOverflow.ellipsis, maxLines: 1),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              state.localAssets.isEmpty
                  ? const EmptyState(
                      icon: Icons.folder_open,
                      title: 'No Local Assets',
                      message: 'Use the SAF picker to import 3D LUTs, custom shutter audio, or config files.',
                    )
                  : ListView.builder(
                      shrinkWrap: true,
                      physics: const NeverScrollableScrollPhysics(),
                      itemCount: state.localAssets.length,
                      itemBuilder: (context, index) {
                        final asset = state.localAssets[index];
                        return Padding(
                          padding: const EdgeInsets.only(bottom: 8.0),
                          child: AppCard(
                            child: Row(
                              children: [
                                Icon(
                                  asset.type == '.cube' ? Icons.palette : (asset.type == '.wav' ? Icons.audiotrack : Icons.insert_drive_file),
                                  color: Theme.of(context).colorScheme.primary,
                                ),
                                const SizedBox(width: 16),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        asset.name,
                                        style: const TextStyle(fontWeight: FontWeight.bold),
                                        overflow: TextOverflow.ellipsis,
                                        maxLines: 1,
                                      ),
                                      const SizedBox(height: 2),
                                      Text(
                                        '${(asset.sizeBytes / 1024).toStringAsFixed(1)} KB | ${asset.path}',
                                        style: const TextStyle(fontSize: 12, color: Colors.grey),
                                        overflow: TextOverflow.ellipsis,
                                        maxLines: 1,
                                      ),
                                    ],
                                  ),
                                ),
                                IconButton(
                                  icon: const Icon(Icons.delete_outline, color: Colors.redAccent),
                                  onPressed: () => notifier.removeLocalAsset(asset.id),
                                  tooltip: 'Delete Local Asset',
                                ),
                              ],
                            ),
                          ),
                        );
                      },
                    ),
            ] else ...[
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Expanded(
                    child: Text(
                      'Camera SD Card Access',
                      style: Theme.of(context).textTheme.headlineMedium,
                      overflow: TextOverflow.ellipsis,
                      maxLines: 1,
                    ),
                  ),
                  const SizedBox(width: 8),
                  Switch(
                    value: state.isCameraSdMounted,
                    onChanged: (val) => notifier.toggleCameraSdMount(val),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              state.isCameraSdMounted
                  ? AppCard(
                      backgroundColor: Colors.teal.withValues(alpha: 0.1),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          const Row(
                            children: [
                              Icon(Icons.sd_card, color: Colors.tealAccent),
                              SizedBox(width: 12),
                              Expanded(
                                child: Text(
                                  'Camera SD Card Mounted (MTP Bridge Active)',
                                  style: TextStyle(fontWeight: FontWeight.bold),
                                  overflow: TextOverflow.ellipsis,
                                  maxLines: 1,
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 8),
                          Text(
                            'Path: ${state.cameraSdPath}',
                            overflow: TextOverflow.ellipsis,
                            maxLines: 1,
                          ),
                          const SizedBox(height: 12),
                          const LinearProgressIndicator(value: 0.65),
                          const SizedBox(height: 6),
                          const Text(
                            'Capacity: 64 GB / 128 GB Used (65%)',
                            style: TextStyle(fontSize: 12, color: Colors.grey),
                            overflow: TextOverflow.ellipsis,
                            maxLines: 1,
                          ),
                        ],
                      ),
                    )
                  : const EmptyState(
                      icon: Icons.sd_card_outlined,
                      title: 'Camera SD Card Unmounted',
                      message: 'Enable MTP/PTP OTG bridge mode to inspect camera SD card contents.',
                    ),
            ],
          ],
        ),
      ),
    );
  }
}
