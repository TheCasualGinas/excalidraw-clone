package com.excalidraw.spenlab;

oneway interface ISPenCallback {
    void onPenEvent(String devicePath, String code, String value, String rawLine);
    void onLog(String message);
}
