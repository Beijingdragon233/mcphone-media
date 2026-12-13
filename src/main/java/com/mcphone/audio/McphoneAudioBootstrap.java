package com.mcphone.audio;

import com.mcphone.audio.api.McphoneAudioApi;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Loader-agnostic bootstrap for mcphone-audio (Fabric / NeoForge / Forge).
 */
public final class McphoneAudioBootstrap {

    public static final String MOD_ID = "mcphoneaudio";
    public static final Logger LOGGER = Logger.getLogger(MOD_ID);
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);

    private McphoneAudioBootstrap() {}

    public static void initClient() {
        if (!INITIALIZED.compareAndSet(false, true)) return;
        McphoneAudioApi.ensureInitialized();
        LOGGER.info("[mcphone-audio] Initialized universal pure-Java audio library: " + McphoneAudioApi.supportedFormatNames());
    }

    public static void initClientIfPresent() {
        initClient();
    }
}
