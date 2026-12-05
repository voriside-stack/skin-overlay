package com.skinoverlay;

import net.fabricmc.api.ClientModInitializer;

public class SkinOverlayMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        SkinOverlay.init();
    }
}
