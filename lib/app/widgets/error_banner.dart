import 'package:flutter/material.dart';

class ErrorBanner extends StatelessWidget {
  final String message;
  final VoidCallback? onRetry;

  const ErrorBanner({
    super.key,
    required this.message,
    this.onRetry,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: Colors.red.withValues(alpha: 0.15),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: Colors.red.withValues(alpha: 0.5)),
      ),
      child: Row(
        children: [
          const Icon(Icons.error_outline, color: Colors.red),
          const SizedBox(width: 12),
          Expanded(
            child: Text(
              message,
              style: const TextStyle(color: Colors.redAccent, fontSize: 13),
              softWrap: true,
            ),
          ),
          if (onRetry != null) ...[
            const SizedBox(width: 8),
            Flexible(
              child: TextButton(
                onPressed: onRetry,
                child: const Text('Retry', style: TextStyle(color: Colors.redAccent, fontWeight: FontWeight.bold), overflow: TextOverflow.ellipsis, maxLines: 1),
              ),
            ),
          ],
        ],
      ),
    );
  }
}
