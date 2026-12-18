package com.erneys.code

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Passive network state, not a probe; never logs SSIDs, IP addresses, URLs or credentials. */
internal fun networkDiagnostic(context: Context): String = runCatching {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = manager.activeNetwork ?: return@runCatching "active=false"
    val caps = manager.getNetworkCapabilities(network) ?: return@runCatching "active=true; capabilities=unknown"
    val transports = listOf(
        NetworkCapabilities.TRANSPORT_WIFI to "wifi",
        NetworkCapabilities.TRANSPORT_CELLULAR to "cellular",
        NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
        NetworkCapabilities.TRANSPORT_VPN to "vpn"
    ).filter { caps.hasTransport(it.first) }.joinToString(",") { it.second }
    "active=true; transport=$transports; internet=${caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)}; validated=${caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}; metered=${manager.isActiveNetworkMetered}"
}.getOrDefault("network_state_unavailable")
