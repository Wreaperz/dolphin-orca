// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import kotlinx.coroutines.launch
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.activities.EmulationActivity
import org.dolphinemu.dolphinemu.databinding.ActivityNetplayLobbyBinding
import org.dolphinemu.dolphinemu.features.netplay.ChatMessage
import org.dolphinemu.dolphinemu.features.netplay.ConnectionMode
import org.dolphinemu.dolphinemu.features.netplay.ConnectionState
import org.dolphinemu.dolphinemu.features.netplay.NativeNetPlay
import org.dolphinemu.dolphinemu.features.netplay.NetPlayPlayer
import org.dolphinemu.dolphinemu.utils.ThemeHelper

class NetPlayLobbyActivity : AppCompatActivity() {
    private lateinit var binding: ActivityNetplayLobbyBinding
    private val viewModel: NetPlayViewModel by viewModels()

    private val playerAdapter = PlayerAdapter()
    private val chatAdapter = ChatAdapter()
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.setTheme(this)
        super.onCreate(savedInstanceState)

        binding = ActivityNetplayLobbyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel.register()
        acquireWifiLock()

        setupToolbar()
        setupRecyclerViews()
        setupChat()
        setupHostControls()
        setupConnectionInfo()
        setupBufferSlider()
        observeState()

        // Initial refresh
        viewModel.refreshPlayers()
        viewModel.refreshHostCode()

        // Set game name from intent extras (passed from setup activity)
        val gameName = intent.getStringExtra(EXTRA_GAME_NAME) ?: ""
        viewModel.setCurrentGame(gameName)
    }

    override fun onDestroy() {
        releaseWifiLock()
        super.onDestroy()
        viewModel.unregister()
    }

    private fun acquireWifiLock() {
        try {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return
            wifiLock = wifiManager.createWifiLock(
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                "DolphinNetPlay"
            ).apply { acquire() }
        } catch (_: Exception) {
            // WiFi may be off (hotspot mode) — lock is optional, not critical
            wifiLock = null
        }
    }

    private fun releaseWifiLock() {
        try {
            wifiLock?.let {
                if (it.isHeld) it.release()
            }
        } catch (_: Exception) {}
        wifiLock = null
    }

    override fun onBackPressed() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.netplay_disconnect_title)
            .setMessage(R.string.netplay_disconnect_message)
            .setPositiveButton(R.string.netplay_disconnect) { _, _ ->
                viewModel.disconnect()
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setupToolbar() {
        binding.toolbar.setNavigationOnClickListener { onBackPressed() }
    }

    private fun setupRecyclerViews() {
        binding.recyclerPlayers.apply {
            layoutManager = LinearLayoutManager(this@NetPlayLobbyActivity)
            adapter = playerAdapter
        }

        binding.recyclerChat.apply {
            layoutManager = LinearLayoutManager(this@NetPlayLobbyActivity).apply {
                stackFromEnd = true
            }
            adapter = chatAdapter
        }
    }

    private fun setupChat() {
        binding.editChat.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEND ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                sendChat()
                true
            } else {
                false
            }
        }

        binding.buttonSend.setOnClickListener { sendChat() }
    }

    private fun sendChat() {
        val message = binding.editChat.text.toString().trim()
        if (message.isNotEmpty()) {
            viewModel.sendChat(message)
            binding.editChat.text?.clear()
        }
    }

    private fun setupHostControls() {
        val isHost = NativeNetPlay.isHosting()
        binding.layoutHostActions.visibility = if (isHost) View.VISIBLE else View.GONE

        val connectionMode = ConnectionMode.fromIndex(
            intent.getIntExtra(EXTRA_CONNECTION_MODE, 0)
        )
        binding.cardHostCode.visibility =
            if (isHost && connectionMode == ConnectionMode.TRAVERSAL) View.VISIBLE else View.GONE

        playerAdapter.showKickButton = isHost

        binding.buttonStartGame.setOnClickListener {
            viewModel.startGame()
        }

        binding.buttonStopGame.setOnClickListener {
            viewModel.stopGame()
        }

        binding.buttonCopyCode.setOnClickListener {
            val code = binding.textHostCode.text.toString()
            if (code.isNotEmpty()) {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("NetPlay Host Code", code))
                Toast.makeText(this, R.string.netplay_code_copied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setupConnectionInfo() {
        val isHost = NativeNetPlay.isHosting()
        val connectionMode = ConnectionMode.fromIndex(
            intent.getIntExtra(EXTRA_CONNECTION_MODE, 0)
        )

        if (isHost && connectionMode == ConnectionMode.DIRECT) {
            // Direct connect: show port so the other player knows what to connect to
            binding.layoutDirectInfo.visibility = View.VISIBLE
            val port = intent.getIntExtra(EXTRA_PORT, 2626)
            binding.textPort.text = port.toString()
        } else {
            binding.layoutDirectInfo.visibility = View.GONE
        }
    }

    private fun setupBufferSlider() {
        binding.sliderBuffer.addOnChangeListener(Slider.OnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val size = value.toInt()
                binding.textBufferValue.text = size.toString()
                viewModel.adjustPadBuffer(size)
            }
        })
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.players.collect { players ->
                    playerAdapter.submitList(players)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.chatMessages.collect { messages ->
                    chatAdapter.submitList(messages)
                    if (messages.isNotEmpty()) {
                        binding.recyclerChat.scrollToPosition(messages.size - 1)
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.hostCode.collect { code ->
                    binding.textHostCode.text = code
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.currentGame.collect { game ->
                    binding.textGameName.text = game
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.padBufferSize.collect { size ->
                    binding.sliderBuffer.value = size.toFloat().coerceIn(0f, 200f)
                    binding.textBufferValue.text = size.toString()
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.connectionState.collect { state ->
                    when (state) {
                        ConnectionState.IN_GAME -> {
                            binding.buttonStartGame.visibility = View.GONE
                            binding.buttonStopGame.visibility = View.VISIBLE
                        }
                        ConnectionState.CONNECTED -> {
                            binding.buttonStartGame.visibility = View.VISIBLE
                            binding.buttonStopGame.visibility = View.GONE
                        }
                        ConnectionState.DISCONNECTED, ConnectionState.ERROR -> {
                            Toast.makeText(
                                this@NetPlayLobbyActivity,
                                R.string.netplay_disconnected,
                                Toast.LENGTH_LONG
                            ).show()
                            finish()
                        }
                        else -> {}
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.bootGamePath.collect { gamePath ->
                    if (gamePath != null) {
                        viewModel.clearBootPath()
                        launchEmulation(gamePath)
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.errorMessage.collect { error ->
                    if (error != null) {
                        Toast.makeText(this@NetPlayLobbyActivity, error, Toast.LENGTH_LONG).show()
                        viewModel.clearError()
                    }
                }
            }
        }
    }

    private fun launchEmulation(gamePath: String) {
        // Start the emulation activity with the netplay game
        EmulationActivity.launch(this, gamePath, false)
    }

    // --- RecyclerView Adapters ---

    inner class PlayerAdapter : RecyclerView.Adapter<PlayerAdapter.ViewHolder>() {
        private var players = listOf<NetPlayPlayer>()
        var showKickButton = false

        fun submitList(newPlayers: List<NetPlayPlayer>) {
            players = newPlayers
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.list_item_netplay_player, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val player = players[position]
            holder.nameText.text = player.name
            holder.pingText.text = if (player.ping > 0) "${player.ping}ms" else ""
            holder.kickButton.visibility =
                if (showKickButton && !player.isHost()) View.VISIBLE else View.GONE
            holder.kickButton.setOnClickListener {
                viewModel.kickPlayer(player.pid)
            }
        }

        override fun getItemCount() = players.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val nameText: TextView = view.findViewById(R.id.text_player_name)
            val pingText: TextView = view.findViewById(R.id.text_player_ping)
            val kickButton: View = view.findViewById(R.id.button_kick)
        }

        private fun NetPlayPlayer.isHost() = pid == 1
    }

    inner class ChatAdapter : RecyclerView.Adapter<ChatAdapter.ViewHolder>() {
        private var messages = listOf<ChatMessage>()

        fun submitList(newMessages: List<ChatMessage>) {
            messages = newMessages
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.list_item_netplay_chat, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.messageText.text = messages[position].message
        }

        override fun getItemCount() = messages.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val messageText: TextView = view.findViewById(R.id.text_chat_message)
        }
    }

    companion object {
        const val EXTRA_GAME_NAME = "game_name"
        const val EXTRA_PORT = "port"
        const val EXTRA_CONNECTION_MODE = "connection_mode"

        fun newIntent(
            context: Context,
            gameName: String = "",
            port: Int = 2626,
            connectionMode: Int = 0
        ): Intent {
            return Intent(context, NetPlayLobbyActivity::class.java).apply {
                putExtra(EXTRA_GAME_NAME, gameName)
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_CONNECTION_MODE, connectionMode)
            }
        }
    }
}
