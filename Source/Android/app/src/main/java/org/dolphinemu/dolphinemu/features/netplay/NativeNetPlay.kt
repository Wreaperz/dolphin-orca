// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay

import android.os.Handler
import android.os.Looper
import androidx.annotation.Keep

/**
 * JNI bridge for Dolphin NetPlay functionality.
 * Native methods call into C++ (NetPlayAndroid.cpp).
 * @Keep-annotated static methods are callbacks invoked from C++ network threads.
 */
object NativeNetPlay {
    private val mainHandler = Handler(Looper.getMainLooper())

    // Listener for NetPlay events - set by the ViewModel
    var listener: NetPlayListener? = null

    // --- Native methods (Kotlin -> C++) ---

    @JvmStatic
    external fun initCallbacks()

    @JvmStatic
    external fun hostGame(
        gamePath: String,
        gameId: String,
        playerName: String,
        port: Int,
        useTraversal: Boolean,
        useUpnp: Boolean
    ): Boolean

    @JvmStatic
    external fun joinGame(
        address: String,
        port: Int,
        playerName: String,
        useTraversal: Boolean
    ): Boolean

    @JvmStatic
    external fun disconnect()

    @JvmStatic
    external fun sendChatMessage(message: String)

    @JvmStatic
    external fun requestStartGame(): Boolean

    @JvmStatic
    external fun requestStopGame()

    @JvmStatic
    external fun startGame(gamePath: String): Boolean

    @JvmStatic
    external fun setPadBufferSize(size: Int)

    @JvmStatic
    external fun setHostInputAuthority(enabled: Boolean)

    @JvmStatic
    external fun kickPlayer(pid: Int)

    @JvmStatic
    external fun setPadMapping(gcMapping: IntArray?, wiiMapping: IntArray?)

    /**
     * Returns player data as a flat String array: [name, pid, ping, name, pid, ping, ...]
     */
    @JvmStatic
    external fun getPlayers(): Array<String>?

    @JvmStatic
    external fun getHostCode(): String

    @JvmStatic
    external fun isConnected(): Boolean

    @JvmStatic
    external fun isHosting(): Boolean

    @JvmStatic
    external fun getPadMapping(): IntArray?

    @JvmStatic
    external fun getWiimoteMapping(): IntArray?

    @JvmStatic
    external fun sendPowerButton()

    @JvmStatic
    external fun requestGolfControl()

    @JvmStatic
    external fun getBootGamePath(): String

    @JvmStatic
    external fun initGameFileCache()

    @JvmStatic
    external fun doAllPlayersHaveGame(): Boolean

    @JvmStatic
    external fun getTraversalServer(): String

    @JvmStatic
    external fun getTraversalPort(): Int

    @JvmStatic
    external fun getSavedNickname(): String

    @JvmStatic
    external fun getSavedPort(): Int

    @JvmStatic
    external fun getSavedHostCode(): String

    @JvmStatic
    external fun getSavedAddress(): String

    @JvmStatic
    external fun getSavedConnectPort(): Int

    @JvmStatic
    external fun getSavedUseTraversal(): Boolean

    @JvmStatic
    external fun getNetPlayVersion(): String

    // --- Callbacks from C++ (network threads -> Kotlin) ---

    @JvmStatic
    @Keep
    fun onConnectionEstablished() {
        mainHandler.post { listener?.onConnectionEstablished() }
    }

    @JvmStatic
    @Keep
    fun onConnectionFailed(message: String) {
        mainHandler.post { listener?.onConnectionFailed(message) }
    }

    @JvmStatic
    @Keep
    fun onConnectionLost() {
        mainHandler.post { listener?.onConnectionLost() }
    }

    @JvmStatic
    @Keep
    fun onPlayerConnect(player: String) {
        mainHandler.post { listener?.onPlayerConnect(player) }
    }

    @JvmStatic
    @Keep
    fun onPlayerDisconnect(player: String) {
        mainHandler.post { listener?.onPlayerDisconnect(player) }
    }

    @JvmStatic
    @Keep
    fun onChatMessage(message: String) {
        mainHandler.post { listener?.onChatMessage(message) }
    }

    @JvmStatic
    @Keep
    fun onGameChanged(gameName: String, gameId: String) {
        mainHandler.post { listener?.onGameChanged(gameName, gameId) }
    }

    @JvmStatic
    @Keep
    fun onGameStart() {
        mainHandler.post { listener?.onGameStart() }
    }

    @JvmStatic
    @Keep
    fun onGameStop() {
        mainHandler.post { listener?.onGameStop() }
    }

    @JvmStatic
    @Keep
    fun onPadBufferChanged(buffer: Int) {
        mainHandler.post { listener?.onPadBufferChanged(buffer) }
    }

    @JvmStatic
    @Keep
    fun onHostInputAuthorityChanged(enabled: Boolean) {
        mainHandler.post { listener?.onHostInputAuthorityChanged(enabled) }
    }

    @JvmStatic
    @Keep
    fun onDesync(frame: Int, player: String) {
        mainHandler.post { listener?.onDesync(frame, player) }
    }

    @JvmStatic
    @Keep
    fun onTraversalStateChanged(state: Int) {
        mainHandler.post { listener?.onTraversalStateChanged(state) }
    }

    @JvmStatic
    @Keep
    fun onTraversalError(error: Int) {
        mainHandler.post { listener?.onTraversalError(error) }
    }

    @JvmStatic
    @Keep
    fun onGameStartAborted() {
        mainHandler.post { listener?.onGameStartAborted() }
    }

    @JvmStatic
    @Keep
    fun onGolferChanged(isGolfer: Boolean, golferName: String) {
        mainHandler.post { listener?.onGolferChanged(isGolfer, golferName) }
    }

    @JvmStatic
    @Keep
    fun onUpdate() {
        mainHandler.post { listener?.onUpdate() }
    }

    @JvmStatic
    @Keep
    fun onBootGame(gamePath: String) {
        mainHandler.post { listener?.onBootGame(gamePath) }
    }

    @JvmStatic
    @Keep
    fun onStopGame() {
        mainHandler.post { listener?.onStopGame() }
    }

    @JvmStatic
    @Keep
    fun onIndexAdded(success: Boolean, error: String) {
        mainHandler.post { listener?.onIndexAdded(success, error) }
    }

    @JvmStatic
    @Keep
    fun onIndexRefreshFailed(error: String) {
        mainHandler.post { listener?.onIndexRefreshFailed(error) }
    }

    @JvmStatic
    @Keep
    fun onShowChunkedProgress(title: String, dataSize: Long) {
        mainHandler.post { listener?.onShowChunkedProgress(title, dataSize) }
    }

    @JvmStatic
    @Keep
    fun onHideChunkedProgress() {
        mainHandler.post { listener?.onHideChunkedProgress() }
    }

    @JvmStatic
    @Keep
    fun onSetChunkedProgress(pid: Int, progress: Long) {
        mainHandler.post { listener?.onSetChunkedProgress(pid, progress) }
    }

    @JvmStatic
    @Keep
    fun onShowGameDigestDialog(title: String) {
        mainHandler.post { listener?.onShowGameDigestDialog(title) }
    }

    @JvmStatic
    @Keep
    fun onSetGameDigestProgress(pid: Int, progress: Int) {
        mainHandler.post { listener?.onSetGameDigestProgress(pid, progress) }
    }

    @JvmStatic
    @Keep
    fun onSetGameDigestResult(pid: Int, result: String) {
        mainHandler.post { listener?.onSetGameDigestResult(pid, result) }
    }

    @JvmStatic
    @Keep
    fun onAbortGameDigest() {
        mainHandler.post { listener?.onAbortGameDigest() }
    }

    @JvmStatic
    @Keep
    fun onPowerButton() {
        mainHandler.post { listener?.onPowerButton() }
    }
}

/**
 * Interface for receiving NetPlay events on the main thread.
 */
interface NetPlayListener {
    fun onConnectionEstablished() {}
    fun onConnectionFailed(message: String) {}
    fun onConnectionLost() {}
    fun onPlayerConnect(player: String) {}
    fun onPlayerDisconnect(player: String) {}
    fun onChatMessage(message: String) {}
    fun onGameChanged(gameName: String, gameId: String) {}
    fun onGameStart() {}
    fun onGameStop() {}
    fun onPadBufferChanged(buffer: Int) {}
    fun onHostInputAuthorityChanged(enabled: Boolean) {}
    fun onDesync(frame: Int, player: String) {}
    fun onTraversalStateChanged(state: Int) {}
    fun onTraversalError(error: Int) {}
    fun onGameStartAborted() {}
    fun onGolferChanged(isGolfer: Boolean, golferName: String) {}
    fun onUpdate() {}
    fun onBootGame(gamePath: String) {}
    fun onStopGame() {}
    fun onIndexAdded(success: Boolean, error: String) {}
    fun onIndexRefreshFailed(error: String) {}
    fun onShowChunkedProgress(title: String, dataSize: Long) {}
    fun onHideChunkedProgress() {}
    fun onSetChunkedProgress(pid: Int, progress: Long) {}
    fun onShowGameDigestDialog(title: String) {}
    fun onSetGameDigestProgress(pid: Int, progress: Int) {}
    fun onSetGameDigestResult(pid: Int, result: String) {}
    fun onAbortGameDigest() {}
    fun onPowerButton() {}
}
