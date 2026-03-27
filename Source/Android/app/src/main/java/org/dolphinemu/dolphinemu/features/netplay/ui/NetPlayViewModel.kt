// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay.ui

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.dolphinemu.dolphinemu.features.netplay.ChatMessage
import org.dolphinemu.dolphinemu.features.netplay.ConnectionState
import org.dolphinemu.dolphinemu.features.netplay.NativeNetPlay
import org.dolphinemu.dolphinemu.features.netplay.NetPlayListener
import org.dolphinemu.dolphinemu.features.netplay.NetPlayPlayer

/**
 * ViewModel mediating between the JNI NetPlay callbacks and the Android UI.
 * Observes NetPlayListener events and exposes them as StateFlows.
 */
class NetPlayViewModel : ViewModel(), NetPlayListener {

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _players = MutableStateFlow<List<NetPlayPlayer>>(emptyList())
    val players: StateFlow<List<NetPlayPlayer>> = _players.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private val _hostCode = MutableStateFlow("")
    val hostCode: StateFlow<String> = _hostCode.asStateFlow()

    private val _currentGame = MutableStateFlow("")
    val currentGame: StateFlow<String> = _currentGame.asStateFlow()

    private val _padBufferSize = MutableStateFlow(3)
    val padBufferSize: StateFlow<Int> = _padBufferSize.asStateFlow()

    private val _hostInputAuthority = MutableStateFlow(false)
    val hostInputAuthority: StateFlow<Boolean> = _hostInputAuthority.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _bootGamePath = MutableStateFlow<String?>(null)
    val bootGamePath: StateFlow<String?> = _bootGamePath.asStateFlow()

    private val _isGolfer = MutableStateFlow(false)
    val isGolfer: StateFlow<Boolean> = _isGolfer.asStateFlow()

    private val _golferName = MutableStateFlow("")
    val golferName: StateFlow<String> = _golferName.asStateFlow()

    private val _chunkedProgressTitle = MutableStateFlow<String?>(null)
    val chunkedProgressTitle: StateFlow<String?> = _chunkedProgressTitle.asStateFlow()

    val isHosting: Boolean
        get() = NativeNetPlay.isHosting()

    fun register() {
        NativeNetPlay.listener = this
        // Sync initial state from native side
        if (NativeNetPlay.isConnected()) {
            _connectionState.value = ConnectionState.CONNECTED
            refreshPlayers()
            refreshHostCode()
            // Sync game name - the server knows the current game
            val client = try { NativeNetPlay.getPlayers() } catch (_: Exception) { null }
            // Game name comes from the OnGameChanged callback or is already set on the server
        }
    }

    /**
     * Set the current game name directly (used when the lobby opens
     * and the game was already set during hosting).
     */
    fun setCurrentGame(gameName: String) {
        if (gameName.isNotEmpty()) {
            _currentGame.value = gameName
        }
    }

    fun unregister() {
        if (NativeNetPlay.listener === this)
            NativeNetPlay.listener = null
    }

    override fun onCleared() {
        super.onCleared()
        unregister()
    }

    fun refreshPlayers() {
        val rawPlayers = NativeNetPlay.getPlayers() ?: return
        val playerList = mutableListOf<NetPlayPlayer>()
        var i = 0
        while (i + 2 < rawPlayers.size) {
            playerList.add(
                NetPlayPlayer(
                    name = rawPlayers[i],
                    pid = rawPlayers[i + 1].toIntOrNull() ?: 0,
                    ping = rawPlayers[i + 2].toIntOrNull() ?: 0
                )
            )
            i += 3
        }
        _players.value = playerList
    }

    fun refreshHostCode() {
        _hostCode.value = NativeNetPlay.getHostCode()
    }

    fun sendChat(message: String) {
        if (message.isBlank()) return
        NativeNetPlay.sendChatMessage(message)
    }

    fun adjustPadBuffer(size: Int) {
        NativeNetPlay.setPadBufferSize(size)
    }

    fun startGame() {
        NativeNetPlay.requestStartGame()
    }

    fun stopGame() {
        NativeNetPlay.requestStopGame()
    }

    fun disconnect() {
        NativeNetPlay.disconnect()
        _connectionState.value = ConnectionState.DISCONNECTED
    }

    fun kickPlayer(pid: Int) {
        NativeNetPlay.kickPlayer(pid)
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun clearBootPath() {
        _bootGamePath.value = null
    }

    // --- NetPlayListener callbacks (called on main thread) ---

    override fun onConnectionEstablished() {
        _connectionState.value = ConnectionState.CONNECTED
        refreshPlayers()
        refreshHostCode()
    }

    override fun onConnectionFailed(message: String) {
        _connectionState.value = ConnectionState.ERROR
        _errorMessage.value = message
    }

    override fun onConnectionLost() {
        _connectionState.value = ConnectionState.ERROR
        _errorMessage.value = "Connection lost"
    }

    override fun onPlayerConnect(player: String) {
        _chatMessages.value = _chatMessages.value + ChatMessage("$player joined")
        refreshPlayers()
    }

    override fun onPlayerDisconnect(player: String) {
        _chatMessages.value = _chatMessages.value + ChatMessage("$player left")
        refreshPlayers()
    }

    override fun onChatMessage(message: String) {
        _chatMessages.value = _chatMessages.value + ChatMessage(message)
    }

    override fun onGameChanged(gameName: String, gameId: String) {
        _currentGame.value = gameName
    }

    override fun onGameStart() {
        _connectionState.value = ConnectionState.IN_GAME
        // The boot game path will be set by onBootGame
    }

    override fun onGameStop() {
        _connectionState.value = ConnectionState.CONNECTED
        _chatMessages.value = _chatMessages.value + ChatMessage("Game stopped")
    }

    override fun onPadBufferChanged(buffer: Int) {
        _padBufferSize.value = buffer
    }

    override fun onHostInputAuthorityChanged(enabled: Boolean) {
        _hostInputAuthority.value = enabled
    }

    override fun onDesync(frame: Int, player: String) {
        _chatMessages.value = _chatMessages.value +
            ChatMessage("Desync detected at frame $frame ($player)")
    }

    override fun onTraversalStateChanged(state: Int) {
        refreshHostCode()
    }

    override fun onTraversalError(error: Int) {
        _errorMessage.value = "Traversal error (code: $error)"
    }

    override fun onGameStartAborted() {
        _connectionState.value = ConnectionState.CONNECTED
        _chatMessages.value = _chatMessages.value + ChatMessage("Game start aborted")
    }

    override fun onGolferChanged(isGolfer: Boolean, golferName: String) {
        _isGolfer.value = isGolfer
        _golferName.value = golferName
        _chatMessages.value = _chatMessages.value +
            ChatMessage("$golferName is now the golfer")
    }

    override fun onUpdate() {
        refreshPlayers()
    }

    override fun onBootGame(gamePath: String) {
        _bootGamePath.value = gamePath
    }

    override fun onStopGame() {
        _connectionState.value = ConnectionState.CONNECTED
    }

    override fun onIndexAdded(success: Boolean, error: String) {
        if (!success) {
            _chatMessages.value = _chatMessages.value +
                ChatMessage("Failed to add to server browser: $error")
        }
    }

    override fun onIndexRefreshFailed(error: String) {
        _chatMessages.value = _chatMessages.value +
            ChatMessage("Server browser refresh failed: $error")
    }

    override fun onShowChunkedProgress(title: String, dataSize: Long) {
        _chunkedProgressTitle.value = title
    }

    override fun onHideChunkedProgress() {
        _chunkedProgressTitle.value = null
    }

    override fun onSetChunkedProgress(pid: Int, progress: Long) {
        // Progress updates handled by the chunked progress dialog observer
    }

    override fun onShowGameDigestDialog(title: String) {
        _chatMessages.value = _chatMessages.value + ChatMessage("Verifying game: $title")
    }

    override fun onSetGameDigestProgress(pid: Int, progress: Int) {
        // Progress updates - could be shown in a dialog
    }

    override fun onSetGameDigestResult(pid: Int, result: String) {
        _chatMessages.value = _chatMessages.value + ChatMessage("Digest: $result")
    }

    override fun onAbortGameDigest() {
        _chatMessages.value = _chatMessages.value + ChatMessage("Game digest aborted")
    }

    override fun onPowerButton() {
        // Power button event during game
    }
}
