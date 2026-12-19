enum ExtensionStatus {
  /// A feature described in documentation or design notes (not present on device or storage).
  documentedFeature,

  /// Documentation or resource bundle is available in local app storage (SAF / assets).
  localDocumentAvailable,

  /// Module or service signature detected via camera enumeration or interface queries.
  detectedInCamera,

  /// Module verified as actively running or injected on the camera.
  verifiedActive,
}
