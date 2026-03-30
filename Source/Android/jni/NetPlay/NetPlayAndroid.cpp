// Copyright 2024 Dolphin Emulator Project
// SPDX-License-Identifier: GPL-2.0-or-later

#include "jni/NetPlay/NetPlayAndroid.h"

#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <vector>

#include <android/log.h>
#include <jni.h>

#include "Common/CommonPaths.h"
#include "Common/CommonTypes.h"
#include "Common/Config/Config.h"
#include "Common/FileUtil.h"
#include "Common/TraversalClient.h"
#include "Common/Version.h"

#include "Core/Boot/Boot.h"
#include "Core/IOS/FS/FileSystem.h"
#include "Core/IOS/FS/HostBackend/FS.h"
#include "Core/Config/NetplaySettings.h"
#include "Core/ConfigManager.h"
#include "Core/Core.h"
#include "Core/NetPlayClient.h"
#include "Core/NetPlayProto.h"
#include "Core/NetPlayServer.h"
#include "Core/SyncIdentifier.h"
#include "Core/System.h"

#include "UICommon/GameFile.h"
#include "UICommon/GameFileCache.h"

#include "jni/AndroidCommon/AndroidCommon.h"
#include "jni/AndroidCommon/IDCache.h"

namespace
{
constexpr char NETPLAY_TAG[] = "DolphinNetPlay";

std::unique_ptr<NetPlay::AndroidNetPlayUI> s_netplay_ui;
std::unique_ptr<NetPlay::NetPlayClient> s_netplay_client;
std::unique_ptr<NetPlay::NetPlayServer> s_netplay_server;
std::mutex s_netplay_mutex;

// Cached JNI references for NetPlay callback class
jclass s_netplay_callbacks_class = nullptr;
jmethodID s_on_connection_established = nullptr;
jmethodID s_on_connection_failed = nullptr;
jmethodID s_on_connection_lost = nullptr;
jmethodID s_on_player_connect = nullptr;
jmethodID s_on_player_disconnect = nullptr;
jmethodID s_on_chat_message = nullptr;
jmethodID s_on_game_changed = nullptr;
jmethodID s_on_game_start = nullptr;
jmethodID s_on_game_stop = nullptr;
jmethodID s_on_pad_buffer_changed = nullptr;
jmethodID s_on_host_input_authority_changed = nullptr;
jmethodID s_on_desync = nullptr;
jmethodID s_on_traversal_state_changed = nullptr;
jmethodID s_on_traversal_error = nullptr;
jmethodID s_on_game_start_aborted = nullptr;
jmethodID s_on_golfer_changed = nullptr;
jmethodID s_on_update = nullptr;
jmethodID s_on_boot_game = nullptr;
jmethodID s_on_stop_game = nullptr;
jmethodID s_on_index_added = nullptr;
jmethodID s_on_index_refresh_failed = nullptr;
jmethodID s_on_show_chunked_progress = nullptr;
jmethodID s_on_hide_chunked_progress = nullptr;
jmethodID s_on_set_chunked_progress = nullptr;
jmethodID s_on_show_game_digest_dialog = nullptr;
jmethodID s_on_set_game_digest_progress = nullptr;
jmethodID s_on_set_game_digest_result = nullptr;
jmethodID s_on_abort_game_digest = nullptr;
jmethodID s_on_power_button = nullptr;

// Game file cache for FindGameFile
std::unique_ptr<UICommon::GameFileCache> s_game_file_cache;
std::mutex s_game_file_cache_mutex;
}  // namespace

namespace NetPlay
{

// --- AndroidNetPlayUI Implementation ---

void AndroidNetPlayUI::BootGame(const std::string& filename,
                                std::unique_ptr<BootSessionData> boot_session_data)
{
  {
    std::lock_guard<std::mutex> lock(m_boot_mutex);
    m_boot_game_path = filename;
    m_boot_session_data = std::move(boot_session_data);
  }

  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_boot_game)
  {
    jstring j_path = ToJString(env, filename);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_boot_game, j_path);
    env->DeleteLocalRef(j_path);
  }
}

void AndroidNetPlayUI::StopGame()
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_stop_game)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_stop_game);
  }
}

bool AndroidNetPlayUI::IsHosting() const
{
  return m_is_hosting;
}

void AndroidNetPlayUI::Update()
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_update)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_update);
  }
}

void AndroidNetPlayUI::AppendChat(const std::string& msg)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_chat_message)
  {
    jstring j_msg = ToJString(env, msg);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_chat_message, j_msg);
    env->DeleteLocalRef(j_msg);
  }
}

void AndroidNetPlayUI::OnMsgChangeGame(const SyncIdentifier& sync_identifier,
                                        const std::string& netplay_name)
{
  // Store the game identifier so OnMsgStartGame can find the game file
  m_current_game_identifier = sync_identifier;
  m_current_game_name = netplay_name;

  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "OnMsgChangeGame: game='%s' id='%s'",
                      netplay_name.c_str(), sync_identifier.game_id.c_str());

  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_game_changed)
  {
    jstring j_name = ToJString(env, netplay_name);
    jstring j_game_id = ToJString(env, sync_identifier.game_id);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_game_changed, j_name, j_game_id);
    env->DeleteLocalRef(j_name);
    env->DeleteLocalRef(j_game_id);
  }
}

void AndroidNetPlayUI::OnMsgChangeGBARom(int pad, const NetPlay::GBAConfig& config)
{
  // GBA ROM changes are less common on Android; log for now
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG, "GBA ROM changed for pad %d", pad);
}

void AndroidNetPlayUI::OnMsgStartGame()
{
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG, "OnMsgStartGame: starting game boot sequence");

  // Notify UI that game is starting
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_game_start)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_game_start);
  }

  // Match Qt's NetPlayDialog::OnMsgStartGame behavior:
  // Find the game file using the identifier from OnMsgChangeGame, then boot it.
  auto* client = GetNetPlayClient();
  if (!client)
  {
    __android_log_print(ANDROID_LOG_ERROR, NETPLAY_TAG, "OnMsgStartGame: no client!");
    return;
  }

  const auto game = FindGameFile(m_current_game_identifier);
  if (game)
  {
    const std::string path = game->GetFilePath();
    __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                        "OnMsgStartGame: found game, calling client->StartGame with path: %s",
                        path.c_str());
    client->StartGame(path);
  }
  else
  {
    __android_log_print(ANDROID_LOG_ERROR, NETPLAY_TAG,
                        "OnMsgStartGame: game not found in cache for id='%s'",
                        m_current_game_identifier.game_id.c_str());
  }
}

void AndroidNetPlayUI::OnMsgStopGame()
{
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG, "OnMsgStopGame: stopping emulation gracefully");

  // Stop emulation properly so save data cleanup runs
  auto& system = Core::System::GetInstance();
  if (Core::IsRunning(system))
  {
    Core::QueueHostJob([](Core::System& sys) { Core::Stop(sys); });
  }

  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_game_stop)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_game_stop);
  }
}

void AndroidNetPlayUI::OnMsgPowerButton()
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_power_button)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_power_button);
  }
}

void AndroidNetPlayUI::OnPlayerConnect(const std::string& player)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_player_connect)
  {
    jstring j_player = ToJString(env, player);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_player_connect, j_player);
    env->DeleteLocalRef(j_player);
  }

  // Auto-assign any unassigned players to the next free controller slot
  auto* server = GetNetPlayServer();
  auto* client = GetNetPlayClient();
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "OnPlayerConnect: player='%s' server=%p client=%p hosting=%d",
                      player.c_str(), server, client, m_is_hosting ? 1 : 0);
  if (server && client && m_is_hosting)
  {
    const auto players = client->GetPlayers();
    auto gc_map = server->GetPadMapping();
    auto wii_map = server->GetWiimoteMapping();

    __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                        "OnPlayerConnect: %zu players, gc_map=[%d,%d,%d,%d] wii_map=[%d,%d,%d,%d]",
                        players.size(), gc_map[0], gc_map[1], gc_map[2], gc_map[3],
                        wii_map[0], wii_map[1], wii_map[2], wii_map[3]);

    bool changed = false;
    for (const auto* p : players)
    {
      // Check GC and Wii maps independently — a player may be in one but not the other
      bool in_gc = false;
      bool in_wii = false;
      for (int i = 0; i < 4; i++)
      {
        if (gc_map[i] == p->pid) in_gc = true;
        if (wii_map[i] == p->pid) in_wii = true;
      }

      if (!in_gc)
      {
        for (int i = 0; i < 4; i++)
        {
          if (gc_map[i] == 0)
          {
            gc_map[i] = p->pid;
            changed = true;
            break;
          }
        }
      }
      if (!in_wii)
      {
        for (int i = 0; i < 4; i++)
        {
          if (wii_map[i] == 0)
          {
            wii_map[i] = p->pid;
            changed = true;
            break;
          }
        }
      }

      if (!in_gc || !in_wii)
      {
        __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                            "Auto-assigned player '%s' (pid=%d) gc=%d->%d wii=%d->%d",
                            p->name.c_str(), p->pid, in_gc, 1, in_wii, 1);
      }
    }

    if (changed)
    {
      server->SetPadMapping(gc_map);
      server->SetWiimoteMapping(wii_map);
      __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                          "Updated mappings: gc=[%d,%d,%d,%d] wii=[%d,%d,%d,%d]",
                          gc_map[0], gc_map[1], gc_map[2], gc_map[3],
                          wii_map[0], wii_map[1], wii_map[2], wii_map[3]);
    }
  }
}

void AndroidNetPlayUI::OnPlayerDisconnect(const std::string& player)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_player_disconnect)
  {
    jstring j_player = ToJString(env, player);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_player_disconnect, j_player);
    env->DeleteLocalRef(j_player);
  }

  // Free controller slots for players no longer in the session
  auto* server = GetNetPlayServer();
  auto* client = GetNetPlayClient();
  if (server && client && m_is_hosting)
  {
    auto gc_map = server->GetPadMapping();
    auto wii_map = server->GetWiimoteMapping();
    const auto active_players = client->GetPlayers();

    std::set<NetPlay::PlayerId> active_pids;
    for (const auto* p : active_players)
      active_pids.insert(p->pid);

    bool changed = false;
    for (int i = 0; i < 4; i++)
    {
      if (gc_map[i] != 0 && active_pids.find(gc_map[i]) == active_pids.end())
      {
        gc_map[i] = 0;
        changed = true;
      }
      if (wii_map[i] != 0 && active_pids.find(wii_map[i]) == active_pids.end())
      {
        wii_map[i] = 0;
        changed = true;
      }
    }
    if (changed)
    {
      server->SetPadMapping(gc_map);
      server->SetWiimoteMapping(wii_map);
      __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                          "Freed controller slots for disconnected player '%s'",
                          player.c_str());
    }
  }
}

void AndroidNetPlayUI::OnPadBufferChanged(u32 buffer)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_pad_buffer_changed)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_pad_buffer_changed,
                              static_cast<jint>(buffer));
  }
}

void AndroidNetPlayUI::OnHostInputAuthorityChanged(bool enabled)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_host_input_authority_changed)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_host_input_authority_changed,
                              static_cast<jboolean>(enabled));
  }
}

void AndroidNetPlayUI::OnDesync(u32 frame, const std::string& player)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_desync)
  {
    jstring j_player = ToJString(env, player);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_desync,
                              static_cast<jint>(frame), j_player);
    env->DeleteLocalRef(j_player);
  }
}

void AndroidNetPlayUI::OnConnectionLost()
{
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG, "OnConnectionLost: stopping emulation gracefully");

  // Stop emulation properly so save data cleanup runs
  auto& system = Core::System::GetInstance();
  if (Core::IsRunning(system))
  {
    Core::QueueHostJob([](Core::System& sys) { Core::Stop(sys); });
  }

  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_connection_lost)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_connection_lost);
  }
}

void AndroidNetPlayUI::OnConnectionError(const std::string& message)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_connection_failed)
  {
    jstring j_msg = ToJString(env, message);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_connection_failed, j_msg);
    env->DeleteLocalRef(j_msg);
  }
}

void AndroidNetPlayUI::OnTraversalError(Common::TraversalClient::FailureReason error)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_traversal_error)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_traversal_error,
                              static_cast<jint>(error));
  }
}

void AndroidNetPlayUI::OnTraversalStateChanged(Common::TraversalClient::State state)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_traversal_state_changed)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_traversal_state_changed,
                              static_cast<jint>(state));
  }
}

void AndroidNetPlayUI::OnGameStartAborted()
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_game_start_aborted)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_game_start_aborted);
  }
}

void AndroidNetPlayUI::OnGolferChanged(bool is_golfer, const std::string& golfer_name)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_golfer_changed)
  {
    jstring j_name = ToJString(env, golfer_name);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_golfer_changed,
                              static_cast<jboolean>(is_golfer), j_name);
    env->DeleteLocalRef(j_name);
  }
}

void AndroidNetPlayUI::OnTtlDetermined(u8 ttl)
{
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG, "TTL determined: %d", ttl);
}

bool AndroidNetPlayUI::IsRecording()
{
  return false;
}

std::shared_ptr<const UICommon::GameFile>
AndroidNetPlayUI::FindGameFile(const SyncIdentifier& sync_identifier,
                                SyncIdentifierComparison* found)
{
  SyncIdentifierComparison temp;
  if (!found)
    found = &temp;

  *found = SyncIdentifierComparison::DifferentGame;

  std::lock_guard<std::mutex> lock(s_game_file_cache_mutex);
  if (!s_game_file_cache)
    return nullptr;

  std::shared_ptr<const UICommon::GameFile> result;
  s_game_file_cache->ForEach([&](const std::shared_ptr<const UICommon::GameFile>& file) {
    const auto comparison = file->CompareSyncIdentifier(sync_identifier);
    if (comparison < *found)
    {
      *found = comparison;
      result = file;
    }
  });

  return result;
}

std::string AndroidNetPlayUI::FindGBARomPath(const std::array<u8, 20>& hash,
                                              std::string_view title, int device_number)
{
  // GBA ROM path finding on Android - not commonly used
  return "";
}

void AndroidNetPlayUI::ShowGameDigestDialog(const std::string& title)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_show_game_digest_dialog)
  {
    jstring j_title = ToJString(env, title);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_show_game_digest_dialog, j_title);
    env->DeleteLocalRef(j_title);
  }
}

void AndroidNetPlayUI::SetGameDigestProgress(int pid, int progress)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_set_game_digest_progress)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_set_game_digest_progress,
                              static_cast<jint>(pid), static_cast<jint>(progress));
  }
}

void AndroidNetPlayUI::SetGameDigestResult(int pid, const std::string& result)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_set_game_digest_result)
  {
    jstring j_result = ToJString(env, result);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_set_game_digest_result,
                              static_cast<jint>(pid), j_result);
    env->DeleteLocalRef(j_result);
  }
}

void AndroidNetPlayUI::AbortGameDigest()
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_abort_game_digest)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_abort_game_digest);
  }
}

void AndroidNetPlayUI::OnIndexAdded(bool success, std::string error)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_index_added)
  {
    jstring j_error = ToJString(env, error);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_index_added,
                              static_cast<jboolean>(success), j_error);
    env->DeleteLocalRef(j_error);
  }
}

void AndroidNetPlayUI::OnIndexRefreshFailed(std::string error)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_index_refresh_failed)
  {
    jstring j_error = ToJString(env, error);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_index_refresh_failed, j_error);
    env->DeleteLocalRef(j_error);
  }
}

void AndroidNetPlayUI::ShowChunkedProgressDialog(const std::string& title, u64 data_size,
                                                  const std::vector<int>& players)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_show_chunked_progress)
  {
    jstring j_title = ToJString(env, title);
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_show_chunked_progress,
                              j_title, static_cast<jlong>(data_size));
    env->DeleteLocalRef(j_title);
  }
}

void AndroidNetPlayUI::HideChunkedProgressDialog()
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_hide_chunked_progress)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_hide_chunked_progress);
  }
}

void AndroidNetPlayUI::SetChunkedProgress(int pid, u64 progress)
{
  JNIEnv* env = IDCache::GetEnvForThread();
  if (s_netplay_callbacks_class && s_on_set_chunked_progress)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_set_chunked_progress,
                              static_cast<jint>(pid), static_cast<jlong>(progress));
  }
}

void AndroidNetPlayUI::SetHostWiiSyncData(std::vector<u64> titles, std::string redirect_folder)
{
  // For the HOST: pass the title list but NO filesystem, so that
  // InitializeWiiFileSystemContents falls back to configured_fs (the real NAND
  // with the player's actual save data). Passing a netplay temp FS here would
  // cause the host's save to be overwritten with an empty one.
  if (s_netplay_client)
  {
    s_netplay_client->SetWiiSyncData(nullptr, std::move(titles),
                                     std::move(redirect_folder));
  }
}

void AndroidNetPlayUI::SetHosting(bool hosting)
{
  m_is_hosting = hosting;
}

std::string AndroidNetPlayUI::GetBootGamePath() const
{
  std::lock_guard<std::mutex> lock(m_boot_mutex);
  return m_boot_game_path;
}

std::unique_ptr<BootSessionData> AndroidNetPlayUI::GetBootSessionData()
{
  std::lock_guard<std::mutex> lock(m_boot_mutex);
  return std::move(m_boot_session_data);
}

// --- Global Singleton Accessors ---

AndroidNetPlayUI* GetAndroidNetPlayUI()
{
  return s_netplay_ui.get();
}

void SetAndroidNetPlayUI(std::unique_ptr<AndroidNetPlayUI> ui)
{
  std::lock_guard<std::mutex> lock(s_netplay_mutex);
  s_netplay_ui = std::move(ui);
}

void ClearAndroidNetPlayUI()
{
  std::lock_guard<std::mutex> lock(s_netplay_mutex);
  s_netplay_ui.reset();
}

NetPlayClient* GetNetPlayClient()
{
  return s_netplay_client.get();
}

NetPlayServer* GetNetPlayServer()
{
  return s_netplay_server.get();
}

void SetNetPlayClient(std::unique_ptr<NetPlayClient> client)
{
  std::lock_guard<std::mutex> lock(s_netplay_mutex);
  s_netplay_client = std::move(client);
}

void SetNetPlayServer(std::unique_ptr<NetPlayServer> server)
{
  std::lock_guard<std::mutex> lock(s_netplay_mutex);
  s_netplay_server = std::move(server);
}

void ClearNetPlayClient()
{
  std::lock_guard<std::mutex> lock(s_netplay_mutex);
  NetPlay_Disable();
  s_netplay_client.reset();
}

void ClearNetPlayServer()
{
  std::lock_guard<std::mutex> lock(s_netplay_mutex);
  s_netplay_server.reset();
}

}  // namespace NetPlay

// --- JNI Registration ---

static void InitNetPlayCallbacks(JNIEnv* env)
{
  if (s_netplay_callbacks_class)
    return;

  const jclass cls =
      env->FindClass("org/dolphinemu/dolphinemu/features/netplay/NativeNetPlay");
  if (!cls)
  {
    __android_log_print(ANDROID_LOG_ERROR, NETPLAY_TAG,
                        "Failed to find NativeNetPlay class");
    return;
  }
  s_netplay_callbacks_class = reinterpret_cast<jclass>(env->NewGlobalRef(cls));
  env->DeleteLocalRef(cls);

  s_on_connection_established = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onConnectionEstablished", "()V");
  s_on_connection_failed = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onConnectionFailed", "(Ljava/lang/String;)V");
  s_on_connection_lost = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onConnectionLost", "()V");
  s_on_player_connect = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onPlayerConnect", "(Ljava/lang/String;)V");
  s_on_player_disconnect = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onPlayerDisconnect", "(Ljava/lang/String;)V");
  s_on_chat_message = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onChatMessage", "(Ljava/lang/String;)V");
  s_on_game_changed = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onGameChanged",
      "(Ljava/lang/String;Ljava/lang/String;)V");
  s_on_game_start = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onGameStart", "()V");
  s_on_game_stop = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onGameStop", "()V");
  s_on_pad_buffer_changed = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onPadBufferChanged", "(I)V");
  s_on_host_input_authority_changed = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onHostInputAuthorityChanged", "(Z)V");
  s_on_desync = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onDesync", "(ILjava/lang/String;)V");
  s_on_traversal_state_changed = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onTraversalStateChanged", "(I)V");
  s_on_traversal_error = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onTraversalError", "(I)V");
  s_on_game_start_aborted = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onGameStartAborted", "()V");
  s_on_golfer_changed = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onGolferChanged", "(ZLjava/lang/String;)V");
  s_on_update = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onUpdate", "()V");
  s_on_boot_game = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onBootGame", "(Ljava/lang/String;)V");
  s_on_stop_game = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onStopGame", "()V");
  s_on_index_added = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onIndexAdded", "(ZLjava/lang/String;)V");
  s_on_index_refresh_failed = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onIndexRefreshFailed", "(Ljava/lang/String;)V");
  s_on_show_chunked_progress = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onShowChunkedProgress", "(Ljava/lang/String;J)V");
  s_on_hide_chunked_progress = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onHideChunkedProgress", "()V");
  s_on_set_chunked_progress = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onSetChunkedProgress", "(IJ)V");
  s_on_show_game_digest_dialog = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onShowGameDigestDialog", "(Ljava/lang/String;)V");
  s_on_set_game_digest_progress = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onSetGameDigestProgress", "(II)V");
  s_on_set_game_digest_result = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onSetGameDigestResult", "(ILjava/lang/String;)V");
  s_on_abort_game_digest = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onAbortGameDigest", "()V");
  s_on_power_button = env->GetStaticMethodID(
      s_netplay_callbacks_class, "onPowerButton", "()V");
}

// --- JNI Functions ---

extern "C" {

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_initCallbacks(JNIEnv* env, jclass)
{
  InitNetPlayCallbacks(env);
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_hostGame(
    JNIEnv* env, jclass, jstring jGamePath, jstring jGameId, jstring jPlayerName,
    jint port, jboolean useTraversal, jboolean useUpnp)
{
  InitNetPlayCallbacks(env);

  const std::string game_path = GetJString(env, jGamePath);
  const std::string game_id = GetJString(env, jGameId);
  const std::string player_name = GetJString(env, jPlayerName);
  const u16 host_port = static_cast<u16>(port);

  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "hostGame: path=%s id=%s player=%s port=%d traversal=%d upnp=%d",
                      game_path.c_str(), game_id.c_str(), player_name.c_str(),
                      host_port, (int)useTraversal, (int)useUpnp);

  // Clean up any previous session first
  NetPlay::ClearNetPlayClient();
  NetPlay::ClearNetPlayServer();
  NetPlay::ClearAndroidNetPlayUI();

  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG, "hostGame: cleaned up previous session");

  // Read traversal settings from config
  const std::string traversal_host = Config::Get(Config::NETPLAY_TRAVERSAL_SERVER);
  const u16 traversal_port = Config::Get(Config::NETPLAY_TRAVERSAL_PORT);
  const u16 traversal_port_alt = Config::Get(Config::NETPLAY_TRAVERSAL_PORT_ALT);
  const bool is_traversal = static_cast<bool>(useTraversal);

  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "hostGame: traversal_host=%s traversal_port=%d traversal_port_alt=%d",
                      traversal_host.c_str(), traversal_port, traversal_port_alt);

  // Create the UI handler
  auto ui = std::make_unique<NetPlay::AndroidNetPlayUI>();
  ui->SetHosting(true);
  NetPlay::AndroidNetPlayUI* ui_ptr = ui.get();
  NetPlay::SetAndroidNetPlayUI(std::move(ui));

  // Create the server
  const u16 listen_port = is_traversal ? Config::Get(Config::NETPLAY_LISTEN_PORT) : host_port;
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "hostGame: creating server on listen_port=%d (is_traversal=%d)",
                      listen_port, is_traversal);

  auto server = std::make_unique<NetPlay::NetPlayServer>(
      listen_port, static_cast<bool>(useUpnp), ui_ptr,
      NetPlay::NetTraversalConfig{is_traversal, traversal_host, traversal_port,
                                  traversal_port_alt});

  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "hostGame: server created, is_connected=%d",
                      (int)server->is_connected);

  if (!server->is_connected)
  {
    __android_log_print(ANDROID_LOG_ERROR, NETPLAY_TAG,
                        "Failed to start server on port %d (is_traversal=%d). "
                        "Check if port is in use or if ENet failed to initialize.",
                        listen_port, is_traversal);
    NetPlay::ClearAndroidNetPlayUI();
    return JNI_FALSE;
  }

  // Set network mode from config
  const std::string network_mode = Config::Get(Config::NETPLAY_NETWORK_MODE);
  const bool host_input_authority =
      network_mode == "hostinputauthority" || network_mode == "golf";
  server->SetHostInputAuthority(host_input_authority);
  server->AdjustPadBufferSize(Config::Get(Config::NETPLAY_BUFFER_SIZE));

  const u16 actual_server_port = server->GetPort();
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "hostGame: server running on actual port %d", actual_server_port);

  NetPlay::SetNetPlayServer(std::move(server));

  // Set game on the server using a SyncIdentifier
  bool game_found = false;
  {
    std::lock_guard<std::mutex> lock(s_game_file_cache_mutex);
    if (s_game_file_cache)
    {
      s_game_file_cache->ForEach([&](const std::shared_ptr<const UICommon::GameFile>& file) {
        if (file->GetFilePath() == game_path)
        {
          game_found = true;
          __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                              "hostGame: found game '%s' in cache", file->GetLongName().c_str());
          NetPlay::GetNetPlayServer()->ChangeGame(file->GetSyncIdentifier(),
                                                   file->GetLongName());
        }
      });
    }
    else
    {
      __android_log_print(ANDROID_LOG_WARN, NETPLAY_TAG,
                          "hostGame: game file cache is null!");
    }
  }
  if (!game_found)
  {
    __android_log_print(ANDROID_LOG_WARN, NETPLAY_TAG,
                        "hostGame: game '%s' not found in cache", game_path.c_str());
  }

  // Create the client to join our own server
  // Use GetPort() to get the actual port the server bound to (matches Qt behavior)
  const std::string host_ip = "127.0.0.1";
  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "hostGame: creating client to %s:%d", host_ip.c_str(), actual_server_port);

  auto client = std::make_unique<NetPlay::NetPlayClient>(
      host_ip, actual_server_port, ui_ptr, player_name,
      NetPlay::NetTraversalConfig{false, traversal_host, traversal_port});

  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                      "hostGame: client created, IsConnected=%d", (int)client->IsConnected());

  if (!client->IsConnected())
  {
    __android_log_print(ANDROID_LOG_ERROR, NETPLAY_TAG,
                        "Failed to connect to local server on port %d", actual_server_port);
    NetPlay::ClearNetPlayServer();
    NetPlay::ClearAndroidNetPlayUI();
    return JNI_FALSE;
  }

  NetPlay::SetNetPlayClient(std::move(client));
  NetPlay::NetPlay_Enable(NetPlay::GetNetPlayClient());

  // Save config
  Config::SetBase(Config::NETPLAY_NICKNAME, player_name);
  Config::SetBase(Config::NETPLAY_HOST_PORT, host_port);
  Config::SetBase(Config::NETPLAY_TRAVERSAL_CHOICE,
                  is_traversal ? std::string("traversal") : std::string("direct"));

  __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG, "hostGame: SUCCESS - session is live");

  // Auto-assign host (pid=1) to controller slot 1 for both GC pads and Wii Remotes.
  // On Qt, this is done manually via the PadMappingDialog. On Android, we auto-assign
  // since there's no pad assignment UI yet.
  {
    auto* server = NetPlay::GetNetPlayServer();
    if (server)
    {
      NetPlay::PadMappingArray gc_map = {1, 0, 0, 0};
      NetPlay::PadMappingArray wii_map = {1, 0, 0, 0};
      server->SetPadMapping(gc_map);
      server->SetWiimoteMapping(wii_map);
      __android_log_print(ANDROID_LOG_INFO, NETPLAY_TAG,
                          "hostGame: auto-assigned host to pad slot 1 and wiimote slot 1");
    }
  }

  // Notify connection established
  if (s_on_connection_established)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_connection_established);
  }

  return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_joinGame(
    JNIEnv* env, jclass, jstring jAddress, jint port, jstring jPlayerName,
    jboolean useTraversal)
{
  InitNetPlayCallbacks(env);

  const std::string address = GetJString(env, jAddress);
  const std::string player_name = GetJString(env, jPlayerName);
  const u16 connect_port = static_cast<u16>(port);
  const bool is_traversal = static_cast<bool>(useTraversal);

  const std::string traversal_host = Config::Get(Config::NETPLAY_TRAVERSAL_SERVER);
  const u16 traversal_port = Config::Get(Config::NETPLAY_TRAVERSAL_PORT);

  // Create the UI handler
  auto ui = std::make_unique<NetPlay::AndroidNetPlayUI>();
  ui->SetHosting(false);
  NetPlay::AndroidNetPlayUI* ui_ptr = ui.get();
  NetPlay::SetAndroidNetPlayUI(std::move(ui));

  // Create the client
  auto client = std::make_unique<NetPlay::NetPlayClient>(
      address, connect_port, ui_ptr, player_name,
      NetPlay::NetTraversalConfig{is_traversal, traversal_host, traversal_port});

  if (!client->IsConnected())
  {
    __android_log_print(ANDROID_LOG_ERROR, NETPLAY_TAG, "Failed to connect to %s:%d",
                        address.c_str(), connect_port);
    NetPlay::ClearAndroidNetPlayUI();
    return JNI_FALSE;
  }

  NetPlay::SetNetPlayClient(std::move(client));
  NetPlay::NetPlay_Enable(NetPlay::GetNetPlayClient());

  // Save config
  Config::SetBase(Config::NETPLAY_NICKNAME, player_name);
  if (is_traversal)
    Config::SetBase(Config::NETPLAY_HOST_CODE, address);
  else
    Config::SetBase(Config::NETPLAY_ADDRESS, address);
  Config::SetBase(Config::NETPLAY_CONNECT_PORT, connect_port);
  Config::SetBase(Config::NETPLAY_TRAVERSAL_CHOICE,
                  is_traversal ? std::string("traversal") : std::string("direct"));

  // Notify connection established
  if (s_on_connection_established)
  {
    env->CallStaticVoidMethod(s_netplay_callbacks_class, s_on_connection_established);
  }

  return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_disconnect(JNIEnv*, jclass)
{
  NetPlay::ClearNetPlayClient();
  NetPlay::ClearNetPlayServer();
  NetPlay::ClearAndroidNetPlayUI();
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_sendChatMessage(
    JNIEnv* env, jclass, jstring jMessage)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (client)
    client->SendChatMessage(GetJString(env, jMessage));
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_requestStartGame(JNIEnv*, jclass)
{
  auto* server = NetPlay::GetNetPlayServer();
  if (server)
    return static_cast<jboolean>(server->RequestStartGame());
  return JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_requestStopGame(JNIEnv*, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (client)
    client->RequestStopGame();
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_startGame(
    JNIEnv* env, jclass, jstring jGamePath)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (!client)
    return JNI_FALSE;

  const std::string game_path = GetJString(env, jGamePath);
  return static_cast<jboolean>(client->StartGame(game_path));
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_setPadBufferSize(
    JNIEnv*, jclass, jint size)
{
  auto* server = NetPlay::GetNetPlayServer();
  auto* client = NetPlay::GetNetPlayClient();

  if (server)
    server->AdjustPadBufferSize(static_cast<unsigned int>(size));
  else if (client)
    client->AdjustPadBufferSize(static_cast<unsigned int>(size));
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_setHostInputAuthority(
    JNIEnv*, jclass, jboolean enabled)
{
  auto* server = NetPlay::GetNetPlayServer();
  if (server)
    server->SetHostInputAuthority(static_cast<bool>(enabled));
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_kickPlayer(
    JNIEnv*, jclass, jint pid)
{
  auto* server = NetPlay::GetNetPlayServer();
  if (server)
    server->KickPlayer(static_cast<NetPlay::PlayerId>(pid));
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_setPadMapping(
    JNIEnv* env, jclass, jintArray jGcMapping, jintArray jWiiMapping)
{
  auto* server = NetPlay::GetNetPlayServer();
  if (!server)
    return;

  if (jGcMapping)
  {
    jint* gc_arr = env->GetIntArrayElements(jGcMapping, nullptr);
    NetPlay::PadMappingArray gc_mapping;
    for (int i = 0; i < 4; i++)
      gc_mapping[i] = static_cast<NetPlay::PlayerId>(gc_arr[i]);
    env->ReleaseIntArrayElements(jGcMapping, gc_arr, JNI_ABORT);
    server->SetPadMapping(gc_mapping);
  }

  if (jWiiMapping)
  {
    jint* wii_arr = env->GetIntArrayElements(jWiiMapping, nullptr);
    NetPlay::PadMappingArray wii_mapping;
    for (int i = 0; i < 4; i++)
      wii_mapping[i] = static_cast<NetPlay::PlayerId>(wii_arr[i]);
    env->ReleaseIntArrayElements(jWiiMapping, wii_arr, JNI_ABORT);
    server->SetWiimoteMapping(wii_mapping);
  }
}

JNIEXPORT jobjectArray JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getPlayers(JNIEnv* env, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (!client)
    return nullptr;

  const auto players = client->GetPlayers();

  // Return array of String arrays: [name, pid, ping]
  const jclass string_class = env->FindClass("java/lang/String");
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(players.size() * 3),
                                            string_class, nullptr);

  for (size_t i = 0; i < players.size(); i++)
  {
    env->SetObjectArrayElement(result, static_cast<jsize>(i * 3),
                               ToJString(env, players[i]->name));
    env->SetObjectArrayElement(result, static_cast<jsize>(i * 3 + 1),
                               ToJString(env, std::to_string(players[i]->pid)));
    env->SetObjectArrayElement(result, static_cast<jsize>(i * 3 + 2),
                               ToJString(env, std::to_string(players[i]->ping)));
  }

  return result;
}

JNIEXPORT jstring JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getHostCode(JNIEnv* env, jclass)
{
  const auto* traversal_client = Common::g_TraversalClient.get();
  if (!traversal_client)
    return ToJString(env, "");

  const auto host_id = traversal_client->GetHostID();
  return ToJString(env, std::string(host_id.begin(), host_id.end()));
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_isConnected(JNIEnv*, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  return static_cast<jboolean>(client && client->IsConnected());
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_isHosting(JNIEnv*, jclass)
{
  return static_cast<jboolean>(NetPlay::GetNetPlayServer() != nullptr);
}

JNIEXPORT jintArray JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getPadMapping(JNIEnv* env, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (!client)
    return nullptr;

  const auto& mapping = client->GetPadMapping();
  jintArray result = env->NewIntArray(4);
  jint values[4];
  for (int i = 0; i < 4; i++)
    values[i] = static_cast<jint>(mapping[i]);
  env->SetIntArrayRegion(result, 0, 4, values);
  return result;
}

JNIEXPORT jintArray JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getWiimoteMapping(
    JNIEnv* env, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (!client)
    return nullptr;

  const auto& mapping = client->GetWiimoteMapping();
  jintArray result = env->NewIntArray(4);
  jint values[4];
  for (int i = 0; i < 4; i++)
    values[i] = static_cast<jint>(mapping[i]);
  env->SetIntArrayRegion(result, 0, 4, values);
  return result;
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_sendPowerButton(JNIEnv*, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (client)
    client->SendPowerButtonEvent();
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_requestGolfControl(JNIEnv*, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (client)
    client->RequestGolfControl();
}

JNIEXPORT jstring JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getBootGamePath(
    JNIEnv* env, jclass)
{
  auto* ui = NetPlay::GetAndroidNetPlayUI();
  if (!ui)
    return ToJString(env, "");
  return ToJString(env, ui->GetBootGamePath());
}

JNIEXPORT void JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_initGameFileCache(
    JNIEnv*, jclass)
{
  std::lock_guard<std::mutex> lock(s_game_file_cache_mutex);
  if (!s_game_file_cache)
  {
    s_game_file_cache = std::make_unique<UICommon::GameFileCache>();
    s_game_file_cache->Load();
  }
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_doAllPlayersHaveGame(
    JNIEnv*, jclass)
{
  auto* client = NetPlay::GetNetPlayClient();
  if (!client)
    return JNI_FALSE;
  return static_cast<jboolean>(client->DoAllPlayersHaveGame());
}

JNIEXPORT jstring JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getTraversalServer(
    JNIEnv* env, jclass)
{
  return ToJString(env, Config::Get(Config::NETPLAY_TRAVERSAL_SERVER));
}

JNIEXPORT jint JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getTraversalPort(JNIEnv*, jclass)
{
  return static_cast<jint>(Config::Get(Config::NETPLAY_TRAVERSAL_PORT));
}

JNIEXPORT jstring JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getSavedNickname(
    JNIEnv* env, jclass)
{
  return ToJString(env, Config::Get(Config::NETPLAY_NICKNAME));
}

JNIEXPORT jint JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getSavedPort(JNIEnv*, jclass)
{
  return static_cast<jint>(Config::Get(Config::NETPLAY_HOST_PORT));
}

JNIEXPORT jstring JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getSavedHostCode(
    JNIEnv* env, jclass)
{
  return ToJString(env, Config::Get(Config::NETPLAY_HOST_CODE));
}

JNIEXPORT jstring JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getSavedAddress(
    JNIEnv* env, jclass)
{
  return ToJString(env, Config::Get(Config::NETPLAY_ADDRESS));
}

JNIEXPORT jint JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getSavedConnectPort(JNIEnv*, jclass)
{
  return static_cast<jint>(Config::Get(Config::NETPLAY_CONNECT_PORT));
}

JNIEXPORT jboolean JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getSavedUseTraversal(
    JNIEnv*, jclass)
{
  return static_cast<jboolean>(
      Config::Get(Config::NETPLAY_TRAVERSAL_CHOICE) == "traversal");
}

JNIEXPORT jstring JNICALL
Java_org_dolphinemu_dolphinemu_features_netplay_NativeNetPlay_getNetPlayVersion(
    JNIEnv* env, jclass)
{
  return ToJString(env, Common::GetScmRevStr());
}

}  // extern "C"
