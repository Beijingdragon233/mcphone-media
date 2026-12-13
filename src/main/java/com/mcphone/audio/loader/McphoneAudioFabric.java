package com.mcphone.audio.loader;

import com.mcphone.audio.McphoneAudioBootstrap;
import net.fabricmc.api.ClientModInitializer;

public final class McphoneAudioFabric implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        McphoneAudioBootstrap.initClient();
    }
}
