import 'package:flutter/services.dart';
import 'package:crypto/crypto.dart';
import 'package:sony_ilce_toolkit/core/errors/app_exception.dart';

class ExtensionPayloadManager {
  static const String payloadAssetPath = 'assets/payloads/demo_native_tab7_ram_en.so';
  static const String expectedFilename = 'demo_native_tab7_ram_en.so';
  static const int expectedSizeBytes = 469852;
  static const String expectedSha256 = '2394D4574F3ED5312F97A8CF172FA59BEE29E037800E6F761E2064D042DF6448';
  static const String upstreamCommit = '4bbe66beaac543e783c87aacf88e059051230183';

  /// Loads and strictly verifies the English A7R III RAM extension binary payload.
  /// Throws [AppException] if the payload is missing, size does not match, or SHA-256 verification fails.
  static Future<Uint8List> loadAndVerifyPayload({AssetBundle? bundle}) async {
    final assetBundle = bundle ?? rootBundle;

    ByteData data;
    try {
      data = await assetBundle.load(payloadAssetPath);
    } catch (e) {
      throw PayloadException(
        code: 'PAYLOAD_MISSING',
        message: 'Required English extension payload ($expectedFilename) is missing or cannot be read: $e',
      );
    }

    final bytes = data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes);

    // 1. Size verification
    if (bytes.length != expectedSizeBytes) {
      throw PayloadException(
        code: 'PAYLOAD_SIZE_MISMATCH',
        message: 'Payload size verification failed. Expected $expectedSizeBytes bytes, got ${bytes.length} bytes.',
      );
    }

    // 2. SHA-256 integrity verification
    final digest = sha256.convert(bytes);
    final calculatedSha = digest.toString().toUpperCase();

    if (calculatedSha != expectedSha256) {
      throw PayloadException(
        code: 'PAYLOAD_INTEGRITY_FAILED',
        message: 'Payload SHA-256 integrity check failed. Expected $expectedSha256, got $calculatedSha.',
      );
    }

    return bytes;
  }
}
