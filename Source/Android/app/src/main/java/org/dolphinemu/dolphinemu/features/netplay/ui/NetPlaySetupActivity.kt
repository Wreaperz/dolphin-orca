// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.databinding.ActivityNetplaySetupBinding
import org.dolphinemu.dolphinemu.features.netplay.ConnectionState
import org.dolphinemu.dolphinemu.features.netplay.NativeNetPlay
import org.dolphinemu.dolphinemu.utils.ThemeHelper

class NetPlaySetupActivity : AppCompatActivity() {
    private lateinit var binding: ActivityNetplaySetupBinding
    private val viewModel: NetPlayViewModel by viewModels()

    // Game data passed via intent when hosting
    private var gamePath: String? = null
    private var gameId: String? = null
    private var gameName: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.setTheme(this)
        super.onCreate(savedInstanceState)

        binding = ActivityNetplaySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        gamePath = intent.getStringExtra(ARG_GAME_PATH)
        gameId = intent.getStringExtra(ARG_GAME_ID)
        gameName = intent.getStringExtra(ARG_GAME_NAME)

        // Initialize JNI callbacks and game file cache
        NativeNetPlay.initCallbacks()
        NativeNetPlay.initGameFileCache()

        viewModel.register()

        setupToolbar()
        setupTabs()
        setupJoinSection()
        setupHostSection()
        setupTraversalToggle()
        loadSavedSettings()
        observeState()
    }

    override fun onDestroy() {
        super.onDestroy()
        viewModel.unregister()
    }

    private fun setupToolbar() {
        binding.toolbar.setNavigationOnClickListener { finish() }
    }

    private fun setupTabs() {
        // If launched with a game path, default to Host tab
        if (gamePath != null) {
            binding.tabLayout.getTabAt(1)?.select()
            showHostSection()
        }

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                when (tab.position) {
                    0 -> showJoinSection()
                    1 -> showHostSection()
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
    }

    private fun showJoinSection() {
        binding.joinSection.visibility = View.VISIBLE
        binding.hostSection.visibility = View.GONE
    }

    private fun showHostSection() {
        binding.joinSection.visibility = View.GONE
        binding.hostSection.visibility = View.VISIBLE
    }

    private fun setupTraversalToggle() {
        binding.switchTraversal.setOnCheckedChangeListener { _, isChecked ->
            updateConnectionTypeUI(isChecked)
        }
    }

    private fun updateConnectionTypeUI(useTraversal: Boolean) {
        if (binding.tabLayout.selectedTabPosition == 0) {
            // Join tab
            binding.addressLayout.hint = if (useTraversal) {
                getString(R.string.netplay_host_code)
            } else {
                getString(R.string.netplay_ip_address)
            }
            binding.connectPortLayout.visibility = if (useTraversal) View.GONE else View.VISIBLE
        }
    }

    private fun setupJoinSection() {
        binding.buttonJoin.setOnClickListener {
            val nickname = binding.editNickname.text.toString().trim()
            if (nickname.isEmpty()) {
                binding.nicknameLayout.error = getString(R.string.netplay_nickname_required)
                return@setOnClickListener
            }
            binding.nicknameLayout.error = null

            val address = binding.editAddress.text.toString().trim()
            if (address.isEmpty()) {
                binding.addressLayout.error = getString(R.string.netplay_address_required)
                return@setOnClickListener
            }
            binding.addressLayout.error = null

            val useTraversal = binding.switchTraversal.isChecked
            val port = if (useTraversal) {
                NativeNetPlay.getTraversalPort()
            } else {
                binding.editConnectPort.text.toString().toIntOrNull() ?: 2626
            }

            setConnecting(true)

            Thread {
                val success = NativeNetPlay.joinGame(address, port, nickname, useTraversal)
                runOnUiThread {
                    if (!success) {
                        setConnecting(false)
                        Toast.makeText(this, R.string.netplay_join_failed, Toast.LENGTH_LONG).show()
                    }
                    // If successful, onConnectionEstablished callback will fire
                }
            }.start()
        }
    }

    private fun setupHostSection() {
        // Show selected game
        binding.editGamePath.setText(gameName ?: gamePath ?: "")
        binding.editGamePath.setOnClickListener {
            // Could launch a game picker - for now just show a toast
            Toast.makeText(this, R.string.netplay_select_game_hint, Toast.LENGTH_SHORT).show()
        }

        binding.buttonHost.setOnClickListener {
            val nickname = binding.editNickname.text.toString().trim()
            if (nickname.isEmpty()) {
                binding.nicknameLayout.error = getString(R.string.netplay_nickname_required)
                return@setOnClickListener
            }
            binding.nicknameLayout.error = null

            val currentGamePath = gamePath
            if (currentGamePath.isNullOrEmpty()) {
                Toast.makeText(this, R.string.netplay_no_game_selected, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            val useTraversal = binding.switchTraversal.isChecked
            val port = binding.editHostPort.text.toString().toIntOrNull() ?: 2626
            val useUpnp = binding.switchUpnp.isChecked

            setConnecting(true)

            Thread {
                val success = NativeNetPlay.hostGame(
                    currentGamePath,
                    gameId ?: "",
                    nickname,
                    port,
                    useTraversal,
                    useUpnp
                )
                runOnUiThread {
                    if (!success) {
                        setConnecting(false)
                        Toast.makeText(this, R.string.netplay_host_failed, Toast.LENGTH_LONG).show()
                    }
                    // If successful, onConnectionEstablished callback will fire
                }
            }.start()
        }
    }

    private fun loadSavedSettings() {
        binding.editNickname.setText(NativeNetPlay.getSavedNickname())
        binding.switchTraversal.isChecked = NativeNetPlay.getSavedUseTraversal()
        binding.editAddress.setText(
            if (binding.switchTraversal.isChecked) NativeNetPlay.getSavedHostCode()
            else NativeNetPlay.getSavedAddress()
        )
        binding.editConnectPort.setText(NativeNetPlay.getSavedConnectPort().toString())
        binding.editHostPort.setText(NativeNetPlay.getSavedPort().toString())
        updateConnectionTypeUI(binding.switchTraversal.isChecked)
    }

    private fun setConnecting(connecting: Boolean) {
        binding.progressConnecting.visibility = if (connecting) View.VISIBLE else View.GONE
        binding.buttonJoin.isEnabled = !connecting
        binding.buttonHost.isEnabled = !connecting
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.connectionState.collect { state ->
                    when (state) {
                        ConnectionState.CONNECTED -> {
                            setConnecting(false)
                            // Navigate to lobby with game info
                            val port = binding.editHostPort.text.toString().toIntOrNull() ?: 2626
                            val intent = NetPlayLobbyActivity.newIntent(
                                this@NetPlaySetupActivity,
                                gameName = gameName ?: gamePath ?: "",
                                port = port
                            )
                            startActivity(intent)
                            finish()
                        }
                        ConnectionState.ERROR -> {
                            setConnecting(false)
                        }
                        else -> {}
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.errorMessage.collect { error ->
                    if (error != null) {
                        Toast.makeText(this@NetPlaySetupActivity, error, Toast.LENGTH_LONG).show()
                        viewModel.clearError()
                    }
                }
            }
        }
    }

    companion object {
        private const val ARG_GAME_PATH = "game_path"
        private const val ARG_GAME_ID = "game_id"
        private const val ARG_GAME_NAME = "game_name"

        @JvmStatic
        fun newIntent(context: Context): Intent {
            return Intent(context, NetPlaySetupActivity::class.java)
        }

        @JvmStatic
        fun newIntentForHost(
            context: Context,
            gamePath: String,
            gameId: String,
            gameName: String
        ): Intent {
            return Intent(context, NetPlaySetupActivity::class.java).apply {
                putExtra(ARG_GAME_PATH, gamePath)
                putExtra(ARG_GAME_ID, gameId)
                putExtra(ARG_GAME_NAME, gameName)
            }
        }
    }
}
