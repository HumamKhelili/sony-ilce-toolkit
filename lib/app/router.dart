import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:sony_ilce_toolkit/features/dashboard/presentation/dashboard_screen.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_connection_screen.dart';
import 'package:sony_ilce_toolkit/features/extensions/presentation/extension_modules_screen.dart';
import 'package:sony_ilce_toolkit/features/sd_card/presentation/sd_card_manager_screen.dart';
import 'package:sony_ilce_toolkit/features/diagnostics/presentation/diagnostics_screen.dart';
import 'package:sony_ilce_toolkit/features/settings/presentation/settings_screen.dart';
import 'package:sony_ilce_toolkit/app/theme/app_colors.dart';

final GlobalKey<NavigatorState> _rootNavigatorKey = GlobalKey<NavigatorState>();

final routerProvider = Provider<GoRouter>((ref) {
  return GoRouter(
    navigatorKey: _rootNavigatorKey,
    initialLocation: '/dashboard',
    routes: [
      ShellRoute(
        builder: (context, state, child) {
          return MainScaffold(child: child);
        },
        routes: [
          GoRoute(
            path: '/dashboard',
            name: 'dashboard',
            builder: (context, state) => const DashboardScreen(),
          ),
          GoRoute(
            path: '/connection',
            name: 'connection',
            builder: (context, state) => const CameraConnectionScreen(),
          ),
          GoRoute(
            path: '/modules',
            name: 'modules',
            builder: (context, state) => const ExtensionModulesScreen(),
          ),
          GoRoute(
            path: '/storage',
            name: 'storage',
            builder: (context, state) => const SdCardManagerScreen(),
          ),
          GoRoute(
            path: '/diagnostics',
            name: 'diagnostics',
            builder: (context, state) => const DiagnosticsScreen(),
          ),
          GoRoute(
            path: '/settings',
            name: 'settings',
            builder: (context, state) => const SettingsScreen(),
          ),
        ],
      ),
    ],
  );
});

class MainScaffold extends StatelessWidget {
  final Widget child;

  const MainScaffold({super.key, required this.child});

  int _calculateSelectedIndex(BuildContext context) {
    final location = GoRouterState.of(context).uri.path;
    if (location.startsWith('/dashboard')) return 0;
    if (location.startsWith('/connection')) return 1;
    // if (location.startsWith('/modules')) return 2;
    // if (location.startsWith('/storage')) return 3;
    // if (location.startsWith('/diagnostics')) return 4;
    // if (location.startsWith('/settings')) return 5;
    return 0;
  }

  void _onItemTapped(BuildContext context, int index) {
    switch (index) {
      case 0:
        context.go('/dashboard');
        break;
      case 1:
        context.go('/connection');
        break;
      // case 2:
      //   context.go('/modules');
      //   break;
      // case 3:
      //   context.go('/storage');
      //   break;
      // case 4:
      //   context.go('/diagnostics');
      //   break;
      // case 5:
      //   context.go('/settings');
      //   break;
    }
  }

  @override
  Widget build(BuildContext context) {
    final selectedIndex = _calculateSelectedIndex(context);
    final isWideScreen = MediaQuery.of(context).size.width >= 800;

    const destinations = [
      NavigationDestination(icon: Icon(Icons.dashboard_outlined), selectedIcon: Icon(Icons.dashboard), label: 'Dashboard'),
      NavigationDestination(icon: Icon(Icons.usb_outlined), selectedIcon: Icon(Icons.usb), label: 'Connection'),
      // NavigationDestination(icon: Icon(Icons.extension_outlined), selectedIcon: Icon(Icons.extension), label: 'Modules'),
      // NavigationDestination(icon: Icon(Icons.sd_card_outlined), selectedIcon: Icon(Icons.sd_card), label: 'Storage'),
      // NavigationDestination(icon: Icon(Icons.analytics_outlined), selectedIcon: Icon(Icons.analytics), label: 'Diagnostics'),
      // NavigationDestination(icon: Icon(Icons.settings_outlined), selectedIcon: Icon(Icons.settings), label: 'Settings'),
    ];

    if (isWideScreen) {
      return Scaffold(
        body: Row(
          children: [
            NavigationRail(
              selectedIndex: selectedIndex,
              onDestinationSelected: (index) => _onItemTapped(context, index),
              labelType: NavigationRailLabelType.all,
              destinations: destinations.map((d) => NavigationRailDestination(
                icon: d.icon,
                selectedIcon: d.selectedIcon,
                label: Text(d.label),
              )).toList(),
            ),
            const VerticalDivider(thickness: 1, width: 1),
            Expanded(child: child),
          ],
        ),
      );
    } else {
      return Scaffold(
        body: child,
        bottomNavigationBar: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 8.0),
          child: NavigationBarTheme(
            data: NavigationBarThemeData(
              indicatorColor: AppColors.primaryOrange.withValues(alpha: 0.2),
              labelTextStyle: WidgetStateProperty.all(
                const TextStyle(fontSize: 10),
              ),
              iconTheme: WidgetStateProperty.all(
                const IconThemeData(size: 20),
              ),
            ),
            child: NavigationBar(
              selectedIndex: selectedIndex,
              onDestinationSelected: (index) => _onItemTapped(context, index),
              destinations: destinations,
            ),
          ),
        ),
      );
    }
  }
}
