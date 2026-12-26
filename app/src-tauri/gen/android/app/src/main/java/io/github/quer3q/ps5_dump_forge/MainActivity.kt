package io.github.quer3q.ps5_dump_forge

import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.system.Os
import androidx.activity.enableEdgeToEdge

class MainActivity : TauriActivity() {
    private var multicast: WifiManager.MulticastLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // Rust Connect starts during Tauri setup; it checks this Android-owned spelling before canonicalizing it.
        val external = try { getExternalFilesDirs(null).filterNotNull().firstOrNull { (it.isDirectory || it.mkdirs()) && it.canRead() && it.canWrite() } } catch (_: Exception) { null }
        val name = try { Settings.Global.getString(contentResolver, "device_name") } catch (_: Exception) { null }
        try { Os.setenv("FORGE_ANDROID_SHARE_ROOT", external?.absolutePath ?: "", true) } catch (_: Exception) { /* Connect still starts with its safe defaults. */ }
        try { Os.setenv("FORGE_ANDROID_DEVICE_NAME", name?.takeIf { it.isNotBlank() } ?: Build.MODEL.takeIf { it.isNotBlank() } ?: "Android", true) } catch (_: Exception) { /* The Rust fallback still names the device. */ }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        multicast = try {
            (applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager)?.createMulticastLock("ps5-dump-forge")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) { null }
    }

    override fun onDestroy() {
        try { multicast?.takeIf { it.isHeld }?.release() } catch (_: Exception) { /* The activity is already going away. */ }
        multicast = null
        super.onDestroy()
    }
}
