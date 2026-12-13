package com.mcphone.audio.loader;

import com.mcphone.audio.McphoneAudioBootstrap;
import net.minecraftforge.fml.common.Mod;

@Mod(McphoneAudioBootstrap.MOD_ID)
public final class McphoneAudioForge {
    public McphoneAudioForge() {
        McphoneAudioBootstrap.initClientIfPresent();
    }
}
