package com.mcphone.audio.api;

import java.util.Objects;

/**
 * 全局音频焦点互斥管理器：
 * 当任意 MCphone 应用（音乐 App、在线阅读听书、播客等）申请焦点开播时，
 * 自动回调通知上一个占用焦点的应用执行暂停，避免多个音源同时出声打架。
 */
public final class AudioFocusManager {

    private static final AudioFocusManager INSTANCE = new AudioFocusManager();

    private String activeOwner = "";
    private Runnable activeLostCallback;

    private AudioFocusManager() {}

    public static AudioFocusManager get() {
        return INSTANCE;
    }

    /**
     * 申请音频焦点。若当前存在其他持有者，将在锁外触发其 {@code onFocusLost} 回调。
     */
    public void requestFocus(String ownerId, Runnable onFocusLost) {
        String id = ownerId == null ? "" : ownerId.trim();
        if (id.isEmpty()) return;
        Runnable toNotify = null;
        synchronized (this) {
            if (!activeOwner.isEmpty() && !Objects.equals(activeOwner, id)) {
                toNotify = activeLostCallback;
            }
            activeOwner = id;
            activeLostCallback = onFocusLost;
        }
        if (toNotify != null) {
            try {
                toNotify.run();
            } catch (Throwable ignored) {}
        }
    }

    /** 释放焦点（仅当调用方是当前持有者时生效）。 */
    public synchronized void abandonFocus(String ownerId) {
        if (ownerId == null) return;
        if (Objects.equals(activeOwner, ownerId.trim())) {
            activeOwner = "";
            activeLostCallback = null;
        }
    }

    public synchronized String activeOwner() {
        return activeOwner;
    }

    /** 供单元测试重置。 */
    public synchronized void clearForTest() {
        activeOwner = "";
        activeLostCallback = null;
    }
}
