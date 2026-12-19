sealed class CameraConnectionState {
  const CameraConnectionState();
}

class Disconnected extends CameraConnectionState {
  const Disconnected();
}

class Connecting extends CameraConnectionState {
  final int deviceId;
  const Connecting(this.deviceId);
}

class PermissionPending extends CameraConnectionState {
  final int deviceId;
  const PermissionPending(this.deviceId);
}

class Connected extends CameraConnectionState {
  final int deviceId;
  final String deviceName;
  final int vendorId;
  final int productId;
  final int? fileDescriptor;

  const Connected({
    required this.deviceId,
    required this.deviceName,
    required this.vendorId,
    required this.productId,
    this.fileDescriptor,
  });
}

class ConnectionErrorState extends CameraConnectionState {
  final String code;
  final String message;
  const ConnectionErrorState(this.code, this.message);
}
