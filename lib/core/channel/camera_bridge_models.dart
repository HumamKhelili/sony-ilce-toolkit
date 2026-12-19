class CameraBridgeModels {
  static Map<String, dynamic> serializeDevice(int deviceId, String name, int vendorId, int productId) {
    return {
      'deviceId': deviceId,
      'deviceName': name,
      'vendorId': vendorId,
      'productId': productId,
    };
  }
}
