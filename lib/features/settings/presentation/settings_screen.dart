import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/app/widgets/app_card.dart';
import 'package:sony_ilce_toolkit/features/settings/presentation/settings_provider.dart';

class SettingsScreen extends ConsumerWidget {
  const SettingsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final settings = ref.watch(settingsProvider);
    final notifier = ref.read(settingsProvider.notifier);

    return Scaffold(
      appBar: AppBar(
        title: const Text('Preferences & Settings'),
      ),
      body: SingleChildScrollView(
        padding: const EdgeInsets.all(16.0),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'Appearance & Theme',
              style: Theme.of(context).textTheme.titleLarge?.copyWith(color: Theme.of(context).colorScheme.primary),
              overflow: TextOverflow.ellipsis,
              maxLines: 1,
            ),
            const SizedBox(height: 8),
            AppCard(
              child: Column(
                children: [
                  SwitchListTile(
                    title: const Text('Dark Mode (Default Photography Aesthetic)'),
                    subtitle: const Text('Professional high-contrast dark theme optimized for low-light environments.'),
                    value: settings.themeMode == ThemeMode.dark,
                    onChanged: (val) {
                      notifier.setThemeMode(val ? ThemeMode.dark : ThemeMode.light);
                    },
                  ),
                ],
              ),
            ),
            const SizedBox(height: 20),
            Text(
              'Logging & Debugging',
              style: Theme.of(context).textTheme.titleLarge?.copyWith(color: Theme.of(context).colorScheme.primary),
              overflow: TextOverflow.ellipsis,
              maxLines: 1,
            ),
            const SizedBox(height: 8),
            AppCard(
              child: Column(
                children: [
                  ListTile(
                    title: const Text('Logging Level'),
                    subtitle: Text('Current: ${settings.logLevel}'),
                    trailing: DropdownButton<String>(
                      value: settings.logLevel,
                      items: const [
                        DropdownMenuItem(value: 'VERBOSE', child: Text('VERBOSE')),
                        DropdownMenuItem(value: 'DEBUG', child: Text('DEBUG')),
                        DropdownMenuItem(value: 'INFO', child: Text('INFO')),
                        DropdownMenuItem(value: 'WARN', child: Text('WARN')),
                      ],
                      onChanged: (val) {
                        if (val != null) notifier.setLogLevel(val);
                      },
                    ),
                  ),
                  const Divider(),
                  SwitchListTile(
                    title: const Text('Enable Diagnostics Recorder'),
                    subtitle: const Text('Record USB OTG and platform events in diagnostic logs.'),
                    value: settings.diagnosticsEnabled,
                    onChanged: (val) => notifier.toggleDiagnostics(val),
                  ),
                  const Divider(),
                  SwitchListTile(
                    title: const Text('Auto-Connect USB Device'),
                    subtitle: const Text('Automatically attempt handshake upon plugging in Sony camera.'),
                    value: settings.autoConnectUsb,
                    onChanged: (val) => notifier.toggleAutoConnect(val),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 20),
            Text(
              'About & Licensing',
              style: Theme.of(context).textTheme.titleLarge?.copyWith(color: Theme.of(context).colorScheme.primary),
              overflow: TextOverflow.ellipsis,
              maxLines: 1,
            ),
            const SizedBox(height: 8),
            AppCard(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const ListTile(
                    leading: Icon(Icons.info, color: Colors.orange),
                    title: Text('SonyILCE Toolkit for Android'),
                    subtitle: Text('Version 1.0.0-alpha | Build 2025.3\nStrict Safety Invariant Architecture'),
                  ),
                  const Divider(),
                  Padding(
                    padding: const EdgeInsets.all(8.0),
                    child: Text(
                      'All firmware modification and extension features adhere to strict verification boundaries. Unauthorized payload execution is disabled by default.',
                      style: Theme.of(context).textTheme.bodySmall,
                      softWrap: true,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
