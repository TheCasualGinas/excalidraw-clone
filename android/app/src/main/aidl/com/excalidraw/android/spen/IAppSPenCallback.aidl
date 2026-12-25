package com.excalidraw.android.spen;

oneway interface IAppSPenCallback {
    void onPenSwitch(String code, String value, String rawLine);
    void onStatus(String message);
}
