// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pDevice
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.databinding.ActivityNetplaySetupBinding
import org.dolphinemu.dolphinemu.features.netplay.ConnectionMode
import org.dolphinemu.dolphinemu.features.netplay.ConnectionState
import org.dolphinemu.dolphinemu.features.netplay.NativeNetPlay
import org.dolphinemu.dolphinemu.features.netplay.WifiDirectManager
import org.dolphinemu.dolphinemu.utils.NetworkHelper
import org.dolphinemu.dolphinemu.utils.ThemeHelper

class NetPlaySetupActivity : AppCompatActivity(), WifiDirectManager.Listener {
    private lateinit var binding: ActivityNetplaySetupBinding
    private val viewModel: NetPlayViewModel by viewModels()

    private var gamePath: String? = null
    private var gameId: String? = null
    private var gameName: String? = null

    private var currentMode = ConnectionMode.DIRECT
    private var wifiDirectManager: WifiDirectManager? = null
    private val nearbyHostsAdapter = NearbyHostsAdapter()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            onWifiDirectPermissionGranted()
        } else {
            Toast.makeText(this, R.string.netplay_wifi_direct_permission, Toast.LENGTH_LONG).show()
            // Fall back to direct mode
            binding.toggleConnectionMode.check(R.id.button_mode_direct)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.setTheme(this)
        super.onCreate(savedInstanceState)

        binding = ActivityNetplaySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        gamePath = intent.getStringExtra(ARG_GAME_PATH)
        gameId = intent.getStringExtra(ARG_GAME_ID)
        gameName = intent.getStringExtra(ARG_GAME_NAME)

        NativeNetPlay.initCallbacks()
        NativeNetPlay.initGameFileCache()

        viewModel.register()

        setupToolbar()
        setupTabs()
        setupConnectionModeSelector()
        setupJoinSection()
        setupHostSection()
        setupNearbyHosts()
        loadSavedSettings()
        observeState()
    }

    override fun onDestroy() {
        super.onDestroy()
        viewModel.unregister()
        wifiDirectManager?.cleanup()
        wifiDirectManager = null
    }

    private fun setupToolbar() {
        binding.toolbar.setNavigationOnClickListener { finish() }
    }

    private fun setupTabs() {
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
                updateUIForMode(currentMode)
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

    private fun setupConnectionModeSelector() {
        binding.toggleConnectionMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            currentMode = when (checkedId) {
                R.id.button_mode_direct -> ConnectionMode.DIRECT
                R.id.button_mode_traversal -> ConnectionMode.TRAVERSAL
                R.id.button_mode_local -> ConnectionMode.LOCAL
                else -> ConnectionMode.DIRECT
            }
            updateUIForMode(currentMode)

            if (currentMode == ConnectionMode.LOCAL) {
                requestWifiDirectPermissions()
            }
        }
    }

    private fun updateUIForMode(mode: ConnectionMode) {
        val isJoinTab = binding.tabLayout.selectedTabPosition == 0

        if (isJoinTab) {
            // Join tab UI
            when (mode) {
                ConnectionMode.DIRECT -> {
                    binding.joinManualSection.visibility = View.VISIBLE
                    binding.joinLocalSection.visibility = View.GONE
                    binding.addressLayout.hint = getString(R.string.netplay_ip_address)
                    binding.connectPortLayout.visibility = View.VISIBLE
                }
                ConnectionMode.TRAVERSAL -> {
                    binding.joinManualSection.visibility = View.VISIBLE
                    binding.joinLocalSection.visibility = View.GONE
                    binding.addressLayout.hint = getString(R.string.netplay_host_code)
                    binding.connectPortLayout.visibility = View.GONE
                }
                ConnectionMode.LOCAL -> {
                    binding.joinManualSection.visibility = View.GONE
                    binding.joinLocalSection.visibility = View.VISIBLE
                    startPeerDiscovery()
                }
            }
        } else {
            // Host tab UI
            when (mode) {
                ConnectionMode.DIRECT -> {
                    binding.hostNetworkSection.visibility = View.VISIBLE
                    binding.hostLocalSection.visibility = View.GONE
                    binding.hostIpLayout.visibility = View.VISIBLE
                    binding.switchUpnp.visibility = View.VISIBLE
                    val ip = NetworkHelper.getLocalIpAddress()
                    binding.editHostIp.setText(ip ?: getString(R.string.netplay_ip_unavailable))
                }
                ConnectionMode.TRAVERSAL -> {
                    binding.hostNetworkSection.visibility = View.VISIBLE
                    binding.hostLocalSection.visibility = View.GONE
                    binding.hostIpLayout.visibility = View.GONE
                    binding.switchUpnp.visibility = View.GONE
                }
                ConnectionMode.LOCAL -> {
                    binding.hostNetworkSection.visibility = View.GONE
                    binding.hostLocalSection.visibility = View.GONE
                }
            }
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

            val useTraversal = currentMode == ConnectionMode.TRAVERSAL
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
                }
            }.start()
        }
    }

    private fun setupHostSection() {
        binding.editGamePath.setText(gameName ?: gamePath ?: "")
        binding.editGamePath.setOnClickListener {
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

            if (currentMode == ConnectionMode.LOCAL) {
                // For local mode: create Wi-Fi Direct group first, then host
                hostViaWifiDirect(currentGamePath, nickname)
            } else {
                // Direct or Traversal
                val useTraversal = currentMode == ConnectionMode.TRAVERSAL
                val port = binding.editHostPort.text.toString().toIntOrNull() ?: 2626
                val useUpnp = binding.switchUpnp.isChecked
                hostGame(currentGamePath, nickname, port, useTraversal, useUpnp)
            }
        }
    }

    private fun hostGame(
        gamePath: String, nickname: String,
        port: Int, useTraversal: Boolean, useUpnp: Boolean
    ) {
        setConnecting(true)
        Thread {
            val success = NativeNetPlay.hostGame(
                gamePath, gameId ?: "", nickname, port, useTraversal, useUpnp
            )
            runOnUiThread {
                if (!success) {
                    setConnecting(false)
                    Toast.makeText(this, R.string.netplay_host_failed, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun hostViaWifiDirect(gamePath: String, nickname: String) {
        setConnecting(true)
        binding.hostLocalSection.visibility = View.VISIBLE

        val mgr = ensureWifiDirectManager()
        if (mgr == null) {
            setConnecting(false)
            Toast.makeText(this, R.string.netplay_wifi_direct_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        // Create group — onGroupCreated callback will start the netplay server
        mgr.createGroup()
    }

    private fun joinViaWifiDirect(groupOwnerAddress: String) {
        val nickname = binding.editNickname.text.toString().trim()
        if (nickname.isEmpty()) {
            binding.nicknameLayout.error = getString(R.string.netplay_nickname_required)
            return
        }
        binding.nicknameLayout.error = null
        setConnecting(true)

        Thread {
            val success = NativeNetPlay.joinGame(groupOwnerAddress, 2626, nickname, false)
            runOnUiThread {
                if (!success) {
                    setConnecting(false)
                    Toast.makeText(this, R.string.netplay_join_failed, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun setupNearbyHosts() {
        binding.recyclerNearbyHosts.apply {
            layoutManager = LinearLayoutManager(this@NetPlaySetupActivity)
            adapter = nearbyHostsAdapter
        }
    }

    // --- Wi-Fi Direct ---

    private fun requestWifiDirectPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        val allGranted = permissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (allGranted) {
            onWifiDirectPermissionGranted()
        } else {
            permissionLauncher.launch(permissions)
        }
    }

    private fun onWifiDirectPermissionGranted() {
        ensureWifiDirectManager()
    }

    private fun ensureWifiDirectManager(): WifiDirectManager? {
        if (wifiDirectManager == null) {
            val mgr = WifiDirectManager(this)
            if (!mgr.initialize()) {
                Toast.makeText(this, R.string.netplay_wifi_direct_unavailable, Toast.LENGTH_LONG).show()
                return null
            }
            mgr.listener = this
            wifiDirectManager = mgr
        }
        return wifiDirectManager
    }

    private fun startPeerDiscovery() {
        val mgr = ensureWifiDirectManager() ?: return
        mgr.discoverPeers()
        binding.textNoNearbyHosts.visibility = View.VISIBLE
    }

    // --- WifiDirectManager.Listener ---

    override fun onGroupCreated(ownerAddress: String) {
        // Wi-Fi Direct group is up — now start the netplay server
        val currentGamePath = gamePath ?: return
        val nickname = binding.editNickname.text.toString().trim()
        Thread {
            val success = NativeNetPlay.hostGame(
                currentGamePath, gameId ?: "", nickname, 2626, false, false
            )
            runOnUiThread {
                if (!success) {
                    setConnecting(false)
                    binding.hostLocalSection.visibility = View.GONE
                    Toast.makeText(this, R.string.netplay_host_failed, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    override fun onGroupCreationFailed(reason: Int) {
        runOnUiThread {
            setConnecting(false)
            binding.hostLocalSection.visibility = View.GONE
            Toast.makeText(this, R.string.netplay_wifi_direct_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onPeersDiscovered(peers: List<WifiP2pDevice>) {
        runOnUiThread {
            // Show all group owners (hosts) and other discoverable devices
            nearbyHostsAdapter.submitList(peers)
            binding.textNoNearbyHosts.visibility = if (peers.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    override fun onConnectedToGroup(groupOwnerAddress: String) {
        runOnUiThread {
            Toast.makeText(this, R.string.netplay_wifi_direct_connected, Toast.LENGTH_SHORT).show()
            joinViaWifiDirect(groupOwnerAddress)
        }
    }

    override fun onConnectionFailed(reason: Int) {
        runOnUiThread {
            setConnecting(false)
            Toast.makeText(this, R.string.netplay_wifi_direct_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onDisconnected() {
        // Wi-Fi Direct disconnected — handled by netplay disconnect logic
    }

    // --- Settings ---

    private fun loadSavedSettings() {
        binding.editNickname.setText(NativeNetPlay.getSavedNickname())
        binding.editHostPort.setText(NativeNetPlay.getSavedPort().toString())
        binding.editConnectPort.setText(NativeNetPlay.getSavedConnectPort().toString())

        // Load saved connection mode
        val savedTraversal = NativeNetPlay.getSavedUseTraversal()
        currentMode = if (savedTraversal) ConnectionMode.TRAVERSAL else ConnectionMode.DIRECT
        when (currentMode) {
            ConnectionMode.DIRECT -> binding.toggleConnectionMode.check(R.id.button_mode_direct)
            ConnectionMode.TRAVERSAL -> binding.toggleConnectionMode.check(R.id.button_mode_traversal)
            ConnectionMode.LOCAL -> binding.toggleConnectionMode.check(R.id.button_mode_local)
        }

        binding.editAddress.setText(
            if (currentMode == ConnectionMode.TRAVERSAL) NativeNetPlay.getSavedHostCode()
            else NativeNetPlay.getSavedAddress()
        )

        updateUIForMode(currentMode)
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
                            val port = binding.editHostPort.text.toString().toIntOrNull() ?: 2626
                            val intent = NetPlayLobbyActivity.newIntent(
                                this@NetPlaySetupActivity,
                                gameName = gameName ?: gamePath ?: "",
                                port = port,
                                connectionMode = currentMode.index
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

    // --- Nearby Hosts Adapter ---

    inner class NearbyHostsAdapter : RecyclerView.Adapter<NearbyHostsAdapter.ViewHolder>() {
        private var devices = listOf<WifiP2pDevice>()

        fun submitList(newDevices: List<WifiP2pDevice>) {
            devices = newDevices
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.list_item_netplay_nearby_host, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val device = devices[position]
            holder.nameText.text = device.deviceName.ifEmpty { device.deviceAddress }
            holder.connectButton.setOnClickListener {
                wifiDirectManager?.connectToPeer(device)
                setConnecting(true)
            }
        }

        override fun getItemCount() = devices.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val nameText: TextView = view.findViewById(R.id.text_device_name)
            val connectButton: View = view.findViewById(R.id.button_connect)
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
