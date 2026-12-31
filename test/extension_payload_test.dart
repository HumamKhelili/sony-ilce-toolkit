import 'dart:typed_data';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sony_ilce_toolkit/features/extensions/domain/extension_payload_manager.dart';
import 'package:sony_ilce_toolkit/core/errors/app_exception.dart';

class MockAssetBundle extends Fake implements AssetBundle {
  final Map<String, ByteData> mockAssets;

  MockAssetBundle(this.mockAssets);

  @override
  Future<ByteData> load(String key) async {
    if (mockAssets.containsKey(key)) {
      return mockAssets[key]!;
    }
    throw Exception('Asset not found: $key');
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('ExtensionPayloadManager loads and verifies real payload correctly', () async {
    // Read the actual file copied into assets
    final realFileBytes = await ExtensionPayloadManager.loadAndVerifyPayload();
    expect(realFileBytes.length, ExtensionPayloadManager.expectedSizeBytes);
    expect(realFileBytes.length, 1113712);
  });

  test('ExtensionPayloadManager rejects payload with incorrect size', () async {
    // Create invalid sized bytes
    final invalidBytes = Uint8List(100);
    final byteData = ByteData.view(invalidBytes.buffer);

    final mockBundle = MockAssetBundle({
      ExtensionPayloadManager.payloadAssetPath: byteData,
    });

    expect(
      () => ExtensionPayloadManager.loadAndVerifyPayload(bundle: mockBundle),
      throwsA(isA<PayloadException>().having((e) => e.code, 'code', 'PAYLOAD_SIZE_MISMATCH')),
    );
  });

  test('ExtensionPayloadManager rejects payload with incorrect SHA-256', () async {
    // Create correct size but garbage content
    final wrongBytes = Uint8List(ExtensionPayloadManager.expectedSizeBytes);
    for (int i = 0; i < wrongBytes.length; i++) {
      wrongBytes[i] = i % 256;
    }
    final byteData = ByteData.view(wrongBytes.buffer);

    final mockBundle = MockAssetBundle({
      ExtensionPayloadManager.payloadAssetPath: byteData,
    });

    expect(
      () => ExtensionPayloadManager.loadAndVerifyPayload(bundle: mockBundle),
      throwsA(isA<PayloadException>().having((e) => e.code, 'code', 'PAYLOAD_INTEGRITY_FAILED')),
    );
  });
}
