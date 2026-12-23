import 'package:flutter/services.dart';

class CameraEventChannel {
  static const EventChannel _eventChannel =
  EventChannel('com.sony_ilcetoolkit/camera_events');

  Stream<dynamic>? _cachedStream;

  Stream<dynamic> get eventStream =>
      _cachedStream ??= _eventChannel.receiveBroadcastStream();
}
