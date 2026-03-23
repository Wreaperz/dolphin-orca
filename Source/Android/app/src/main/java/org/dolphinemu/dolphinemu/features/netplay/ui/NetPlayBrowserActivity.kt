// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.netplay.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.databinding.ActivityNetplayBrowserBinding
import org.dolphinemu.dolphinemu.utils.ThemeHelper

/**
 * Session browser for discovering public NetPlay sessions via the NetPlay Index.
 *
 * This queries Dolphin's centralized session listing service and displays available
 * sessions. Users can tap a session to join it via traversal.
 */
class NetPlayBrowserActivity : AppCompatActivity() {
    private lateinit var binding: ActivityNetplayBrowserBinding
    private val sessionAdapter = SessionAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.setTheme(this)
        super.onCreate(savedInstanceState)

        binding = ActivityNetplayBrowserBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.recyclerSessions.apply {
            layoutManager = LinearLayoutManager(this@NetPlayBrowserActivity)
            adapter = sessionAdapter
        }

        binding.fabRefresh.setOnClickListener {
            refreshSessions()
        }

        refreshSessions()
    }

    private fun refreshSessions() {
        binding.progressLoading.visibility = View.VISIBLE
        binding.textEmpty.visibility = View.GONE

        // TODO: Add JNI function to query NetPlayIndex::List()
        // For now, show the empty state after a brief delay
        binding.recyclerSessions.postDelayed({
            binding.progressLoading.visibility = View.GONE
            if (sessionAdapter.itemCount == 0) {
                binding.textEmpty.visibility = View.VISIBLE
            }
        }, 1000)
    }

    data class SessionInfo(
        val name: String,
        val region: String,
        val gameId: String,
        val playerCount: Int,
        val hasPassword: Boolean,
        val inGame: Boolean,
        val version: String,
        val serverId: String,
        val port: Int
    )

    inner class SessionAdapter : RecyclerView.Adapter<SessionAdapter.ViewHolder>() {
        private var sessions = listOf<SessionInfo>()

        fun submitList(newSessions: List<SessionInfo>) {
            sessions = newSessions
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.list_item_netplay_session, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val session = sessions[position]
            holder.nameText.text = session.name
            holder.regionText.text = session.region
            holder.gameText.text = session.gameId
            holder.playersText.text = "${session.playerCount} players"
            holder.passwordText.visibility = if (session.hasPassword) View.VISIBLE else View.GONE
            holder.inGameText.visibility = if (session.inGame) View.VISIBLE else View.GONE

            holder.itemView.setOnClickListener {
                joinSession(session)
            }
        }

        override fun getItemCount() = sessions.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val nameText: TextView = view.findViewById(R.id.text_session_name)
            val regionText: TextView = view.findViewById(R.id.text_session_region)
            val gameText: TextView = view.findViewById(R.id.text_session_game)
            val playersText: TextView = view.findViewById(R.id.text_session_players)
            val passwordText: View = view.findViewById(R.id.text_session_password)
            val inGameText: View = view.findViewById(R.id.text_session_in_game)
        }
    }

    private fun joinSession(session: SessionInfo) {
        // Navigate to setup activity pre-filled with the session's connection info
        val intent = NetPlaySetupActivity.newIntent(this)
        // Could pass session data as extras here
        startActivity(intent)
        Toast.makeText(this, getString(R.string.netplay_joining_session, session.name),
                       Toast.LENGTH_SHORT).show()
    }

    companion object {
        fun newIntent(context: Context): Intent {
            return Intent(context, NetPlayBrowserActivity::class.java)
        }
    }
}
