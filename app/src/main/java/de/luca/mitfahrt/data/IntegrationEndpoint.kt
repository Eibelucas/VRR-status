package de.luca.mitfahrt.data

import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/** User-managed destinations, independent of the transit providers. Validation never performs DNS. */
internal object IntegrationEndpoint {
    fun valid(raw: String): Boolean {
        if (raw.isBlank() || raw.length > 4096 || raw.any { it.isISOControl() || it.isWhitespace() }) return false
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        if (host.isBlank() || uri.userInfo != null || uri.fragment != null ||
            uri.port != -1 && uri.port !in 1..65535 || uri.rawAuthority.endsWith(':')) return false
        if (listOf("vrr.de", "vrs.de", "vrsinfo.de").any { host == it || host.endsWith(".$it") }) return false
        return when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> localHost(host)
            else -> false
        }
    }

    fun localHost(host: String): Boolean {
        val name = host.lowercase().trimEnd('.').removeSurrounding("[", "]")
        if (name.isBlank()) return false
        if (':' in name) {
            if (name.any { it !in "0123456789abcdef:" }) return false
            val address = runCatching { InetAddress.getByName(name) }.getOrNull() as? Inet6Address ?: return false
            return address.isLoopbackAddress || (address.address.first().toInt() and 0xfe) == 0xfc
        }
        if (name == "localhost" || name.endsWith(".local")) return true
        val parts = name.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString() == it }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }
        return parts.size == 1 && name.first() in 'a'..'z' && name.all { it in 'a'..'z' || it.isDigit() || it == '-' }
    }
}
