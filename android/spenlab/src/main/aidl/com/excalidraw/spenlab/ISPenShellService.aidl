package com.excalidraw.spenlab;

import com.excalidraw.spenlab.ISPenCallback;

interface ISPenShellService {
    void destroy() = 16777114;
    String probeHardware() = 1;
    String startWatching(String devicePath, ISPenCallback callback) = 2;
    void stopWatching() = 3;
    boolean launchActivity(String componentOrPkg, boolean wakeScreen) = 4;
}
