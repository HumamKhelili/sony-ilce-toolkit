enum ServiceMode { normal, serviceDiag, developer }

enum InjectionState { idle, preparing, ready, injected, failed, notImplemented }

class InjectionRequest {
  final String moduleId;
  final ServiceMode targetServiceMode;
  final bool verifyOnly;

  const InjectionRequest({
    required this.moduleId,
    required this.targetServiceMode,
    this.verifyOnly = true,
  });
}

class InjectionResult {
  final bool success;
  final InjectionState state;
  final String message;
  final int timestamp;

  const InjectionResult({
    required this.success,
    required this.state,
    required this.message,
    required this.timestamp,
  });
}

abstract class InjectionService {
  Future<ServiceMode> checkServiceModeStatus(int deviceId);
  Future<InjectionResult> executeInjection(InjectionRequest request);
  Future<InjectionResult> rollbackInjection(String moduleId);
}

class MockInjectionService implements InjectionService {
  @override
  Future<ServiceMode> checkServiceModeStatus(int deviceId) async {
    await Future.delayed(const Duration(milliseconds: 100));
    return ServiceMode.normal;
  }

  @override
  Future<InjectionResult> executeInjection(InjectionRequest request) async {
    await Future.delayed(const Duration(milliseconds: 300));
    return InjectionResult(
      success: true,
      state: InjectionState.ready,
      message: 'Mock injection check successful for module ${request.moduleId}',
      timestamp: DateTime.now().millisecondsSinceEpoch,
    );
  }

  @override
  Future<InjectionResult> rollbackInjection(String moduleId) async {
    await Future.delayed(const Duration(milliseconds: 200));
    return InjectionResult(
      success: true,
      state: InjectionState.idle,
      message: 'Mock rollback successful for module $moduleId',
      timestamp: DateTime.now().millisecondsSinceEpoch,
    );
  }
}

class NotImplementedInjectionService implements InjectionService {
  @override
  Future<ServiceMode> checkServiceModeStatus(int deviceId) async {
    throw UnsupportedError('Service mode switching is not implemented or verified on hardware.');
  }

  @override
  Future<InjectionResult> executeInjection(InjectionRequest request) async {
    throw UnsupportedError('Automatic injection engine is not implemented for safety reasons.');
  }

  @override
  Future<InjectionResult> rollbackInjection(String moduleId) async {
    throw UnsupportedError('Rollback operation not supported in unverified state.');
  }
}
