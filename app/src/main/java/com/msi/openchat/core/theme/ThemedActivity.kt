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
import kotlinx.coroutines.launch

/**
 * Base Activity with automatic ThemeOverlay.OpenChat.Amoled support on cold start
 * and live reactive [ThemeRuntime] observation without needing Activity.recreate().
 */
abstract class ThemedActivity : AppCompatActivity(), ThemeAware {

    private var lastAppliedResolved: ResolvedTheme? = null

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
                    val changed = ThemeDomainDiff.computeChangedDomains(
                        oldConfig = currentConfig,
                        newConfig = currentConfig,
                        oldResolved = lastAppliedResolved,
                        newResolved = resolved
                    )
                    lastAppliedResolved = resolved
                    if (changed.isNotEmpty()) {
                        onThemeChanged(resolved, changed)
                    }
                }
            }
        }
    }

    @CallSuper
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ServiceLocator.themeRuntime.refreshForConfiguration(this)
    }
}
