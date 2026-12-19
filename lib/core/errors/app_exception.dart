import 'error_codes.dart';

/// Base application exception for SonyILCE Toolkit
abstract class AppException implements Exception {
  final String message;
  final String code;
  final dynamic details;

  const AppException({
    required this.message,
    required this.code,
    this.details,
  });

  @override
  String toString() => '[$code] $message ${details != null ? '(Details: $details)' : ''}';
}

class UsbException extends AppException {
  const UsbException({required super.message, super.code = ErrorCodes.connectionFailed, super.details});
}

class CameraException extends AppException {
  const CameraException({required super.message, super.code = ErrorCodes.firmwareUnverified, super.details});
}

class InjectionException extends AppException {
  const InjectionException({required super.message, super.code = ErrorCodes.injectionNotImplemented, super.details});
}

class StorageException extends AppException {
  const StorageException({required super.message, super.code = ErrorCodes.storageSafMismatch, super.details});
}

class PayloadException extends AppException {
  const PayloadException({required super.message, super.code = ErrorCodes.payloadError, super.details});
}
