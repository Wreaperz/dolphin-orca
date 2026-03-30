// Copyright 2024 Dolphin Emulator Project
// SPDX-License-Identifier: GPL-2.0-or-later

#pragma once

#include <memory>
#include <mutex>
#include <string>

#include "Core/NetPlayClient.h"
#include "Core/NetPlayServer.h"

namespace NetPlay
{
// NetPlayUI implementation for Android that forwards all callbacks to Kotlin via JNI.
class AndroidNetPlayUI : public NetPlayUI
{
public:
  AndroidNetPlayUI() = default;
  ~AndroidNetPlayUI() override = default;

  void BootGame(const std::string& filename,
                std::unique_ptr<BootSessionData> boot_session_data) override;
  void StopGame() override;
  bool IsHosting() const override;

  void Update() override;
  void AppendChat(const std::string& msg) override;

  void OnMsgChangeGame(const SyncIdentifier& sync_identifier,
                       const std::string& netplay_name) override;
  void OnMsgChangeGBARom(int pad, const NetPlay::GBAConfig& config) override;
  void OnMsgStartGame() override;
  void OnMsgStopGame() override;
  void OnMsgPowerButton() override;
  void OnPlayerConnect(const std::string& player) override;
  void OnPlayerDisconnect(const std::string& player) override;
  void OnPadBufferChanged(u32 buffer) override;
  void OnHostInputAuthorityChanged(bool enabled) override;
  void OnDesync(u32 frame, const std::string& player) override;
  void OnConnectionLost() override;
  void OnConnectionError(const std::string& message) override;
  void OnTraversalError(Common::TraversalClient::FailureReason error) override;
  void OnTraversalStateChanged(Common::TraversalClient::State state) override;
  void OnGameStartAborted() override;
  void OnGolferChanged(bool is_golfer, const std::string& golfer_name) override;
  void OnTtlDetermined(u8 ttl) override;

  bool IsRecording() override;
  std::shared_ptr<const UICommon::GameFile>
  FindGameFile(const SyncIdentifier& sync_identifier,
               SyncIdentifierComparison* found = nullptr) override;
  std::string FindGBARomPath(const std::array<u8, 20>& hash, std::string_view title,
                             int device_number) override;
  void ShowGameDigestDialog(const std::string& title) override;
  void SetGameDigestProgress(int pid, int progress) override;
  void SetGameDigestResult(int pid, const std::string& result) override;
  void AbortGameDigest() override;

  void OnIndexAdded(bool success, std::string error) override;
  void OnIndexRefreshFailed(std::string error) override;

  void ShowChunkedProgressDialog(const std::string& title, u64 data_size,
                                 const std::vector<int>& players) override;
  void HideChunkedProgressDialog() override;
  void SetChunkedProgress(int pid, u64 progress) override;

  void SetHostWiiSyncData(std::vector<u64> titles, std::string redirect_folder) override;

  // State for the Android side
  void SetHosting(bool hosting);

  // Boot callback - stores the game path so EmulationActivity can pick it up
  std::string GetBootGamePath() const;
  std::unique_ptr<BootSessionData> GetBootSessionData();

private:
  bool m_is_hosting = false;
  mutable std::mutex m_boot_mutex;
  std::string m_boot_game_path;
  std::unique_ptr<BootSessionData> m_boot_session_data;
  SyncIdentifier m_current_game_identifier;
  std::string m_current_game_name;
};

// Global singleton for the Android NetPlay UI
AndroidNetPlayUI* GetAndroidNetPlayUI();
void SetAndroidNetPlayUI(std::unique_ptr<AndroidNetPlayUI> ui);
void ClearAndroidNetPlayUI();

// Global accessors for the netplay client/server singletons
NetPlayClient* GetNetPlayClient();
NetPlayServer* GetNetPlayServer();
void SetNetPlayClient(std::unique_ptr<NetPlayClient> client);
void SetNetPlayServer(std::unique_ptr<NetPlayServer> server);
void ClearNetPlayClient();
void ClearNetPlayServer();

}  // namespace NetPlay
