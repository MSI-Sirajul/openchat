package com.msi.openchat.core.theme

enum class ThemeDomain {
    GLOBAL,
    HOME,
    CHAT,
    BUBBLES,
    PROFILE,
    WALLPAPER,
    SYSTEM_BARS,
    AI_STUDIO,
    COMPONENTS
}

interface ThemeAware {
    val themeDomains: Set<ThemeDomain>
        get() = ThemeDomain.values().toSet()

    fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>)
}

object ThemeDomainDiff {

    fun computeChangedDomains(
        oldConfig: ThemeConfig?,
        newConfig: ThemeConfig,
        oldResolved: ResolvedTheme?,
        newResolved: ResolvedTheme
    ): Set<ThemeDomain> {
        if (oldConfig == null || oldResolved == null) {
            return ThemeDomain.values().toSet()
        }

        val changed = mutableSetOf<ThemeDomain>()

        if (oldResolved.mode != newResolved.mode ||
            oldResolved.isDark != newResolved.isDark ||
            oldResolved.isAmoled != newResolved.isAmoled ||
            oldResolved.global != newResolved.global
        ) {
            changed.add(ThemeDomain.GLOBAL)
            changed.add(ThemeDomain.SYSTEM_BARS)
            changed.add(ThemeDomain.COMPONENTS)
        }

        if (oldResolved.home != newResolved.home) {
            changed.add(ThemeDomain.HOME)
            changed.add(ThemeDomain.SYSTEM_BARS)
        }

        if (oldResolved.chat != newResolved.chat) {
            changed.add(ThemeDomain.CHAT)
            changed.add(ThemeDomain.SYSTEM_BARS)
        }

        if (oldResolved.bubbles != newResolved.bubbles) {
            changed.add(ThemeDomain.BUBBLES)
        }

        if (oldResolved.profile != newResolved.profile) {
            changed.add(ThemeDomain.PROFILE)
            changed.add(ThemeDomain.SYSTEM_BARS)
        }

        if (oldResolved.global.wallpaper != newResolved.global.wallpaper ||
            oldResolved.chat.effectiveWallpaper != newResolved.chat.effectiveWallpaper ||
            oldConfig.chat.inheritGlobalBackground != newConfig.chat.inheritGlobalBackground
        ) {
            changed.add(ThemeDomain.WALLPAPER)
        }

        if (oldResolved.aiStudio != newResolved.aiStudio) {
            changed.add(ThemeDomain.AI_STUDIO)
        }

        if (oldResolved.components != newResolved.components) {
            changed.add(ThemeDomain.COMPONENTS)
        }

        if (oldResolved.glass != newResolved.glass) {
            changed.add(ThemeDomain.GLOBAL)
            changed.add(ThemeDomain.COMPONENTS)
            changed.add(ThemeDomain.WALLPAPER)
            changed.add(ThemeDomain.HOME)
            changed.add(ThemeDomain.CHAT)
            changed.add(ThemeDomain.PROFILE)
        }

        return if (changed.isEmpty() && oldResolved.configHash != newResolved.configHash) {
            ThemeDomain.values().toSet()
        } else {
            changed
        }
    }
}
