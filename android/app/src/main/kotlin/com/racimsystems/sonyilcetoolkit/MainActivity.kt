package com.racimsystems.sonyilcetoolkit

import android.content.Intent
import com.example.myapplication.camera.UsbCameraPlugin
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterActivity() {

    private var usbCameraPlugin: UsbCameraPlugin? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        val plugin = UsbCameraPlugin(context)
        plugin.setupChannels(flutterEngine.dartExecutor.binaryMessenger)
        usbCameraPlugin = plugin

        if (intent != null) {
            plugin.handleIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        usbCameraPlugin?.handleIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        usbCameraPlugin?.dispose()
        usbCameraPlugin = null
    }
}
