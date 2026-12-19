import 'package:flutter/foundation.dart';

/// Structured logging utility for SonyILCE Toolkit
class AppLogger {
  static const String _defaultTag = 'SonyILCEToolkit';

  static void d(String message, {String tag = _defaultTag}) {
    if (kDebugMode) {
      print('[$tag][DEBUG] $message');
    }
  }

  static void i(String message, {String tag = _defaultTag}) {
    if (kDebugMode) {
      print('[$tag][INFO] $message');
    }
  }

  static void w(String message, {String tag = _defaultTag, dynamic error}) {
    if (kDebugMode) {
      print('[$tag][WARN] $message ${error != null ? ': $error' : ''}');
    }
  }

  static void e(String message, {String tag = _defaultTag, dynamic error, StackTrace? stackTrace}) {
    if (kDebugMode) {
      print('[$tag][ERROR] $message ${error != null ? ': $error' : ''}');
      if (stackTrace != null) {
        print(stackTrace);
      }
    }
  }
}
