package com.mcphone.audio.loader;

import com.mcphone.audio.McphoneAudioBootstrap;
import net.neoforged.fml.common.Mod;

@Mod(McphoneAudioBootstrap.MOD_ID)
public final class McphoneAudioNeoForge {
    public McphoneAudioNeoForge() {
        McphoneAudioBootstrap.initClientIfPresent();
    }
}
