import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../domain/extension_module.dart';
import '../domain/extension_status.dart';

class ExtensionModulesNotifier extends StateNotifier<List<ExtensionModule>> {
  ExtensionModulesNotifier() : super(_initialModules);

  static final List<ExtensionModule> _initialModules = [
    const ExtensionModule(
      id: 'native_ext_menu',
      name: 'Native Extension Menu (English A7R III)',
      description: 'English-localized A7R III RAM extension binary (demo_native_tab7_ram_en.so, upstream 4bbe66b). Unlocks advanced service and debugging menus within the Sony firmware interface.',
      status: ExtensionStatus.detectedInCamera,
      version: '1.2.0-en',
      author: 'SonyILCE Toolkit Core (English Build)',
    ),
    const ExtensionModule(
      id: 'lut_management',
      name: 'Custom 3D LUT Management',
      description: 'Upload and manage custom `.cube` 3D Lookup Tables for live preview grading on SD card or internal buffer.',
      status: ExtensionStatus.localDocumentAvailable,
      version: '2.0.1',
      author: 'Color Science WG',
    ),
    const ExtensionModule(
      id: 'histogram_dual_hud',
      name: 'Histogram & Dual HUD',
      description: 'Advanced real-time waveform, false color overlays, and vectorscope HUD display tools.',
      status: ExtensionStatus.documentedFeature,
      version: '0.9.0',
      author: 'Cinematography Ext',
    ),
    const ExtensionModule(
      id: 'focus_playback_tools',
      name: 'Focus & Playback Tools',
      description: 'Enhanced focus stacking assists, anamorphic desqueeze preview, and custom playback zoom.',
      status: ExtensionStatus.verifiedActive,
      version: '1.5.4',
      author: 'Optics Lab',
    ),
    const ExtensionModule(
      id: 'custom_shutter_sounds',
      name: 'Custom Shutter Sounds',
      description: 'Load custom audio clips for electronic shutter acoustic feedback.',
      status: ExtensionStatus.localDocumentAvailable,
      version: '1.0.0',
      author: 'Audio UX',
    ),
  ];

  void updateModuleStatus(String id, ExtensionStatus newStatus) {
    state = state.map((m) {
      if (m.id == id) {
        return ExtensionModule(
          id: m.id,
          name: m.name,
          description: m.description,
          status: newStatus,
          version: m.version,
          author: m.author,
        );
      }
      return m;
    }).toList();
  }
}

final extensionModulesProvider = StateNotifierProvider<ExtensionModulesNotifier, List<ExtensionModule>>((ref) {
  return ExtensionModulesNotifier();
});
