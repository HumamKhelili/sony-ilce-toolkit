import 'package:flutter_riverpod/flutter_riverpod.dart';

class LogEntry {
  final DateTime timestamp;
  final String level;
  final String message;

  const LogEntry({
    required this.timestamp,
    required this.level,
    required this.message,
  });
}

class DiagnosticsNotifier extends StateNotifier<List<LogEntry>> {
  DiagnosticsNotifier() : super(_initialLogs);

  static final List<LogEntry> _initialLogs = [
    LogEntry(timestamp: DateTime.now().subtract(const Duration(minutes: 10)), level: 'INFO', message: 'Application initialized successfully.'),
    LogEntry(timestamp: DateTime.now().subtract(const Duration(minutes: 8)), level: 'DEBUG', message: 'UsbHostManager initialized and scanning endpoints.'),
    LogEntry(timestamp: DateTime.now().subtract(const Duration(minutes: 5)), level: 'INFO', message: 'Extension modules catalog loaded (5 modules found).'),
    LogEntry(timestamp: DateTime.now().subtract(const Duration(minutes: 2)), level: 'WARN', message: 'Camera firmware state is UNKNOWN until verified handshake.'),
  ];

  void addLog(String level, String message) {
    state = [
      LogEntry(timestamp: DateTime.now(), level: level, message: message),
      ...state,
    ];
  }

  void clearLogs() {
    state = [];
  }
}

final diagnosticsProvider = StateNotifierProvider<DiagnosticsNotifier, List<LogEntry>>((ref) {
  return DiagnosticsNotifier();
});
