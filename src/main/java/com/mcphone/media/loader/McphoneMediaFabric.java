package com.mcphone.media.loader;

import com.mcphone.media.McphoneMediaBootstrap;
import net.fabricmc.api.ClientModInitializer;

public final class McphoneMediaFabric implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        McphoneMediaBootstrap.initClient();
    }
}
