package com.audiosync.app.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.audiosync.app.protocol.SessionJoinInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets

data class DiscoveredRoom(
    val serviceName: String,
    val roomName: String,
    val hostIp: String,
    val port: Int,
    val token: String
) {
    fun toJoinInfo(): SessionJoinInfo = SessionJoinInfo(
        hostIp = hostIp,
        port = port,
        token = token,
        roomName = roomName
    )
}

class LocalRoomDiscovery(context: Context) {

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val _rooms = MutableStateFlow<List<DiscoveredRoom>>(emptyList())
    val rooms: StateFlow<List<DiscoveredRoom>> = _rooms.asStateFlow()

    private val _discoveryError = MutableStateFlow<String?>(null)
    val discoveryError: StateFlow<String?> = _discoveryError.asStateFlow()

    fun advertiseRoom(joinInfo: SessionJoinInfo) {
        val manager = nsdManager ?: return
        stopAdvertising()

        val info = NsdServiceInfo().apply {
            serviceName = "AudioSync-${joinInfo.roomName.take(20)}"
            serviceType = SERVICE_TYPE
            port = joinInfo.port
            setAttribute("token", joinInfo.token)
            setAttribute("room", joinInfo.roomName)
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stopAdvertising() {
        val manager = nsdManager ?: return
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { manager.unregisterService(listener) }
    }

    fun startDiscovery() {
        val manager = nsdManager ?: run {
            _discoveryError.value = "Descubrimiento NSD no disponible en este dispositivo."
            return
        }
        stopDiscovery()
        _rooms.value = emptyList()
        _discoveryError.value = null

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("audiosync")) return
                @Suppress("DEPRECATION")
                runCatching {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val ip = resolved.host?.hostAddress ?: return
                            val port = resolved.port
                            val attrs = resolved.attributes
                            val token = attrs["token"]?.toString(StandardCharsets.UTF_8) ?: return
                            val room = attrs["room"]?.toString(StandardCharsets.UTF_8)
                                ?: resolved.serviceName.removePrefix("AudioSync-")
                            val entry = DiscoveredRoom(
                                serviceName = resolved.serviceName,
                                roomName = room,
                                hostIp = ip,
                                port = port,
                                token = token
                            )
                            _rooms.value = (_rooms.value.filterNot { it.serviceName == entry.serviceName } + entry)
                        }
                    })
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _rooms.value = _rooms.value.filterNot { it.serviceName == serviceInfo.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _discoveryError.value = "No se pudo iniciar descubrimiento local (código $errorCode)."
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        discoveryListener = listener
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            _discoveryError.value = "Red local bloqueó el descubrimiento mDNS; usa NFC, QR o IP manual."
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager ?: return
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching { manager.stopServiceDiscovery(listener) }
    }

    companion object {
        const val SERVICE_TYPE = "_audiosync._tcp."
    }
}
