package com.kana.meta.data.root;

interface IRootShellService {
    int pingUid();
    int compilePackage(String packageName, String mode);
    int installApk(String apkPath, long sizeBytes, boolean allowDowngrade);
    int setDozeWhitelist(String packageName, boolean exempt);
    int setRunAnyInBackground(String packageName, boolean allow);
    String getRefreshRateSettings();
    int setRefreshRateSettings(String minHz, String peakHz);
    void destroy();
}
