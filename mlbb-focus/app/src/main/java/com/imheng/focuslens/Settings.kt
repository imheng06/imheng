package com.imheng.focuslens

/** What the picture should look like. Shared between threads, so every field is volatile. */
class Settings {
    /** Blur sigma in pixels of a 1080-pixel-high picture. */
    @Volatile var blur = 11f
    /** Paint the map in large plain areas, like very low graphics, instead of blurring it. */
    @Volatile var flat = false
    /** Always keep the standard match HUD positions sharp. Only used for wide pictures. */
    @Volatile var hudZones = true
    /** Position of the before/after line, 0 = effect everywhere, 1 = original everywhere. */
    @Volatile var split = 0f
    /** Tint everything that is detected as foreground. */
    @Volatile var showMask = false
}
