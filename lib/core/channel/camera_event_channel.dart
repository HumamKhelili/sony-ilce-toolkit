import 'package:flutter/services.dart';

class CameraEventChannel {
  static const EventChannel _channel = EventChannel('com.sony_ilcetoolkit/camera_events');

  Stream<dynamic> get eventStream {
    return _channel.receiveBroadcastStream();
  }
}
