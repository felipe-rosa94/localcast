package com.localcast.mobile.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.localcast.mobile.signaling.Protocol
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import kotlin.concurrent.thread

data class Tv(val name: String, val host: String, val port: Int, val busy: Boolean)

private const val SERVICE_TYPE = "_localcast._tcp"
private const val BEACON_TTL_MS = 8000L

class TvDiscovery(context: Context) {
    val tvs = MutableStateFlow<List<Tv>>(emptyList())

    private val nsd = context.getSystemService(NsdManager::class.java)
    private val multicastLock = context.applicationContext.getSystemService(WifiManager::class.java)
        .createMulticastLock("LocalCast:discovery")
    private val main = Handler(Looper.getMainLooper())
    private val nsdTvs = LinkedHashMap<String, Tv>()
    private val beaconTvs = LinkedHashMap<String, Pair<Tv, Long>>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null
    @Volatile private var socket: DatagramSocket? = null
    private var generation = 0

    private val expire = object : Runnable {
        override fun run() {
            val limit = SystemClock.elapsedRealtime() - BEACON_TTL_MS
            if (beaconTvs.values.removeAll { it.second < limit }) publish()
            main.postDelayed(this, 1000)
        }
    }

    fun start() {
        if (listener != null) return
        generation++
        multicastLock.acquire()
        startNsd(generation)
        startBeacons(generation)
        main.post(expire)
    }

    fun stop() {
        val current = listener ?: return
        listener = null
        generation++
        runCatching { nsd.stopServiceDiscovery(current) }
        socket?.close()
        socket = null
        main.removeCallbacks(expire)
        resolveQueue.clear()
        resolving = false
        nsdTvs.clear()
        beaconTvs.clear()
        publish()
        if (multicastLock.isHeld) multicastLock.release()
    }

    private fun publish() {
        tvs.value = (beaconTvs.values.map { it.first } + nsdTvs.values).distinctBy { "${it.host}:${it.port}" }
            .sortedBy { it.name }
    }

    private fun onMain(current: Int, block: () -> Unit) {
        main.post { if (current == generation) block() }
    }

    private fun startNsd(current: Int) {
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD discovery failed: $errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = onMain(current) {
                resolveQueue.add(info)
                resolveNext(current)
            }
            override fun onServiceLost(info: NsdServiceInfo) = onMain(current) {
                if (nsdTvs.remove(info.serviceName) != null) publish()
            }
        }
        listener = discovery
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
    }

    @Suppress("DEPRECATION")
    private fun resolveNext(current: Int) {
        if (resolving) return
        val next = resolveQueue.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = done(null)
            override fun onServiceResolved(info: NsdServiceInfo) = done(info)

            private fun done(info: NsdServiceInfo?) = onMain(current) {
                resolving = false
                val host = info?.host?.hostAddress
                if (info != null && host != null) {
                    fun attribute(key: String) = info.attributes[key]?.let { String(it) }
                    nsdTvs[info.serviceName] = Tv(
                        attribute("name") ?: info.serviceName,
                        host,
                        attribute("port")?.toIntOrNull() ?: info.port,
                        attribute("state") == "busy"
                    )
                    publish()
                }
                resolveNext(current)
            }
        })
    }

    private fun startBeacons(current: Int) {
        val receiver = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(8766))
            }
        }.getOrElse {
            Log.w(TAG, "beacon socket unavailable: ${it.message}")
            return
        }
        socket = receiver
        thread(isDaemon = true, name = "LocalCast-Discovery") {
            val buffer = ByteArray(2048)
            while (!receiver.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                if (runCatching { receiver.receive(packet) }.isFailure) break
                val beacon = Protocol.parseBeacon(String(packet.data, 0, packet.length)) ?: continue
                val host = packet.address.hostAddress ?: continue
                onMain(current) {
                    val tv = Tv(beacon.name, host, beacon.port, beacon.busy)
                    beaconTvs["$host:${beacon.port}"] = tv to SystemClock.elapsedRealtime()
                    publish()
                }
            }
        }
    }

    private companion object {
        const val TAG = "TvDiscovery"
    }
}
