package dev.arcdesk.app.net

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Finds VNC and SSH servers on the local network by mDNS (execution plan 5.11, index R§8.9):
 * macOS advertises Screen Sharing as `_rfb._tcp` and Remote Login as `_ssh._tcp`. Each service
 * found is resolved to an address and port. Callbacks arrive on NsdManager's threads; [services]
 * can be read from any thread.
 */
class Discovery(private val nsd: NsdManager) {
    data class Found(val type: String, val name: String, val address: String?, val port: Int) {
        /** The kind of host it would be: "vnc" or "ssh". */
        val kind: String get() = if (type.startsWith("_ssh")) "ssh" else "vnc"
    }

    private val found = ConcurrentHashMap<String, Found>()
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val callbacks = mutableListOf<NsdManager.ServiceInfoCallback>()
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "nsd").apply { isDaemon = true } }
    /** Before Android 14 a resolve runs one at a time: the rest wait here. */
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    @Volatile var running = false
        private set
    @Volatile var error: String? = null
        private set

    val services: List<Found> get() = found.values.sortedWith(compareBy({ it.name }, { it.type }))

    @Synchronized fun start(types: List<String> = TYPES) {
        if (running) return
        running = true
        error = null
        for (t in types) {
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { error = "discover $serviceType: error $errorCode" }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onServiceFound(info: NsdServiceInfo) {
                    found.putIfAbsent(key(t, info.serviceName), Found(t, info.serviceName, null, 0))
                    resolve(t, info)
                }
                override fun onServiceLost(info: NsdServiceInfo) { found.remove(key(t, info.serviceName)) }
            }
            listeners += l
            nsd.discoverServices(t, NsdManager.PROTOCOL_DNS_SD, l)
        }
    }

    @Synchronized fun stop() {
        if (!running) return
        running = false
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        if (Build.VERSION.SDK_INT >= 34) callbacks.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        callbacks.clear()
        waiting.clear()
        resolving = false
        found.clear()
    }

    @Synchronized fun close() {
        stop()
        executor.shutdown()
    }

    private fun resolved(type: String, name: String, addresses: List<InetAddress>, port: Int) {
        val a = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
        found[key(type, name)] = Found(type, name, a?.hostAddress, port)
    }

    private fun resolve(type: String, info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 34) {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                override fun onServiceUpdated(si: NsdServiceInfo) = resolved(type, si.serviceName, si.hostAddresses, si.port)
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() {}
            }
            synchronized(this) { if (running) callbacks += cb else return }
            try {
                nsd.registerServiceInfoCallback(info, executor, cb)
            } catch (e: IllegalArgumentException) {
                error = "resolve ${info.serviceName}: ${e.message}"
            }
        } else {
            synchronized(this) {
                waiting.addLast(info)
                if (resolving) return
            }
            next(type)
        }
    }

    @Suppress("DEPRECATION")        // resolveService and host: the only way before Android 14
    private fun next(type: String) {
        val info = synchronized(this) {
            waiting.removeFirstOrNull().also { resolving = it != null } ?: return
        }
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) = next(type)
            override fun onServiceResolved(si: NsdServiceInfo) {
                resolved(type, si.serviceName, listOfNotNull(si.host), si.port)
                next(type)
            }
        })
    }

    companion object {
        val TYPES = listOf("_rfb._tcp", "_ssh._tcp")
        private fun key(type: String, name: String) = "$type/$name"
    }
}
