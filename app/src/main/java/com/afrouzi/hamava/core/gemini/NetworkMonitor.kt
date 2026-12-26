/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log

/** Tells the session when the default network, including a VPN, appears or changes. */
interface NetworkMonitor {
    val isOnline: Boolean
    fun start(onNetworkChanged: () -> Unit)
    fun stop()
}

class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var current: Network? = manager?.activeNetwork

    override val isOnline: Boolean get() = manager?.activeNetwork != null

    override fun start(onNetworkChanged: () -> Unit) {
        if (callback != null) return
        val newCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (network == current) return
                current = network
                onNetworkChanged()
            }

            override fun onLost(network: Network) {
                if (network == current) current = null
            }
        }
        try {
            manager?.registerDefaultNetworkCallback(newCallback)
            callback = newCallback
        } catch (e: RuntimeException) {
            Log.w("HamAva", "Network changes will not be observed: ${e.message}")
        }
    }

    override fun stop() {
        callback?.let { runCatching { manager?.unregisterNetworkCallback(it) } }
        callback = null
    }
}
