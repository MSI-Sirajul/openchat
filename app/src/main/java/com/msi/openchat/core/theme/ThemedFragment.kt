package com.msi.openchat.core.theme

import android.os.Bundle
import android.view.View
import androidx.annotation.CallSuper
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.msi.openchat.core.di.ServiceLocator
import kotlinx.coroutines.launch

/**
 * Base Fragment helper that subscribes to [ThemeRuntime.resolvedTheme] during view lifecycle
 * STARTED state and dispatches dirty [ThemeDomain] updates to [onThemeChanged].
 */
abstract class ThemedFragment : Fragment(), ThemeAware {

    private var lastAppliedResolved: ResolvedTheme? = null

    @CallSuper
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        lastAppliedResolved = null
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                    val cfg = ServiceLocator.themeRuntime.config.value
                    val changed = ThemeDomainDiff.computeChangedDomains(
                        oldConfig = cfg,
                        newConfig = cfg,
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
}
