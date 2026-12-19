import 'package:flutter/material.dart';
import '../../features/extensions/domain/extension_status.dart';
import '../../features/camera/domain/camera_firmware.dart';

class StatusChip extends StatelessWidget {
  final String label;
  final Color color;
  final IconData? icon;

  const StatusChip({
    super.key,
    required this.label,
    required this.color,
    this.icon,
  });

  factory StatusChip.fromExtensionStatus(ExtensionStatus status) {
    switch (status) {
      case ExtensionStatus.documentedFeature:
        return const StatusChip(label: 'Documented', color: Colors.blueGrey, icon: Icons.description);
      case ExtensionStatus.localDocumentAvailable:
        return const StatusChip(label: 'Local Available', color: Colors.indigo, icon: Icons.folder);
      case ExtensionStatus.detectedInCamera:
        return const StatusChip(label: 'Detected in Camera', color: Colors.amber, icon: Icons.camera_alt);
      case ExtensionStatus.verifiedActive:
        return const StatusChip(label: 'Verified Active', color: Colors.green, icon: Icons.check_circle);
    }
  }

  factory StatusChip.fromCompatibility(CompatibilityStatus status) {
    switch (status) {
      case CompatibilityStatus.unknown:
        return const StatusChip(label: 'Firmware: Unknown', color: Colors.grey, icon: Icons.help_outline);
      case CompatibilityStatus.unverified:
        return const StatusChip(label: 'Firmware: Unverified', color: Colors.amber, icon: Icons.warning_amber);
      case CompatibilityStatus.compatible:
        return const StatusChip(label: 'Firmware: Compatible', color: Colors.green, icon: Icons.verified);
      case CompatibilityStatus.incompatible:
        return const StatusChip(label: 'Firmware: Incompatible', color: Colors.red, icon: Icons.error);
    }
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.15),
        borderRadius: BorderRadius.circular(20),
        border: Border.all(color: color.withValues(alpha: 0.4)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (icon != null) ...[
            Icon(icon, size: 14, color: color),
            const SizedBox(width: 6),
          ],
          Flexible(
            child: Text(
              label,
              style: TextStyle(
                color: color,
                fontSize: 12,
                fontWeight: FontWeight.w600,
              ),
              overflow: TextOverflow.ellipsis,
              maxLines: 1,
            ),
          ),
        ],
      ),
    );
  }
}
