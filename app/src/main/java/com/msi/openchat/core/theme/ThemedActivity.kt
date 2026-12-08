package com.msi.openchat.core.theme

import android.content.res.Configuration
import android.os.Bundle
import androidx.annotation.CallSuper
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.motion.ThemeTransitionAnimator
import kotlinx.coroutines.launch

/**
 * Base Activity with automatic ThemeOverlay.OpenChat.Amoled support on cold start,
 * live reactive [ThemeRuntime] observation with smooth reveal/crossfade transitions,
 * and consistent activity open/close motion animations.
 */
abstract class ThemedActivity : AppCompatActivity(), ThemeAware {

    private var lastAppliedResolved: ResolvedTheme? = null

    /** Subclasses like modal dialogs/pickers can override to use [AppMotion.ActivityStyle.MODAL]. */
    protected open fun activityMotionStyle(): AppMotion.ActivityStyle =
        AppMotion.ActivityStyle.DEFAULT

    @CallSuper
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applySavedTheme(this)
        super.onCreate(savedInstanceState)

        ServiceLocator.initialize(applicationContext)
        if (ServiceLocator.themeManager.isAmoledMode(this)) {
            theme.applyStyle(R.style.ThemeOverlay_OpenChat_Amoled, true)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                    val currentConfig = ServiceLocator.themeRuntime.config.value
                    val previous = lastAppliedResolved
                    val changed = ThemeDomainDiff.computeChangedDomains(
                        oldConfig = currentConfig,
                        newConfig = currentConfig,
                        oldResolved = previous,
                        newResolved = resolved
                    )
                    lastAppliedResolved = resolved
                    if (changed.isNotEmpty()) {
                        val polarityChanged = previous != null &&
                            (previous.isDark != resolved.isDark || previous.isAmoled != resolved.isAmoled)
                        if (polarityChanged && !ThemeTransitionAnimator.isAnimating(this@ThemedActivity)) {
                            ThemeTransitionAnimator.animateAmbientThemeChange(
                                activity = this@ThemedActivity,
                                ringColor = resolved.global.primary
                            ) {
                                onThemeChanged(resolved, changed)
                            }
                        } else {
                            onThemeChanged(resolved, changed)
                        }
                    }
                }
            }
        }
    }

    @CallSuper
    override fun finish() {
        super.finish()
        AppMotion.applyActivityCloseTransition(this, activityMotionStyle())
    }

    @CallSuper
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ServiceLocator.themeRuntime.refreshForConfiguration(this)
    }
}
