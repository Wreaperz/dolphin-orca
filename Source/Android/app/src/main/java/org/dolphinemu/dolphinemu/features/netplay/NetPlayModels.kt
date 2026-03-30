// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay

/**
 * Represents a player in a NetPlay session.
 */
data class NetPlayPlayer(
    val name: String,
    val pid: Int,
    val ping: Int
)

/**
 * Network mode for a NetPlay session.
 */
enum class NetworkMode(val configValue: String) {
    FAIR_INPUT_DELAY("fixeddelay"),
    HOST_INPUT_AUTHORITY("hostinputauthority"),
    GOLF("golf");

    companion object {
        fun fromConfigValue(value: String): NetworkMode {
            return entries.find { it.configValue == value } ?: FAIR_INPUT_DELAY
        }
    }
}

/**
 * Chat message in a NetPlay session.
 */
data class ChatMessage(
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Traversal connection states, mirroring Common::TraversalClient::State.
 */
enum class TraversalState(val nativeValue: Int) {
    CONNECTING(0),
    CONNECTED(1),
    FAILURE(2);

    companion object {
        fun fromNative(value: Int): TraversalState {
            return entries.find { it.nativeValue == value } ?: FAILURE
        }
    }
}

/**
 * Connection mode for NetPlay: how the host and client find each other.
 */
enum class ConnectionMode(val index: Int) {
    DIRECT(0),
    TRAVERSAL(1),
    LOCAL(2);

    companion object {
        fun fromIndex(i: Int) = entries.getOrElse(i) { DIRECT }
    }
}

/**
 * Connection state for the NetPlay session lifecycle.
 */
enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    IN_GAME,
    ERROR
}
