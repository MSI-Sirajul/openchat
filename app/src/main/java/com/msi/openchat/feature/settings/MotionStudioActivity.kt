package com.msi.openchat.feature.settings

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ActivityMotionStudioBinding
import com.example.databinding.ItemLottiePreviewCardBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.motion.LottiePreviewItem
import com.msi.openchat.core.motion.MotionCatalog
import com.msi.openchat.core.motion.MotionConfig
import com.msi.openchat.core.motion.MotionPreferences
import com.msi.openchat.core.motion.MotionSpeed
import com.msi.openchat.core.motion.ThemeTransitionAnimator
import com.msi.openchat.core.motion.ThemeTransitionStyle
import com.msi.openchat.core.motion.TransitionPreset
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.SystemBarsThemeAdapter
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeDomain
import com.msi.openchat.core.theme.ThemedActivity

/**
 * Interactive Animations, Transitions & Lottie Motion Studio inside Settings.
 *
 * Lets users:
 * - Preview all 8 bundled Lottie vector JSON animations (play/pause, replay, theme tint)
 * - Live-test animated Dark / Light / System Default theme switching (Circular Reveal, Wave Ripple, Crossfade)
 * - Preview real XML opening & closing Activity/Fragment transitions on a dual-screen stage
 * - Configure speed (`0.75×`, `1.0×`, `1.25×`) and granular motion accessibility toggles
 */
class MotionStudioActivity : ThemedActivity() {

    private lateinit var binding: ActivityMotionStudioBinding
    private val mainHandler = Handler(Looper.getMainLooper())
    private var selectedLottieIndex = 0
    private var isHeroPlaying = true
    private var useThemeTint = true
    private var isSyncingControls = false
    private var currentResolved: ResolvedTheme? = null
    private lateinit var galleryAdapter: LottieGalleryAdapter

    private val pendingPreviewRunnables = mutableListOf<Runnable>()

    override val themeDomains: Set<ThemeDomain> = setOf(
        ThemeDomain.GLOBAL,
        ThemeDomain.COMPONENTS,
        ThemeDomain.SYSTEM_BARS
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMotionStudioBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupInsets()
        setupHeader()
        setupLottieGallery()
        setupThemeSwitchPreview()
        setupTransitionPreview()
        setupMotionControls()

        val initialResolved = ServiceLocator.themeRuntime.resolvedTheme.value
        currentResolved = initialResolved
        applyThemeChrome(initialResolved)
        bindHeroLottie(MotionCatalog.lottieItems[selectedLottieIndex], initialResolved)
        syncControlsFromConfig(MotionPreferences.getConfig(this), initialResolved)
        AppMotion.runStaggeredEntrance(binding.layoutMotionContent, maxAnimated = 10, stepDelayMs = 30L)
    }

    override fun onDestroy() {
        cancelScheduledTransitionPreview()
        super.onDestroy()
    }

    override fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
        currentResolved = resolvedTheme
        if (::binding.isInitialized) {
            applyThemeChrome(resolvedTheme)
            bindHeroLottie(MotionCatalog.lottieItems[selectedLottieIndex], resolvedTheme, restart = false)
            syncControlsFromConfig(MotionPreferences.getConfig(this), resolvedTheme)
            if (::galleryAdapter.isInitialized) {
                galleryAdapter.updateTheme(resolvedTheme, selectedLottieIndex, useThemeTint)
            }
        }
    }

    private fun setupInsets() {
        val basePadH = resources.getDimensionPixelSize(R.dimen.oc_page_padding_h)
        ViewCompat.setOnApplyWindowInsetsListener(binding.motionStudioRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.layoutMotionHeader.setPadding(bars.left, bars.top, bars.right, 0)
            binding.scrollMotionStudio.setPadding(bars.left, 0, bars.right, bars.bottom)
            binding.layoutMotionContent.setPadding(0, 0, 0, basePadH)
            insets
        }
        ViewCompat.requestApplyInsets(binding.motionStudioRoot)
    }

    private fun setupHeader() {
        binding.btnMotionBack.setOnClickListener { finish() }
        binding.btnMotionReset.setOnClickListener {
            val defaults = MotionPreferences.resetToDefaults(this)
            val resolved = currentResolved ?: ServiceLocator.themeRuntime.resolvedTheme.value
            useThemeTint = true
            isHeroPlaying = true
            AppMotion.animateLayoutChange(binding.layoutMotionContent)
            syncControlsFromConfig(defaults, resolved)
            bindHeroLottie(MotionCatalog.lottieItems[selectedLottieIndex], resolved, restart = true)
            galleryAdapter.updateTheme(resolved, selectedLottieIndex, useThemeTint)
            AppMotion.playSuccessCheckBurst(this)
            Toast.makeText(this, getString(R.string.motion_reset_toast), Toast.LENGTH_SHORT).show()
        }
        AppMotion.attachSpringPress(binding.btnMotionBack, binding.btnMotionReset)
    }

    private fun setupLottieGallery() {
        galleryAdapter = LottieGalleryAdapter(MotionCatalog.lottieItems) { index ->
            if (index == selectedLottieIndex) {
                replayHeroLottie()
                return@LottieGalleryAdapter
            }
            selectedLottieIndex = index
            val resolved = currentResolved ?: ServiceLocator.themeRuntime.resolvedTheme.value
            val item = MotionCatalog.lottieItems[index]
            isHeroPlaying = true
            bindHeroLottie(item, resolved, restart = true)
            AppMotion.animateSectionSwap(binding.lottieHeroStage)
            galleryAdapter.updateTheme(resolved, selectedLottieIndex, useThemeTint)
        }
        binding.recyclerLottieGallery.apply {
            layoutManager = LinearLayoutManager(this@MotionStudioActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = galleryAdapter
        }

        binding.btnLottiePlayPause.setOnClickListener {
            if (isHeroPlaying) {
                binding.lottieHeroStage.pauseAnimation()
                isHeroPlaying = false
            } else {
                binding.lottieHeroStage.resumeAnimation()
                isHeroPlaying = true
            }
            updatePlayPauseButton()
        }

        binding.btnLottieReplay.setOnClickListener {
            replayHeroLottie()
        }

        binding.btnLottieTint.setOnClickListener {
            useThemeTint = !useThemeTint
            val resolved = currentResolved ?: ServiceLocator.themeRuntime.resolvedTheme.value
            val item = MotionCatalog.lottieItems[selectedLottieIndex]
            val tint = if (useThemeTint && item.tintable) resolved.global.primary else null
            AppMotion.applyLottieTint(binding.lottieHeroStage, tint)
            updateTintButton(item)
            galleryAdapter.updateTheme(resolved, selectedLottieIndex, useThemeTint)
        }

        AppMotion.attachSpringPress(
            binding.btnLottiePlayPause,
            binding.btnLottieReplay,
            binding.btnLottieTint
        )
    }

    private fun replayHeroLottie() {
        isHeroPlaying = true
        binding.lottieHeroStage.progress = 0f
        binding.lottieHeroStage.playAnimation()
        updatePlayPauseButton()
    }

    private fun bindHeroLottie(
        item: LottiePreviewItem,
        resolved: ResolvedTheme,
        restart: Boolean = true
    ) {
        binding.textHeroLottieTag.text = item.usageTag
        binding.textHeroLottieTitle.text = item.title
        binding.textHeroLottieSubtitle.text = item.subtitle
        val tintColor = if (useThemeTint && item.tintable) resolved.global.primary else null
        if (restart) {
            AppMotion.setupLottie(
                lottieView = binding.lottieHeroStage,
                rawRes = item.rawRes,
                loop = item.loopByDefault,
                accentColor = tintColor,
                forcePlay = true
            )
            if (!isHeroPlaying) {
                binding.lottieHeroStage.pauseAnimation()
            }
        } else {
            AppMotion.applyLottieTint(binding.lottieHeroStage, tintColor)
            binding.lottieHeroStage.speed = MotionPreferences.getConfig(this).speed.lottieSpeed
        }
        updatePlayPauseButton()
        updateTintButton(item)
    }

    private fun updatePlayPauseButton() {
        binding.btnLottiePlayPause.text = getString(
            if (isHeroPlaying) R.string.motion_pause else R.string.motion_play
        )
        binding.btnLottiePlayPause.setIconResource(
            if (isHeroPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_24
        )
    }

    private fun updateTintButton(item: LottiePreviewItem) {
        binding.btnLottieTint.isEnabled = item.tintable
        binding.btnLottieTint.alpha = if (item.tintable) 1f else 0.55f
        binding.btnLottieTint.text = getString(
            if (useThemeTint && item.tintable) R.string.motion_tint_theme else R.string.motion_tint_original
        )
    }

    private fun setupThemeSwitchPreview() {
        val bindModeClick = { view: View, mode: AppThemeMode ->
            AppMotion.attachSpringPress(view)
            view.setOnClickListener { clicked ->
                val resolved = currentResolved ?: ServiceLocator.themeRuntime.resolvedTheme.value
                ThemeTransitionAnimator.animateThemeChange(
                    activity = this,
                    anchorView = clicked,
                    ringColor = resolved.global.primary
                ) {
                    val updated = ServiceLocator.themeRuntime.config.value.copy(mode = mode)
                    ServiceLocator.themeRuntime.applyConfig(updated)
                }
            }
        }
        bindModeClick(binding.btnPreviewModeSystem, AppThemeMode.SYSTEM)
        bindModeClick(binding.btnPreviewModeLight, AppThemeMode.LIGHT)
        bindModeClick(binding.btnPreviewModeDark, AppThemeMode.DARK)
    }

    private fun setupTransitionPreview() {
        AppMotion.attachSpringPress(binding.btnPreviewTransitionReplay)
        binding.btnPreviewTransitionReplay.setOnClickListener {
            playDualScreenTransitionPreview(MotionPreferences.getConfig(this).transitionPreset)
        }
    }

    private fun cancelScheduledTransitionPreview() {
        pendingPreviewRunnables.forEach { mainHandler.removeCallbacks(it) }
        pendingPreviewRunnables.clear()
        if (::binding.isInitialized) {
            binding.cardPreviewScreenA.clearAnimation()
            binding.cardPreviewScreenB.clearAnimation()
            binding.cardPreviewScreenA.visibility = View.VISIBLE
            binding.cardPreviewScreenB.visibility = View.INVISIBLE
        }
    }

    private fun playDualScreenTransitionPreview(preset: TransitionPreset) {
        cancelScheduledTransitionPreview()
        val quad = AppMotion.resolveQuadForPreset(preset)
        val screenA = binding.cardPreviewScreenA
        val screenB = binding.cardPreviewScreenB
        if (quad.enter == 0 || quad.exit == 0) {
            screenA.visibility = View.INVISIBLE
            screenB.visibility = View.VISIBLE
            val reset = Runnable {
                screenB.visibility = View.INVISIBLE
                screenA.visibility = View.VISIBLE
            }
            pendingPreviewRunnables.add(reset)
            mainHandler.postDelayed(reset, 520L)
            return
        }

        val speedMult = MotionPreferences.getConfig(this).speed.durationMultiplier
        try {
            val enterAnim = AnimationUtils.loadAnimation(this, quad.enter).apply {
                duration = (duration * speedMult).toLong().coerceAtLeast(100L)
            }
            val exitAnim = AnimationUtils.loadAnimation(this, quad.exit).apply {
                duration = (duration * speedMult).toLong().coerceAtLeast(100L)
            }
            screenA.visibility = View.VISIBLE
            screenB.visibility = View.VISIBLE
            screenA.startAnimation(exitAnim)
            screenB.startAnimation(enterAnim)

            val hideA = Runnable { screenA.visibility = View.INVISIBLE }
            val popBack = Runnable {
                try {
                    val popEnter = AnimationUtils.loadAnimation(this, quad.popEnter).apply {
                        duration = (duration * speedMult).toLong().coerceAtLeast(100L)
                    }
                    val popExit = AnimationUtils.loadAnimation(this, quad.popExit).apply {
                        duration = (duration * speedMult).toLong().coerceAtLeast(100L)
                    }
                    screenA.visibility = View.VISIBLE
                    screenB.visibility = View.VISIBLE
                    screenA.startAnimation(popEnter)
                    screenB.startAnimation(popExit)
                    val finishHideB = Runnable { screenB.visibility = View.INVISIBLE }
                    pendingPreviewRunnables.add(finishHideB)
                    mainHandler.postDelayed(finishHideB, popExit.duration + 30L)
                } catch (_: Throwable) {
                    screenB.visibility = View.INVISIBLE
                    screenA.visibility = View.VISIBLE
                }
            }
            pendingPreviewRunnables.add(hideA)
            pendingPreviewRunnables.add(popBack)
            mainHandler.postDelayed(hideA, exitAnim.duration)
            mainHandler.postDelayed(popBack, enterAnim.duration + 460L)
        } catch (_: Throwable) {
            screenB.visibility = View.INVISIBLE
            screenA.visibility = View.VISIBLE
        }
    }

    private fun setupMotionControls() {
        val bindSpeed = { btn: View, speed: MotionSpeed ->
            AppMotion.attachSpringPress(btn)
            btn.setOnClickListener {
                val updated = MotionPreferences.update(this) { it.copy(speed = speed) }
                val resolved = currentResolved ?: ServiceLocator.themeRuntime.resolvedTheme.value
                syncControlsFromConfig(updated, resolved)
                binding.lottieHeroStage.speed = speed.lottieSpeed
                galleryAdapter.updateTheme(resolved, selectedLottieIndex, useThemeTint)
            }
        }
        bindSpeed(binding.btnSpeedFast, MotionSpeed.FAST)
        bindSpeed(binding.btnSpeedNormal, MotionSpeed.NORMAL)
        bindSpeed(binding.btnSpeedRelaxed, MotionSpeed.RELAXED)

        binding.switchMotionMaster.setOnCheckedChangeListener { _, checked ->
            if (isSyncingControls) return@setOnCheckedChangeListener
            val updated = MotionPreferences.update(this) { it.copy(masterEnabled = checked) }
            syncControlsFromConfig(updated, currentResolved ?: ServiceLocator.themeRuntime.resolvedTheme.value)
        }
        binding.switchMotionLayout.setOnCheckedChangeListener { _, checked ->
            if (isSyncingControls) return@setOnCheckedChangeListener
            MotionPreferences.update(this) { it.copy(layoutAnimationsEnabled = checked) }
        }
        binding.switchMotionPress.setOnCheckedChangeListener { _, checked ->
            if (isSyncingControls) return@setOnCheckedChangeListener
            MotionPreferences.update(this) { it.copy(pressFeedbackEnabled = checked) }
        }
        binding.switchMotionLottie.setOnCheckedChangeListener { _, checked ->
            if (isSyncingControls) return@setOnCheckedChangeListener
            MotionPreferences.update(this) { it.copy(lottieEnabled = checked) }
        }
        binding.switchMotionStagger.setOnCheckedChangeListener { _, checked ->
            if (isSyncingControls) return@setOnCheckedChangeListener
            MotionPreferences.update(this) { it.copy(listStaggerEnabled = checked) }
        }
    }

    private fun syncControlsFromConfig(cfg: MotionConfig, resolved: ResolvedTheme) {
        isSyncingControls = true
        binding.switchMotionMaster.isChecked = cfg.masterEnabled
        binding.switchMotionLayout.isChecked = cfg.layoutAnimationsEnabled
        binding.switchMotionPress.isChecked = cfg.pressFeedbackEnabled
        binding.switchMotionLottie.isChecked = cfg.lottieEnabled
        binding.switchMotionStagger.isChecked = cfg.listStaggerEnabled
        val subEnabled = cfg.masterEnabled
        binding.switchMotionLayout.isEnabled = subEnabled
        binding.switchMotionPress.isEnabled = subEnabled
        binding.switchMotionLottie.isEnabled = subEnabled
        binding.switchMotionStagger.isEnabled = subEnabled
        isSyncingControls = false

        val g = resolved.global
        val activeMode = ServiceLocator.themeRuntime.config.value.mode
        styleModeTile(binding.btnPreviewModeSystem, binding.iconPreviewModeSystem, binding.labelPreviewModeSystem, activeMode == AppThemeMode.SYSTEM, resolved)
        styleModeTile(binding.btnPreviewModeLight, binding.iconPreviewModeLight, binding.labelPreviewModeLight, activeMode == AppThemeMode.LIGHT, resolved)
        styleModeTile(binding.btnPreviewModeDark, binding.iconPreviewModeDark, binding.labelPreviewModeDark, activeMode == AppThemeMode.DARK, resolved)

        styleSpeedButton(binding.btnSpeedFast, cfg.speed == MotionSpeed.FAST, resolved)
        styleSpeedButton(binding.btnSpeedNormal, cfg.speed == MotionSpeed.NORMAL, resolved)
        styleSpeedButton(binding.btnSpeedRelaxed, cfg.speed == MotionSpeed.RELAXED, resolved)

        rebuildSelectableRows(
            container = binding.containerThemeTransitionStyles,
            items = ThemeTransitionStyle.entries,
            selectedItem = cfg.themeTransitionStyle,
            titleOf = { it.displayName },
            subtitleOf = { it.shortSummary },
            resolved = resolved
        ) { chosen ->
            val updated = MotionPreferences.update(this) { it.copy(themeTransitionStyle = chosen) }
            syncControlsFromConfig(updated, currentResolved ?: resolved)
            // Briefly preview the chosen style right on the screen if not instant
            if (chosen != ThemeTransitionStyle.INSTANT) {
                ThemeTransitionAnimator.animateThemeChange(
                    activity = this,
                    anchorView = binding.containerThemeTransitionStyles,
                    styleOverride = chosen,
                    ringColor = g.primary
                ) {}
            }
        }

        rebuildSelectableRows(
            container = binding.containerTransitionPresets,
            items = TransitionPreset.entries,
            selectedItem = cfg.transitionPreset,
            titleOf = { it.displayName },
            subtitleOf = { it.shortSummary },
            resolved = resolved
        ) { chosen ->
            val updated = MotionPreferences.update(this) { it.copy(transitionPreset = chosen) }
            syncControlsFromConfig(updated, currentResolved ?: resolved)
            playDualScreenTransitionPreview(chosen)
        }
    }

    private fun <T> rebuildSelectableRows(
        container: LinearLayout,
        items: List<T>,
        selectedItem: T,
        titleOf: (T) -> String,
        subtitleOf: (T) -> String,
        resolved: ResolvedTheme,
        onSelect: (T) -> Unit
    ) {
        val g = resolved.global
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (10 * density).toInt()
        val gap = (6 * density).toInt()
        container.removeAllViews()

        items.forEachIndexed { index, item ->
            val selected = item == selectedItem
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (54 * density).toInt()
                isClickable = true
                isFocusable = true
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index < items.lastIndex) bottomMargin = gap
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * density
                    if (selected) {
                        setColor(ColorUtils.setAlphaComponent(g.primary, 26))
                        setStroke((1.2f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.primary, 130))
                    } else {
                        setColor(ColorUtils.setAlphaComponent(g.surfaceVariant, 135))
                        setStroke((0.8f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.divider, 110))
                    }
                }
                setOnClickListener { onSelect(item) }
            }
            AppMotion.attachSpringPress(row)

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (10 * density).toInt()
                }
            }
            val titleTv = TextView(this).apply {
                text = titleOf(item)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (selected) g.primary else g.primaryText)
            }
            val subTv = TextView(this).apply {
                text = subtitleOf(item)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(g.secondaryText)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (2 * density).toInt() }
            }
            textCol.addView(titleTv)
            textCol.addView(subTv)

            val dotSize = (20 * density).toInt()
            val indicator = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (selected) {
                        setColor(g.primary)
                        setStroke((3 * density).toInt(), ColorUtils.setAlphaComponent(g.primary, 60))
                    } else {
                        setColor(Color.TRANSPARENT)
                        setStroke((1.5f * density).toInt().coerceAtLeast(1), g.secondaryText)
                    }
                }
            }

            row.addView(textCol)
            row.addView(indicator)
            container.addView(row)
        }
    }

    private fun styleModeTile(
        card: com.google.android.material.card.MaterialCardView,
        icon: ImageView,
        label: TextView,
        selected: Boolean,
        resolved: ResolvedTheme
    ) {
        val g = resolved.global
        val strokePx = (1f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        card.setCardBackgroundColor(if (selected) g.primary else g.surfaceVariant)
        card.strokeWidth = if (selected) 0 else strokePx
        card.strokeColor = if (selected) g.primary else g.divider
        icon.imageTintList = ColorStateList.valueOf(if (selected) g.onPrimary else g.secondaryText)
        label.setTextColor(if (selected) g.onPrimary else g.primaryText)
    }

    private fun styleSpeedButton(
        button: com.google.android.material.button.MaterialButton,
        selected: Boolean,
        resolved: ResolvedTheme
    ) {
        val g = resolved.global
        val strokePx = (1f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        if (selected) {
            button.backgroundTintList = ColorStateList.valueOf(g.primary)
            button.setTextColor(g.onPrimary)
            button.strokeWidth = 0
        } else {
            button.backgroundTintList = ColorStateList.valueOf(g.surfaceVariant)
            button.setTextColor(g.primaryText)
            button.strokeWidth = strokePx
            button.strokeColor = ColorStateList.valueOf(g.divider)
        }
    }

    private fun applyThemeChrome(resolved: ResolvedTheme) {
        val g = resolved.global
        val cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD)
        val tonal = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
        val density = resources.displayMetrics.density
        val cardRadius = cardTheme.cornerRadiusDp.coerceIn(18f, 24f) * density

        SystemBarsThemeAdapter.apply(
            activity = this,
            rootView = binding.motionStudioRoot,
            statusBarColor = g.surface,
            navigationBarColor = g.background
        )
        binding.motionStudioRoot.setBackgroundColor(g.background)
        binding.layoutMotionHeader.setBackgroundColor(g.surface)
        binding.viewMotionToolbarDivider.setBackgroundColor(g.divider)
        binding.btnMotionBack.imageTintList = ColorStateList.valueOf(g.primaryText)
        binding.textMotionToolbarTitle.setTextColor(g.primaryText)
        binding.btnMotionReset.setTextColor(g.primary)

        listOf(
            binding.textMotionHeaderLottie,
            binding.textMotionHeaderTheme,
            binding.textMotionHeaderTransitions,
            binding.textMotionHeaderControls
        ).forEach { it.setTextColor(g.secondaryText) }

        listOf(
            binding.cardLottieHero,
            binding.cardThemeRevealSection,
            binding.cardTransitionSection,
            binding.cardMotionControls
        ).forEach { card ->
            card.setCardBackgroundColor(cardTheme.backgroundColor)
            card.strokeColor = cardTheme.borderColor
            card.radius = cardRadius
        }

        // Hero stage rounded soft backdrop
        binding.layoutLottieStageBg.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(ColorUtils.setAlphaComponent(g.primary, if (resolved.isAmoled) 22 else 18))
            setStroke((1f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.primary, 48))
        }
        binding.textHeroLottieTag.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(ColorUtils.setAlphaComponent(g.primary, 28))
        }
        binding.textHeroLottieTag.setTextColor(g.primary)
        binding.textHeroLottieTitle.setTextColor(cardTheme.textColor)
        binding.textHeroLottieSubtitle.setTextColor(cardTheme.secondaryTextColor)

        listOf(binding.btnLottiePlayPause, binding.btnLottieReplay, binding.btnPreviewTransitionReplay).forEach { btn ->
            btn.backgroundTintList = ColorStateList.valueOf(tonal.backgroundColor)
            btn.setTextColor(tonal.textColor)
            btn.iconTint = ColorStateList.valueOf(tonal.textColor)
        }
        binding.btnLottieTint.setTextColor(g.primary)
        binding.btnLottieTint.strokeColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.primary, 110))

        // Theme switch & transition preview cards
        binding.textThemeRevealHint.setTextColor(cardTheme.secondaryTextColor)
        binding.layoutTransitionStage.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(g.background)
            setStroke((1f * density).toInt().coerceAtLeast(1), g.divider)
        }
        binding.cardPreviewScreenA.setCardBackgroundColor(g.surfaceVariant)
        binding.cardPreviewScreenA.strokeColor = g.divider
        binding.textPreviewScreenATitle.setTextColor(g.primaryText)
        val pillBgA = GradientDrawable().apply {
            cornerRadius = 99f * density
            setColor(ColorUtils.setAlphaComponent(g.secondaryText, 72))
        }
        binding.barPreviewA1.background = pillBgA
        binding.barPreviewA2.background = pillBgA.constantState?.newDrawable()?.mutate()

        binding.cardPreviewScreenB.setCardBackgroundColor(g.surface)
        binding.cardPreviewScreenB.strokeColor = g.primary
        binding.textPreviewScreenBTitle.setTextColor(g.primary)
        binding.barPreviewB1.background = GradientDrawable().apply {
            cornerRadius = 99f * density
            setColor(g.surfaceVariant)
        }
        binding.barPreviewB2.background = GradientDrawable().apply {
            cornerRadius = 99f * density
            setColor(g.primary)
        }

        // Control labels & dividers
        binding.textMotionSpeedLabel.setTextColor(cardTheme.textColor)
        binding.dividerMotion1.setBackgroundColor(g.divider)
        listOf(
            binding.textToggleMasterTitle,
            binding.textToggleLayoutTitle,
            binding.textTogglePressTitle,
            binding.textToggleLottieTitle,
            binding.textToggleStaggerTitle
        ).forEach { it.setTextColor(cardTheme.textColor) }
        listOf(
            binding.textToggleMasterDesc,
            binding.textToggleLayoutDesc,
            binding.textTogglePressDesc,
            binding.textToggleLottieDesc,
            binding.textToggleStaggerDesc
        ).forEach { it.setTextColor(cardTheme.secondaryTextColor) }

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val thumbTint = ColorStateList(states, intArrayOf(g.onPrimary, g.secondaryText))
        val trackTint = ColorStateList(states, intArrayOf(g.primary, ColorUtils.setAlphaComponent(g.surfaceVariant, 220)))
        val decoTint = ColorStateList(states, intArrayOf(g.primary, g.divider))
        listOf(
            binding.switchMotionMaster,
            binding.switchMotionLayout,
            binding.switchMotionPress,
            binding.switchMotionLottie,
            binding.switchMotionStagger
        ).forEach { sw ->
            sw.thumbTintList = thumbTint
            sw.trackTintList = trackTint
            sw.trackDecorationTintList = decoTint
        }

        if (::galleryAdapter.isInitialized) {
            galleryAdapter.updateTheme(resolved, selectedLottieIndex, useThemeTint)
        }
    }

    private class LottieGalleryAdapter(
        private val items: List<LottiePreviewItem>,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<LottieGalleryAdapter.Holder>() {

        private var resolved: ResolvedTheme? = null
        private var selectedIndex: Int = 0
        private var useTint: Boolean = true

        fun updateTheme(resolved: ResolvedTheme, selectedIndex: Int, useTint: Boolean) {
            this.resolved = resolved
            this.selectedIndex = selectedIndex
            this.useTint = useTint
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemLottiePreviewCardBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return Holder(binding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val res = resolved ?: ServiceLocator.themeRuntime.resolvedTheme.value
            val g = res.global
            val cardTheme = res.component(ThemeConfig.COMPONENT_CARD)
            val selected = position == selectedIndex
            val density = holder.binding.root.resources.displayMetrics.density

            holder.binding.cardLottieItem.setCardBackgroundColor(
                if (selected) ColorUtils.setAlphaComponent(g.primary, 24) else cardTheme.backgroundColor
            )
            holder.binding.cardLottieItem.strokeColor = if (selected) g.primary else cardTheme.borderColor
            holder.binding.cardLottieItem.strokeWidth =
                ((if (selected) 1.6f else 1f) * density).toInt().coerceAtLeast(1)

            holder.binding.layoutLottieThumbBg.backgroundTintList = ColorStateList.valueOf(
                if (selected) ColorUtils.setAlphaComponent(g.primary, 34) else g.surfaceVariant
            )
            holder.binding.textLottieItemTitle.text = item.title
            holder.binding.textLottieItemTitle.setTextColor(if (selected) g.primary else cardTheme.textColor)
            holder.binding.textLottieItemTag.text = item.usageTag
            holder.binding.textLottieItemTag.setTextColor(cardTheme.secondaryTextColor)

            val tint = if (useTint && item.tintable) g.primary else null
            AppMotion.setupLottie(
                lottieView = holder.binding.lottieItemThumb,
                rawRes = item.rawRes,
                loop = true,
                accentColor = tint,
                forcePlay = true
            )

            AppMotion.attachSpringPress(holder.binding.cardLottieItem)
            holder.binding.cardLottieItem.setOnClickListener {
                onClick(holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position)
            }
        }

        override fun getItemCount(): Int = items.size

        class Holder(val binding: ItemLottiePreviewCardBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
