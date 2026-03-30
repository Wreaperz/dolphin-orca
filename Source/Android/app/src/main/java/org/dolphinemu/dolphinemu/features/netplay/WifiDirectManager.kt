// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import org.dolphinemu.dolphinemu.utils.Log

/**
 * Manages Wi-Fi Direct (P2P) connections for local NetPlay sessions.
 * Host creates a group; joiners discover and connect to it.
 */
class WifiDirectManager(private val context: Context) {

    interface Listener {
        fun onGroupCreated(ownerAddress: String)
        fun onGroupCreationFailed(reason: Int)
        fun onPeersDiscovered(peers: List<WifiP2pDevice>)
        fun onConnectedToGroup(groupOwnerAddress: String)
        fun onConnectionFailed(reason: Int)
        fun onDisconnected()
    }

    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    var listener: Listener? = null
    private var isGroupOwner = false

    fun initialize(): Boolean {
        manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (manager == null) {
            Log.warning("[WifiDirect] WifiP2pManager not available")
            return false
        }
        channel = manager!!.initialize(context, context.mainLooper, null)
        if (channel == null) {
            Log.warning("[WifiDirect] Failed to initialize channel")
            return false
        }

        val intentFilter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }

        receiver = WifiDirectReceiver()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, intentFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, intentFilter)
        }

        Log.info("[WifiDirect] Initialized successfully")
        return true
    }

    fun isAvailable(): Boolean = manager != null && channel != null

    @SuppressLint("MissingPermission")
    fun createGroup() {
        isGroupOwner = true
        manager?.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.info("[WifiDirect] Group created successfully")
                // The actual group owner address comes via CONNECTION_CHANGED broadcast
            }
            override fun onFailure(reason: Int) {
                Log.warning("[WifiDirect] Failed to create group: $reason")
                listener?.onGroupCreationFailed(reason)
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers() {
        isGroupOwner = false
        manager?.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.info("[WifiDirect] Peer discovery started")
            }
            override fun onFailure(reason: Int) {
                Log.warning("[WifiDirect] Peer discovery failed: $reason")
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(device: WifiP2pDevice) {
        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
        }
        manager?.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.info("[WifiDirect] Connection initiated to ${device.deviceName}")
            }
            override fun onFailure(reason: Int) {
                Log.warning("[WifiDirect] Connection failed: $reason")
                listener?.onConnectionFailed(reason)
            }
        })
    }

    fun disconnect() {
        if (isGroupOwner) {
            manager?.removeGroup(channel, null)
        } else {
            manager?.cancelConnect(channel, null)
        }
    }

    fun cleanup() {
        try {
            receiver?.let { context.unregisterReceiver(it) }
        } catch (_: IllegalArgumentException) {
            // Already unregistered
        }
        receiver = null
        disconnect()
        channel = null
        manager = null
    }

    private inner class WifiDirectReceiver : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (state != WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        Log.warning("[WifiDirect] Wi-Fi Direct is disabled")
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    manager?.requestPeers(channel) { peerList ->
                        val peers = peerList.deviceList.toList()
                        Log.info("[WifiDirect] Found ${peers.size} peers")
                        listener?.onPeersDiscovered(peers)
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    manager?.requestConnectionInfo(channel) { info ->
                        if (info?.groupFormed == true) {
                            val ownerAddress = info.groupOwnerAddress?.hostAddress ?: "192.168.49.1"
                            Log.info("[WifiDirect] Group formed. Owner: $ownerAddress, isOwner: ${info.isGroupOwner}")
                            if (info.isGroupOwner) {
                                listener?.onGroupCreated(ownerAddress)
                            } else {
                                listener?.onConnectedToGroup(ownerAddress)
                            }
                        } else {
                            listener?.onDisconnected()
                        }
                    }
                }
            }
        }
    }
}
