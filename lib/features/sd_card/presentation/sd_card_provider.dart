import 'package:flutter_riverpod/flutter_riverpod.dart';

class StorageAsset {
  final String id;
  final String name;
  final String type; // '.cube' (LUT), '.wav' (Audio), '.cfg' (Config)
  final String path;
  final int sizeBytes;

  const StorageAsset({
    required this.id,
    required this.name,
    required this.type,
    required this.path,
    required this.sizeBytes,
  });
}

class SdCardState {
  final List<StorageAsset> localAssets;
  final bool isCameraSdMounted;
  final String? cameraSdPath;
  final String selectedStorageMode; // 'local_saf' or 'camera_sd'

  const SdCardState({
    this.localAssets = const [
      StorageAsset(id: '1', name: 'Cinematic_Teal_Orange.cube', type: '.cube', path: '/storage/emulated/0/Download/Luts/Cinematic_Teal_Orange.cube', sizeBytes: 1048576),
      StorageAsset(id: '2', name: 'Shutter_Mechanical_Quiet.wav', type: '.wav', path: '/storage/emulated/0/Music/Shutter/Shutter_Mechanical_Quiet.wav', sizeBytes: 256000),
      StorageAsset(id: '3', name: 'Toolkit_Config_Default.cfg', type: '.cfg', path: '/data/user/0/com.example.myapplication/files/Config/Toolkit_Config_Default.cfg', sizeBytes: 4096),
    ],
    this.isCameraSdMounted = false,
    this.cameraSdPath,
    this.selectedStorageMode = 'local_saf',
  });

  SdCardState copyWith({
    List<StorageAsset>? localAssets,
    bool? isCameraSdMounted,
    String? cameraSdPath,
    String? selectedStorageMode,
  }) {
    return SdCardState(
      localAssets: localAssets ?? this.localAssets,
      isCameraSdMounted: isCameraSdMounted ?? this.isCameraSdMounted,
      cameraSdPath: cameraSdPath ?? this.cameraSdPath,
      selectedStorageMode: selectedStorageMode ?? this.selectedStorageMode,
    );
  }
}

class SdCardNotifier extends StateNotifier<SdCardState> {
  SdCardNotifier() : super(const SdCardState());

  void setStorageMode(String mode) {
    state = state.copyWith(selectedStorageMode: mode);
  }

  void addLocalAsset(StorageAsset asset) {
    state = state.copyWith(localAssets: [...state.localAssets, asset]);
  }

  void removeLocalAsset(String id) {
    state = state.copyWith(
      localAssets: state.localAssets.where((a) => a.id != id).toList(),
    );
  }

  void toggleCameraSdMount(bool mounted) {
    state = state.copyWith(
      isCameraSdMounted: mounted,
      cameraSdPath: mounted ? '/mnt/usb/camera_sd/DCIM/100MSDSC' : null,
    );
  }
}

final sdCardProvider = StateNotifierProvider<SdCardNotifier, SdCardState>((ref) {
  return SdCardNotifier();
});
