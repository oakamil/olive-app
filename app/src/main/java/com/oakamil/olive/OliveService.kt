// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.Manifest
import android.R.drawable
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.io.FileDescriptor
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Keeps the plate-solving engine and telescope protocol listeners alive while the engine is running.
 *
 * Lifecycle:
 * - Promotes to a `FOREGROUND_SERVICE_TYPE_CAMERA` foreground service for `NATIVE`/`UVC` modes
 *   (requires `CAMERA` permission); `DEMO` and `EFINDER` modes run without foreground promotion,
 *   relying on foreground activity / Auto-PiP.
 * - Holds a partial wake lock and (when Wi-Fi is available) a low-latency Wi-Fi lock and multicast lock
 *   so incoming LX200/Alpaca clients and outgoing Wi-Fi mount/e-finder sessions stay responsive.
 * - Accepts TCP connections for LX200 (port 4030) and ASCOM Alpaca (port 11111, IPv4 & IPv6) via
 *   `android.system.Os` sockets, detaching and handing accepted client fds off to Rust.
 */
class OliveService : Service() {

    companion object {
        const val EXTRA_ENGINE_MODE = "ENGINE_MODE"
        const val ACTION_ENGINE_TIMED_OUT = "com.oakamil.olive.ACTION_ENGINE_TIMED_OUT"
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val channelId = "OliveServiceChannel"
    private val mainHandler = Handler(Looper.getMainLooper())
    private var latestStartId: Int = 0
    private var taskRemovalInProgress: Boolean = false

    override fun onCreate() {
        super.onCreate()
        acquireWifiLocks()
        createNotificationChannel()
        startServers()
    }

    private fun acquireWifiLocks() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)) return
        val wifiManager =
            applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager ?: return
        if (multicastLock == null) {
            try {
                multicastLock =
                    wifiManager.createMulticastLock("OliveAlpacaMulticastLock").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
            } catch (e: Exception) {
                Log.w("OliveService", "Unable to acquire Wi-Fi multicast lock", e)
                multicastLock = null
            }
        }
        if (wifiLock == null) {
            try {
                wifiLock = wifiManager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                    "OliveLowLatencyWifiLock"
                ).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (e: Exception) {
                Log.w("OliveService", "Unable to acquire low-latency Wi-Fi lock", e)
                wifiLock = null
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        taskRemovalInProgress = false
        val mode = intent?.getStringExtra(EXTRA_ENGINE_MODE) ?: "NATIVE"
        val promoteForeground = mode != "DEMO" && mode != "EFINDER"
        if (promoteForeground) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.CAMERA
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(
                    "OliveService",
                    "Missing CAMERA permission for foreground service promotion (mode=$mode); stopping service."
                )
                stopSelf(startId)
                return START_NOT_STICKY
            }

            val notification: Notification = NotificationCompat.Builder(this, channelId)
                .setContentTitle(getString(R.string.notif_engine_title))
                .setContentText(getString(R.string.notif_engine_text))
                .setSmallIcon(drawable.ic_menu_camera)
                .build()

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
                } else {
                    startForeground(1, notification)
                }
            } catch (e: Exception) {
                Log.e("OliveService", "Failed to start foreground service (mode=$mode)", e)
                stopSelf(startId)
                return START_NOT_STICKY
            }
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }

        acquireWifiLocks()
        acquireWakeLock()

        return START_NOT_STICKY
    }

    // Android 15+ foreground-service timeout callback: notify UI, stop native engine, release locks.
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        Log.w(
            "OliveService",
            "Foreground service onTimeout received (fgsType=$fgsType, startId=$startId). Stopping engine and service gracefully."
        )
        sendBroadcast(Intent(ACTION_ENGINE_TIMED_OUT).setPackage(packageName))
        Thread({
            try {
                OliveEngine.stopEngine()
            } catch (e: Exception) {
                Log.w("OliveService", "Error stopping native engine on FGS timeout", e)
            }
        }, "OliveTimeoutShutdown").start()
        releaseWakeLock()
        releaseWifiLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    // Swiping Olive out of Recents shuts down the native engine, mount socket, and foreground service cleanly.
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (taskRemovalInProgress) return
        taskRemovalInProgress = true
        val capturedStartId = latestStartId
        Log.i("OliveService", "Task removed from Recents; shutting down engine and service.")
        Thread({
            try {
                OliveEngine.stopEngine()
            } catch (e: Exception) {
                Log.w("OliveService", "Error stopping native engine on task removal", e)
            } finally {
                mainHandler.post {
                    if (latestStartId == capturedStartId) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        if (capturedStartId != 0) {
                            stopSelf(capturedStartId)
                        } else {
                            stopSelf()
                        }
                    }
                }
            }
        }, "OliveTaskRemovedShutdown").start()
    }

    override fun onDestroy() {
        releaseWifiLocks()
        releaseWakeLock()
        stopServers()
        super.onDestroy()
    }

    private fun releaseWifiLocks() {
        multicastLock?.let { lock ->
            try {
                if (lock.isHeld) {
                    lock.release()
                }
            } catch (e: Exception) {
                Log.w("OliveService", "Error releasing Wi-Fi multicast lock", e)
            }
        }
        multicastLock = null
        wifiLock?.let { lock ->
            try {
                if (lock.isHeld) {
                    lock.release()
                }
            } catch (e: Exception) {
                Log.w("OliveService", "Error releasing low-latency Wi-Fi lock", e)
            }
        }
        wifiLock = null
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    private fun createNotificationChannel() {
        val serviceChannel = NotificationChannel(
            channelId,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(serviceChannel)
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "OliveAstro::EngineWakeLock"
            )
            wakeLock?.acquire(4 * 60 * 60 * 1000L) // 4 hours timeout
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
        wakeLock = null
    }

    private class ServerListener(val thread: Thread, @Volatile var fd: FileDescriptor? = null)

    private var serverListeners: List<ServerListener> = emptyList()

    // Starts LX200 (TCP 4030) and Alpaca (TCP 11111, IPv4 & IPv6), detaching accepted fds to Rust.
    private fun startServers() {
        serverListeners = listOf(
            startFdHandoffServer("LX200", 4030, isIpv6 = false, OliveEngine::handleLx200Connection),
            startFdHandoffServer(
                "Alpaca V4",
                11111,
                isIpv6 = false,
                OliveEngine::handleAlpacaConnection
            ),
            startFdHandoffServer(
                "Alpaca V6",
                11111,
                isIpv6 = true,
                OliveEngine::handleAlpacaConnection
            )
        )
    }

    private fun startFdHandoffServer(
        label: String,
        port: Int,
        isIpv6: Boolean,
        onAcceptFd: (Int) -> Unit
    ): ServerListener {
        lateinit var listener: ServerListener
        val thread = Thread {
            var localFd: FileDescriptor? = null
            try {
                val domain = if (isIpv6) OsConstants.AF_INET6 else OsConstants.AF_INET
                val fd = Os.socket(domain, OsConstants.SOCK_STREAM, 0)
                localFd = fd
                listener.fd = fd
                Os.setsockoptInt(fd, OsConstants.SOL_SOCKET, OsConstants.SO_REUSEADDR, 1)
                if (isIpv6) {
                    try {
                        Os.setsockoptInt(fd, OsConstants.IPPROTO_IPV6, OsConstants.IPV6_V6ONLY, 1)
                    } catch (e: Exception) {
                        Log.e("OliveService", "Could not set IPV6_V6ONLY", e)
                    }
                }
                val bindAddr = InetAddress.getByName(if (isIpv6) "::" else "0.0.0.0")
                Os.bind(fd, InetSocketAddress(bindAddr, port))
                Os.listen(fd, 50)

                while (!Thread.currentThread().isInterrupted) {
                    try {
                        val clientFd = Os.accept(fd, null)
                        var pfd: ParcelFileDescriptor? = null
                        try {
                            // Duplicate and detach so Rust takes sole ownership of the socket fd.
                            pfd = ParcelFileDescriptor.dup(clientFd)
                            val nativeFd = pfd.detachFd()
                            pfd = null
                            Log.d("OliveService", "$label accepted socket (fd=$nativeFd)")
                            onAcceptFd(nativeFd)
                        } catch (e: Exception) {
                            Log.e("OliveService", "$label error during handoff", e)
                        } finally {
                            closeQuietly(pfd)
                            try {
                                Os.close(clientFd)
                            } catch (_: Exception) {
                            }
                        }
                    } catch (e: Exception) {
                        if (!Thread.currentThread().isInterrupted) {
                            Log.e("OliveService", "$label error during accept", e)
                        }
                    }
                }
            } catch (e: Exception) {
                if (!Thread.currentThread().isInterrupted) {
                    Log.e("OliveService", "$label server FATAL error", e)
                }
            } finally {
                listener.fd = null
                closeServerFd(localFd)
            }
        }
        listener = ServerListener(thread)
        thread.start()
        return listener
    }

    private fun closeQuietly(closeable: Closeable?) {
        try {
            closeable?.close()
        } catch (_: Exception) {
        }
    }

    private fun closeServerFd(fd: FileDescriptor?) {
        fd ?: return
        try {
            try {
                Os.shutdown(fd, OsConstants.SHUT_RDWR)
            } catch (_: Exception) {
            }
            Os.close(fd)
        } catch (_: Exception) {
        }
    }

    private fun stopServers() {
        for (s in serverListeners) {
            s.thread.interrupt()
            val fd = s.fd.also { s.fd = null }
            try {
                fd?.let { Os.shutdown(it, OsConstants.SHUT_RDWR) }
            } catch (_: Exception) {
            }
        }
        serverListeners = emptyList()
    }
}
