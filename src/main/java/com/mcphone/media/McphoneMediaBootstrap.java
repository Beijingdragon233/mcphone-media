package com.mcphone.media;

import com.mcphone.media.api.McphoneMediaApi;

/**
 * 跨 Loader 统一初始化入口。
 */
public final class McphoneMediaBootstrap {

    private static volatile boolean initialized;

    private McphoneMediaBootstrap() {}

    public static void initClient() {
        if (initialized) return;
        initialized = true;
        McphoneMediaApi.ensureInitialized();
    }
}
