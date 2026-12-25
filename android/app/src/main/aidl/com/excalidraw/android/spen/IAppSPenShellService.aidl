package com.excalidraw.android.spen;

import com.excalidraw.android.spen.IAppSPenCallback;

interface IAppSPenShellService {
    void destroy() = 16777114;
    String startWatching(IAppSPenCallback callback) = 1;
    void stopWatching() = 2;
    boolean launchExcalidraw(String componentName, boolean wakeScreen) = 3;
    String copyRecentScreenshotTo(String destPath, long maxAgeSeconds) = 4;
}
