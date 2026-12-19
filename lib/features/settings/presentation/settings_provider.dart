import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

class SettingsState {
  final ThemeMode themeMode;
  final String logLevel;
  final bool diagnosticsEnabled;
  final bool autoConnectUsb;

  const SettingsState({
    this.themeMode = ThemeMode.dark,
    this.logLevel = 'DEBUG',
    this.diagnosticsEnabled = true,
    this.autoConnectUsb = false,
  });

  SettingsState copyWith({
    ThemeMode? themeMode,
    String? logLevel,
    bool? diagnosticsEnabled,
    bool? autoConnectUsb,
  }) {
    return SettingsState(
      themeMode: themeMode ?? this.themeMode,
      logLevel: logLevel ?? this.logLevel,
      diagnosticsEnabled: diagnosticsEnabled ?? this.diagnosticsEnabled,
      autoConnectUsb: autoConnectUsb ?? this.autoConnectUsb,
    );
  }
}

class SettingsNotifier extends StateNotifier<SettingsState> {
  SettingsNotifier() : super(const SettingsState());

  void setThemeMode(ThemeMode mode) {
    state = state.copyWith(themeMode: mode);
  }

  void setLogLevel(String level) {
    state = state.copyWith(logLevel: level);
  }

  void toggleDiagnostics(bool enabled) {
    state = state.copyWith(diagnosticsEnabled: enabled);
  }

  void toggleAutoConnect(bool enabled) {
    state = state.copyWith(autoConnectUsb: enabled);
  }
}

final settingsProvider = StateNotifierProvider<SettingsNotifier, SettingsState>((ref) {
  return SettingsNotifier();
});
