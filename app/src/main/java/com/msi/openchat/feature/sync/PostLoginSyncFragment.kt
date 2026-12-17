package com.msi.openchat.feature.sync

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentPostLoginSyncBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.sync.PostLoginSyncState
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.launch

class PostLoginSyncFragment : Fragment() {

    private var _binding: FragmentPostLoginSyncBinding? = null
    private val binding get() = _binding!!

    private var hasNotifiedCompletion = false
    private var latestAccentColor: Int? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPostLoginSyncBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupInsets()
        setupBackPressHandling()
        setupButtons()
        applyTheme(ServiceLocator.themeRuntime.resolvedTheme.value)
        observeSyncState()

        if (savedInstanceState == null) {
            val forceRefresh = arguments?.getBoolean(ARG_FORCE_REFRESH, true) ?: true
            startSync(forceRefresh)
        }
    }

    override fun onResume() {
        super.onResume()
        syncGearLottie(play = true)
    }

    override fun onPause() {
        AppMotion.pauseLottie(_binding?.lottieSyncGear)
        super.onPause()
    }

    private fun setupInsets() {
        val baseLeft = binding.rootPostLoginSync.paddingLeft
        val baseTop = binding.rootPostLoginSync.paddingTop
        val baseRight = binding.rootPostLoginSync.paddingRight
        val baseBottom = binding.rootPostLoginSync.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootPostLoginSync) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupBackPressHandling() {
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val state = ServiceLocator.userEnvironmentSyncManager.syncState.value
                    if (state is PostLoginSyncState.Failed) {
                        if (state.hasOfflineData) {
                            ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(state.userId)
                        } else {
                            requireActivity().finish()
                        }
                    }
                    // Otherwise stay on the loading state until patching finishes.
                }
            }
        )
    }

    private fun setupButtons() {
        binding.btnSyncRetry.setOnClickListener {
            startSync(forceRefresh = true)
        }
        binding.btnSyncOffline.setOnClickListener {
            val uid = resolveCurrentUserId()
            if (!uid.isNullOrBlank()) {
                ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(uid)
            }
        }
    }

    private fun resolveCurrentUserId(): String? {
        return ServiceLocator.sessionManager.getUserId()?.takeIf { it.isNotBlank() }
            ?: FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
    }

    private fun startSync(forceRefresh: Boolean) {
        val uid = resolveCurrentUserId()
        if (uid.isNullOrBlank()) {
            (activity as? MainActivity)?.navigateToAuth()
            return
        }
        hasNotifiedCompletion = false
        viewLifecycleOwner.lifecycleScope.launch {
            ServiceLocator.userEnvironmentSyncManager.syncUserEnvironment(
                userId = uid,
                forceRemoteRefresh = forceRefresh
            )
        }
    }

    private fun observeSyncState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        if (_binding != null) applyTheme(resolved)
                    }
                }
                launch {
                    ServiceLocator.userEnvironmentSyncManager.syncState.collect { state ->
                        when (state) {
                            is PostLoginSyncState.Idle -> {
                                binding.cardSyncProgress.visibility = View.VISIBLE
                                binding.cardSyncError.visibility = View.GONE
                                binding.textSyncStep.text = getString(R.string.sync_step_session)
                                binding.textSyncPercent.text = getString(R.string.sync_progress_percent, 10)
                                binding.progressSyncBar.setProgressCompat(10, true)
                                syncGearLottie(play = isResumed)
                            }
                            is PostLoginSyncState.Syncing -> {
                                binding.cardSyncProgress.visibility = View.VISIBLE
                                binding.cardSyncError.visibility = View.GONE
                                binding.textSyncStep.text = getString(state.statusResId)
                                val pct = state.progressPercent.coerceIn(0, 100)
                                binding.textSyncPercent.text = getString(R.string.sync_progress_percent, pct)
                                binding.progressSyncBar.setProgressCompat(pct, true)
                                syncGearLottie(play = isResumed)
                            }
                            is PostLoginSyncState.Completed -> {
                                binding.cardSyncProgress.visibility = View.VISIBLE
                                binding.cardSyncError.visibility = View.GONE
                                binding.textSyncStep.text = getString(R.string.sync_step_done)
                                binding.textSyncPercent.text = getString(R.string.sync_progress_percent, 100)
                                binding.progressSyncBar.setProgressCompat(100, true)
                                if (!hasNotifiedCompletion) {
                                    hasNotifiedCompletion = true
                                    (activity as? MainActivity)?.onUserEnvironmentSyncCompleted()
                                }
                            }
                            is PostLoginSyncState.Failed -> {
                                binding.cardSyncProgress.visibility = View.GONE
                                binding.cardSyncError.visibility = View.VISIBLE
                                AppMotion.pauseLottie(binding.lottieSyncGear)
                                binding.textSyncError.text = state.message.ifBlank {
                                    getString(R.string.sync_error_network)
                                }
                                binding.btnSyncOffline.visibility =
                                    if (state.hasOfflineData) View.VISIBLE else View.GONE
                            }
                        }
                    }
                }
            }
        }
    }

    private fun syncGearLottie(play: Boolean) {
        val b = _binding ?: return
        val accent = latestAccentColor ?: ServiceLocator.themeRuntime.resolvedTheme.value.global.primary
        b.imgSyncGearFallback.imageTintList = ColorStateList.valueOf(accent)
        AppMotion.bindEmptyStateLottie(
            lottieView = b.lottieSyncGear,
            fallbackView = b.imgSyncGearFallback,
            rawRes = R.raw.lottie_sync_gear,
            visible = true,
            accentColor = accent,
            playWhenVisible = play
        )
    }

    private fun applyTheme(resolved: ResolvedTheme) {
        val g = resolved.global
        val density = resources.displayMetrics.density
        latestAccentColor = g.primary

        // Clean background behind the sync UI with no boxed surface behind progress or gear icon.
        binding.rootPostLoginSync.setBackgroundColor(g.background)
        binding.cardSyncLogo.setBackgroundColor(Color.TRANSPARENT)
        binding.cardSyncProgress.setBackgroundColor(Color.TRANSPARENT)

        binding.textSyncTitle.setTextColor(g.primaryText)
        binding.textSyncSubtitle.setTextColor(g.secondaryText)
        binding.textSyncStep.setTextColor(g.secondaryText)
        binding.textSyncPercent.setTextColor(g.primary)
        binding.textSyncPercent.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 36 else 24))
        }

        binding.progressSyncBar.setIndicatorColor(g.primary)
        binding.progressSyncBar.trackColor = ColorUtils.setAlphaComponent(
            g.primary,
            if (resolved.isDark) 44 else 28
        )

        GlassEffectStyler.styleSurface(
            view = binding.cardSyncError,
            resolved = resolved,
            customBg = ColorUtils.setAlphaComponent(g.error, if (resolved.isDark) 28 else 16),
            customBorder = ColorUtils.setAlphaComponent(g.error, 90),
            cornerRadiusDp = 16f,
            strokeWidthDp = 1f,
            preserveExactBg = true
        )
        binding.textSyncErrorTitle.setTextColor(g.error)
        binding.textSyncError.setTextColor(g.secondaryText)
        binding.btnSyncRetry.backgroundTintList = ColorStateList.valueOf(g.primary)
        binding.btnSyncRetry.setTextColor(g.onPrimary)
        binding.btnSyncOffline.setTextColor(g.primary)

        syncGearLottie(play = isResumed)
    }

    override fun onDestroyView() {
        AppMotion.releaseLottie(_binding?.lottieSyncGear)
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_FORCE_REFRESH = "arg_force_refresh"

        fun newInstance(forceRefresh: Boolean = true): PostLoginSyncFragment {
            return PostLoginSyncFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_FORCE_REFRESH, forceRefresh)
                }
            }
        }
    }
}
