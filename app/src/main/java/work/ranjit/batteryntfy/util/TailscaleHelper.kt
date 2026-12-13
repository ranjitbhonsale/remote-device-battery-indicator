package work.ranjit.batteryntfy.util

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface

data class TailscaleStatus(
    val isVpnActive: Boolean,
    val localTailscaleIp: String?,
    val isTailscaleInstalled: Boolean
)

object TailscaleHelper {

    /**
     * Inspects active network interfaces and ConnectivityManager to determine
     * if Tailscale VPN is active and what local 100.64.0.0/10 IP is assigned.
     */
    fun getTailscaleStatus(context: Context): TailscaleStatus {
        val isVpnActive = isVpnTransportActive(context)
        val localIp = findLocalTailscaleIp()
        val isInstalled = try {
            context.packageManager.getLaunchIntentForPackage(TAILSCALE_PACKAGE) != null
        } catch (e: Exception) {
            false
        }
        return TailscaleStatus(
            isVpnActive = isVpnActive || localIp != null,
            localTailscaleIp = localIp,
            isTailscaleInstalled = isInstalled
        )
    }

    private fun isVpnTransportActive(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeCaps = cm.getNetworkCapabilities(cm.activeNetwork)
                if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
                    return true
                }
                @Suppress("DEPRECATION")
                cm.allNetworks.any { network ->
                    cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun findLocalTailscaleIp(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallbackIp: String? = null
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        val host = addr.hostAddress ?: continue
                        if (isTailscaleIp(host)) {
                            val name = nif.name.lowercase()
                            if (name.contains("tun") || name.contains("tailscale")) {
                                return host
                            }
                            if (fallbackIp == null) {
                                fallbackIp = host
                            }
                        }
                    }
                }
            }
            fallbackIp
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Checks if the given host string is an IPv4 address in Tailscale's CGNAT range (100.64.0.0/10).
     */
    fun isTailscaleIp(host: String): Boolean {
        val parts = host.trim().split(".")
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return octets[0] == 100 && octets[1] in 64..127
    }

    fun isTailscaleMagicDns(host: String): Boolean {
        val clean = host.trim().lowercase()
        return clean.endsWith(".ts.net") && clean.length > 7
    }

    /**
     * Extracts a clean host/IP from user input (stripping accidental schemes, paths, or ports).
     */
    fun sanitizeHost(raw: String): String {
        var clean = raw.trim()
        clean = clean.removePrefix("http://").removePrefix("https://")
        clean = clean.substringBefore("/")
        // Strip port if pasted as host:port
        if (clean.count { it == ':' } == 1) {
            clean = clean.substringBefore(":")
        }
        return clean.trim()
    }

    /**
     * Extracts port if user pasted a full URL or host:port into the host field.
     */
    fun extractPortIfPresent(raw: String): String? {
        val noScheme = raw.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
        if (noScheme.count { it == ':' } == 1) {
            val portPart = noScheme.substringAfter(":").trim()
            val portNum = portPart.toIntOrNull()
            if (portNum != null && portNum in 1..65535) {
                return portPart
            }
        }
        return null
    }

    fun buildTailscaleServerUrl(ipOrHost: String, port: String, useHttps: Boolean): String {
        val cleanHost = sanitizeHost(ipOrHost)
        if (cleanHost.isBlank()) return ""
        val scheme = if (useHttps) "https" else "http"
        val cleanPort = port.trim().filter { it.isDigit() }
        val portNum = cleanPort.toIntOrNull()
        return if (portNum != null && portNum in 1..65535) {
            "$scheme://$cleanHost:$portNum"
        } else {
            "$scheme://$cleanHost"
        }
    }

    fun openTailscaleApp(context: Context) {
        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(TAILSCALE_PACKAGE)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try {
            val storeIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$TAILSCALE_PACKAGE")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(storeIntent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private const val TAILSCALE_PACKAGE = "com.tailscale.ipn"
}
