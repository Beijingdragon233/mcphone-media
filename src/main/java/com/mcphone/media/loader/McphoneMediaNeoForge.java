package com.mcphone.media.loader;

import com.mcphone.media.McphoneMediaBootstrap;
import net.neoforged.fml.common.Mod;

@Mod("mcphonemedia")
public final class McphoneMediaNeoForge {

    public McphoneMediaNeoForge() {
        McphoneMediaBootstrap.initClient();
    }
}
