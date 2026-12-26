package com.skystormer.skysmapshapes.plugin;

/** Applies the hooks into Xaero's world map only when it is installed. */
public final class XaeroMixinPlugin extends ModLoadedPlugin {
    public XaeroMixinPlugin() {
        super("xaeroworldmap");
    }
}
