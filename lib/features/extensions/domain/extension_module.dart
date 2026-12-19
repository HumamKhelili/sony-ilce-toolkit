import 'extension_status.dart';

class ExtensionModule {
  final String id;
  final String name;
  final String description;
  final ExtensionStatus status;
  final String? version;
  final String? author;

  const ExtensionModule({
    required this.id,
    required this.name,
    required this.description,
    required this.status,
    this.version,
    this.author,
  });
}
