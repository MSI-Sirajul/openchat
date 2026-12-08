package com.msi.openchat.feature.sync

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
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
import com.msi.openchat.core.sync.PostLoginSyncState
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.launch

class PostLoginSyncFragment : Fragment() {

    private var _binding: FragmentPostLoginSyncBinding? = null
    private val binding get() = _binding!!

    private var hasNotifiedCompletion = false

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
        com.msi.openchat.core.motion.AppMotion.setupLottie(
            lottieView = binding.lottieSyncOrb,
            rawRes = R.raw.lottie_sync_loading,
            loop = true,
            accentColor = ServiceLocator.themeRuntime.resolvedTheme.value.global.primary
        )
        com.msi.openchat.core.motion.AppMotion.runStaggeredEntrance(binding.layoutSyncCenter, maxAnimated = 5)
        observeSyncState()

        if (savedInstanceState == null) {
            val forceRefresh = arguments?.getBoolean(ARG_FORCE_REFRESH, true) ?: true
            startSync(forceRefresh)
        }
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
                            }
                            is PostLoginSyncState.Syncing -> {
                                binding.cardSyncProgress.visibility = View.VISIBLE
                                binding.cardSyncError.visibility = View.GONE
                                binding.textSyncStep.text = getString(state.statusResId)
                                val pct = state.progressPercent.coerceIn(0, 100)
                                binding.textSyncPercent.text = getString(R.string.sync_progress_percent, pct)
                                binding.progressSyncBar.setProgressCompat(pct, true)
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

    private fun applyTheme(resolved: ResolvedTheme) {
        val g = resolved.global
        val hasWallpaper = g.wallpaper.toAppBackgroundConfig().isCustom
        binding.rootPostLoginSync.setBackgroundColor(if (hasWallpaper) Color.TRANSPARENT else g.background)
        binding.textSyncTitle.setTextColor(g.primaryText)
        binding.textSyncSubtitle.setTextColor(g.secondaryText)
        binding.textSyncStep.setTextColor(g.primaryText)
        binding.textSyncPercent.setTextColor(g.primary)
    }

    override fun onDestroyView() {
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
