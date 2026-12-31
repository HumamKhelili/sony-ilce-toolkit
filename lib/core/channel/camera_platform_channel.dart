import 'package:flutter/services.dart';

class CameraPlatformChannel {
  static const MethodChannel _channel = MethodChannel('com.sony_ilcetoolkit/camera_bridge');

  Future<List<Map<dynamic, dynamic>>> listUsbDevices() async {
    final result = await _channel.invokeMethod<List<dynamic>>('listUsbDevices');
    return result?.map((e) => e as Map<dynamic, dynamic>).toList() ?? [];
  }

  Future<bool> requestUsbPermission(int deviceId) async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'requestUsbPermission',
      {'deviceId': deviceId},
    );
    return result?['granted'] == true;
  }

  Future<Map<dynamic, dynamic>> openUsbDevice(int deviceId) async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('openUsbDevice', {'deviceId': deviceId});
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> closeUsbDevice() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('closeUsbDevice');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> getConnectionStatus() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getConnectionStatus');
    return result ?? {};
  }

  Future<bool> isUsbOperationBusy() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'getUsbOperationStatus',
    );
    return result?['busy'] == true;
  }

  Future<Map<dynamic, dynamic>> getPlatformInfo() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getPlatformInfo');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> startM1Switch() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('startM1Switch');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> startReturnToNormalUsbMode() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('startReturnToNormalUsbMode');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> cancelM1Switch() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('cancelM1Switch');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> getM1Status() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getM1Status');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> startM2Probe() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('startM2Probe');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> cancelM2Probe() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('cancelM2Probe');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> getM2Status() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getM2Status');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
    bool includeKernelModule = false,
    String? payloadId,
  }) async {
    final args = <String, dynamic>{
      'userConfirmedMutations': userConfirmedMutations,
      'openAfterDeploy': openAfterDeploy,
      'includeKernelModule': includeKernelModule,
    };
    if (payloadId != null) {
      args['payloadId'] = payloadId;
    }
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'startM3Deploy',
      args,
    );
    return result ?? {};
  }

  Future<List<Map<dynamic, dynamic>>> listM3Payloads() async {
    final result = await _channel.invokeMethod<List<dynamic>>('listM3Payloads');
    return result?.map((e) => e as Map<dynamic, dynamic>).toList() ?? [];
  }

  Future<Map<dynamic, dynamic>> cancelM3Deploy() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('cancelM3Deploy');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> getM3Status() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getM3Status');
    return result ?? {};
  }
}
