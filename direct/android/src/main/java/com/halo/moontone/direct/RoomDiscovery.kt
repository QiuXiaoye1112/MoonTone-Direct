package com.halo.moontone.direct

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

internal class RoomDiscovery(roomName: String, key: ByteArray, private val connectivity: ConnectivityManager) {
    private val query = "MTQ1".encodeToByteArray()
    private val room = key + roomName.trim().ifBlank { "Android" }.take(24).encodeToByteArray()

    // The default network may be a VPN. Discovery and replies stay on the physical LAN.
    @Suppress("DEPRECATION")
    val network: Network? = connectivity.allNetworks.firstOrNull { network ->
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return@firstOrNull false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
            connectivity.getLinkProperties(network)?.linkAddresses?.any { it.address is Inet4Address } == true
    }

    fun reply(bytes: ByteArray, size: Int, source: InetAddress): ByteArray? {
        if (size != 20 || query.indices.any { bytes[it] != query[it] } || !isOnLink(source)) return null
        return "MTR1".encodeToByteArray() + bytes.copyOfRange(4, size) + room
    }

    private fun isOnLink(source: InetAddress): Boolean {
        if (source !is Inet4Address || source.isAnyLocalAddress || source.isMulticastAddress) return false
        val address = source.ipv4Bits()
        if (network != null) {
            return connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().any { link ->
                matches(address, link.address, link.prefixLength)
            }
        }
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList().any { network ->
                network.isUp && network.interfaceAddresses.any { link ->
                    matches(address, link.address, link.networkPrefixLength.toInt())
                }
            }
        }.getOrDefault(false)
    }

    private fun matches(address: Int, local: InetAddress, prefix: Int) =
        local is Inet4Address && prefix in 1..32 && (address xor local.ipv4Bits()) ushr (32 - prefix) == 0

    private fun Inet4Address.ipv4Bits() = address.fold(0) { value, octet ->
        (value shl 8) or (octet.toInt() and 255)
    }
}
