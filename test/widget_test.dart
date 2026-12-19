import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/main.dart';

void main() {
  testWidgets('SonyILCEToolkitApp smoke test & dashboard rendering', (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    // Build our app and trigger a frame.
    await tester.pumpWidget(
      const ProviderScope(
        child: SonyILCEToolkitApp(),
      ),
    );

    // Verify that Dashboard screen renders with title
    expect(find.text('SonyILCE Toolkit Dashboard'), findsOneWidget);

    // Verify quick overview sections exist
    expect(find.text('Extension Modules'), findsAtLeastNWidgets(1));
    expect(find.text('Storage'), findsAtLeastNWidgets(1));
    expect(find.text('System Diagnostics'), findsAtLeastNWidgets(1));
  });
}
