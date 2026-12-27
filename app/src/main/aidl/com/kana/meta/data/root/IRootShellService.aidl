package com.kana.meta.data.root;

import android.os.ParcelFileDescriptor;

interface IRootShellService {
    int pingUid();
    int compilePackage(String packageName, String mode);
    int installApkFd(in ParcelFileDescriptor apkFd, long sizeBytes, boolean allowDowngrade);
    int setDozeWhitelist(String packageName, boolean exempt);
    int setRunAnyInBackground(String packageName, boolean allow);
    String getRefreshRateSettings();
    int setRefreshRateSettings(String minHz, String peakHz);
    void destroy();
}
