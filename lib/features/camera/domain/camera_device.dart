import 'camera_firmware.dart';

class CameraDevice {
  final int deviceId;
  final String deviceName;
  final int vendorId;
  final String vendorIdHex;
  final int productId;
  final String productIdHex;
  final String? manufacturerName;
  final String? productName;
  final String? serialNumber;
  final bool isSonyCamera;
  final bool hasPermission;
  final CameraFirmware firmware;

  const CameraDevice({
    required this.deviceId,
    required this.deviceName,
    required this.vendorId,
    required this.vendorIdHex,
    required this.productId,
    required this.productIdHex,
    this.manufacturerName,
    this.productName,
    this.serialNumber,
    required this.isSonyCamera,
    required this.hasPermission,
    this.firmware = const CameraFirmware(),
  });
}
