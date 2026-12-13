package com.mcphone.media.loader;

import com.mcphone.media.McphoneMediaBootstrap;
import net.minecraftforge.fml.common.Mod;

@Mod("mcphonemedia")
public final class McphoneMediaForge {

    public McphoneMediaForge() {
        McphoneMediaBootstrap.initClient();
    }
}
