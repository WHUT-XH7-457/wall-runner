package com.wallrunner.client.settings;

/** 本地设置读写仓储；实现不得访问网络。 */
public interface SettingsRepository {
    ClientSettings load();
    void save(ClientSettings settings);
}
