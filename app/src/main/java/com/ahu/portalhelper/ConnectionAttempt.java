package com.ahu.portalhelper;

/** Gates asynchronous Wi-Fi events: only this attempt's exact target may start authentication. */
public final class ConnectionAttempt {
    private long generation;
    private String target;
    private boolean waiting;

    public long begin(String ssid) {
        if (ssid == null || ssid.isEmpty()) throw new IllegalArgumentException("Missing SSID");
        target = ssid;
        waiting = true;
        return ++generation;
    }

    public boolean accept(long token, String ssid) {
        if (!isWaiting(token) || !target.equals(ssid)) return false;
        waiting = false;
        return true;
    }

    public boolean isWaiting(long token) { return waiting && generation == token; }
    public void cancel() { waiting = false; generation++; }
}
