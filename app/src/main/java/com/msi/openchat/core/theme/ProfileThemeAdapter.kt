package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.databinding.FragmentProfileBinding

object ProfileThemeAdapter {

    fun apply(binding: FragmentProfileBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val p = resolved.profile
        val density = binding.root.resources.displayMetrics.density
        val cardRadiusPx = p.cardCornerRadiusDp * density

        val hasCustomWallpaper = g.wallpaper.isCustom

        // 1. Screen Background + Decorative Waves (transparent over fixed global wallpaper)
        binding.root.setBackgroundColor(if (hasCustomWallpaper) Color.TRANSPARENT else p.screenBg)
        if (p.showHeaderWave && !hasCustomWallpaper) {
            binding.imgProfileHeaderWave.visibility = View.VISIBLE
            binding.imgProfileHeaderWave.setImageDrawable(
                ProfileHeaderWaveDrawable(
                    lightColor = p.headerWaveLight,
                    midColor = p.headerWaveMid,
                    baseColor = p.screenBg
                )
            )
            binding.imgProfileBottomWave.visibility = View.VISIBLE
            binding.imgProfileBottomWave.setImageDrawable(
                ProfileBottomWaveDrawable(
                    waveColor = ColorUtils.setAlphaComponent(p.headerWaveAccent, 90),
                    baseColor = p.screenBg
                )
            )
        } else {
            binding.imgProfileHeaderWave.visibility = View.GONE
            binding.imgProfileBottomWave.visibility = View.GONE
        }

        // 2. Top Bar Icons
        binding.btnBack.imageTintList = ColorStateList.valueOf(p.topBarIcon)
        binding.btnProfileMenu.imageTintList = ColorStateList.valueOf(p.topBarIcon)

        // 3. Avatar Ring & Camera Badge
        binding.imgProfileAvatar.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(p.avatarBg)
            setStroke((2.5f * density).toInt().coerceAtLeast(1), p.avatarRing)
        }
        val badgeInsetPx = (6f * density).toInt()
        val badgeOval = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(p.cameraBadgeBg)
            setStroke((2f * density).toInt().coerceAtLeast(1), p.avatarRing)
        }
        binding.btnChangePhoto.background = android.graphics.drawable.InsetDrawable(
            badgeOval,
            badgeInsetPx
        )
        binding.btnChangePhoto.imageTintList = ColorStateList.valueOf(p.cameraBadgeIcon)

        // 4. Identity Texts
        binding.txtProfileName.setTextColor(p.nameText)
        binding.txtProfileUsername.setTextColor(p.usernameText)
        binding.txtProfilePhotoHint.setTextColor(p.detailLabel)
        binding.txtProfileEditHeading.setTextColor(p.nameText)
        binding.txtProfileEditSubtitle.setTextColor(p.detailLabel)
        binding.txtProfileUnavailableTitle.setTextColor(p.nameText)
        binding.txtProfileUnavailableSubtitle.setTextColor(p.usernameText)

        // 5. Borderless Transparent List Sections (no background behind Name/Username/Bio/Status)
        listOf(
            binding.profileDetailsCard,
            binding.cardProfileEditForm,
            binding.cardProfileUnavailable
        ).forEach { section ->
            section.setBackgroundColor(Color.TRANSPARENT)
            section.outlineProvider = null
            section.clipToOutline = false
        }
        binding.viewProfileEditTopDivider.setBackgroundColor(ColorUtils.setAlphaComponent(p.divider, 150))

        // Style detail rows & internal hairline dividers
        styleDetailRow(binding.itemProfileName.root, p.detailIcon, p.detailLabel, p.detailValue)
        styleDetailRow(binding.itemProfileUsername.root, p.detailIcon, p.detailLabel, p.detailValue)
        styleDetailRow(binding.itemProfileEmail.root, p.detailIcon, p.detailLabel, p.detailValue)
        styleDetailRow(binding.itemProfileBio.root, p.detailIcon, p.detailLabel, p.detailValue)
        styleDetailRow(
            binding.itemProfileStatus.root,
            iconColor = null, // Status dot preserves online/offline semantic color
            labelColor = p.detailLabel,
            valueColor = null
        )

        val detailsContainers = listOfNotNull(
            binding.profileDetailsCard as? ViewGroup,
            (binding.profileDetailsCard as? ViewGroup)?.getChildAt(0) as? ViewGroup
        )
        detailsContainers.forEach { col ->
            for (i in 0 until col.childCount) {
                val child = col.getChildAt(i)
                if (child is com.google.android.material.divider.MaterialDivider) {
                    child.dividerColor = p.divider
                } else if (child.javaClass == View::class.java) {
                    child.setBackgroundColor(p.divider)
                }
            }
        }

        // Style Edit Form inputs
        val inputFill = if (hasCustomWallpaper) {
            GlassEffectStyler.computeGlassPanelColor(g.surface, resolved)
        } else {
            ColorUtils.setAlphaComponent(g.surfaceVariant, if (resolved.isDark) 150 else 190)
        }
        val inputStroke = ColorUtils.setAlphaComponent(p.divider, if (resolved.isDark) 190 else 210)
        val strokeStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(p.actionButtonBg, inputStroke)
        )
        listOf(
            binding.tilEditName,
            binding.tilEditUsername,
            binding.tilEditBio,
            binding.tilEditPhone
        ).forEach { til ->
            til.setBoxStrokeColorStateList(strokeStates)
            til.boxBackgroundColor = inputFill
            til.defaultHintTextColor = ColorStateList.valueOf(p.detailLabel)
            til.hintTextColor = ColorStateList.valueOf(p.actionButtonBg)
            til.setPrefixTextColor(ColorStateList.valueOf(p.detailLabel))
            til.setStartIconTintList(ColorStateList.valueOf(p.detailIcon))
            til.setCounterTextColor(ColorStateList.valueOf(p.detailLabel))
        }
        listOf(
            binding.etEditName,
            binding.etEditUsername,
            binding.etEditBio,
            binding.etEditPhone
        ).forEach { et ->
            et.setTextColor(p.detailValue)
            et.setHintTextColor(p.detailLabel)
        }

        // 6. Action Buttons
        binding.btnEditProfile.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 25f * density
            setColor(p.actionButtonBg)
        }
        binding.btnEditProfile.backgroundTintList = null
        binding.btnEditProfile.setTextColor(p.actionButtonText)
        binding.btnEditProfile.iconTint = ColorStateList.valueOf(p.actionButtonText)

        binding.btnProfileChat.backgroundTintList = ColorStateList.valueOf(p.actionButtonBg)
        binding.btnProfileChat.setTextColor(p.actionButtonText)
        binding.btnProfileChat.iconTint = ColorStateList.valueOf(p.actionButtonText)

        binding.btnProfileCall.backgroundTintList = ColorStateList.valueOf(g.online)
        val onOnline = ThemeResolver.suggestReadableOnColor(g.online)
        binding.btnProfileCall.setTextColor(onOnline)
        binding.btnProfileCall.iconTint = ColorStateList.valueOf(onOnline)

        binding.btnProfileAddFriend.backgroundTintList = ColorStateList.valueOf(p.actionButtonBg)
        binding.btnProfileAddFriend.setTextColor(p.actionButtonText)
        binding.btnProfileAddFriend.iconTint = ColorStateList.valueOf(p.actionButtonText)

        binding.btnCancelEdit.setTextColor(p.nameText)
        binding.btnCancelEdit.strokeColor = ColorStateList.valueOf(p.cardStroke)
    }

    private fun styleDetailRow(
        rowRoot: View,
        @ColorInt iconColor: Int?,
        @ColorInt labelColor: Int,
        @ColorInt valueColor: Int?
    ) {
        val row = rowRoot as? LinearLayout ?: return
        val iconView = row.getChildAt(0) as? ImageView
        if (iconView != null && iconColor != null) {
            iconView.imageTintList = ColorStateList.valueOf(iconColor)
        }
        val textCol = row.getChildAt(1) as? LinearLayout ?: return
        (textCol.getChildAt(0) as? TextView)?.setTextColor(labelColor)
        if (valueColor != null) {
            (textCol.getChildAt(1) as? TextView)?.setTextColor(valueColor)
        }
    }

    class ProfileHeaderWaveDrawable(
        @ColorInt private val lightColor: Int,
        @ColorInt private val midColor: Int,
        @ColorInt private val baseColor: Int
    ) : Drawable() {
        private val lightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lightColor }
        private val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = midColor }
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = baseColor }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val sx = w / 360f
            val sy = h / 300f

            // Light top fill
            canvas.drawRect(0f, 0f, w, h, lightPaint)

            // Mid organic wave
            path.reset()
            path.moveTo(0f, 70f * sy)
            path.cubicTo(85f * sx, 35f * sy, 145f * sx, 60f * sy, 220f * sx, 30f * sy)
            path.cubicTo(280f * sx, 5f * sy, 320f * sx, 20f * sy, 360f * sx, 0f)
            path.lineTo(360f * sx, 235f * sy)
            path.cubicTo(300f * sx, 270f * sy, 260f * sx, 260f * sy, 210f * sx, 230f * sy)
            path.cubicTo(150f * sx, 195f * sy, 90f * sx, 220f * sy, 0f, 265f * sy)
            path.close()
            canvas.drawPath(path, midPaint)

            // Seamless base blend into Profile screen background
            path.reset()
            path.moveTo(0f, 245f * sy)
            path.cubicTo(75f * sx, 205f * sy, 135f * sx, 205f * sy, 205f * sx, 230f * sy)
            path.cubicTo(270f * sx, 255f * sy, 310f * sx, 245f * sy, 360f * sx, 215f * sy)
            path.lineTo(360f * sx, 300f * sy)
            path.lineTo(0f, 300f * sy)
            path.close()
            canvas.drawPath(path, basePaint)
        }

        override fun setAlpha(alpha: Int) {
            lightPaint.alpha = alpha
            midPaint.alpha = alpha
            basePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            lightPaint.colorFilter = colorFilter
            midPaint.colorFilter = colorFilter
            basePaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    class ProfileBottomWaveDrawable(
        @ColorInt private val waveColor: Int,
        @ColorInt private val baseColor: Int
    ) : Drawable() {
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = waveColor }
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = baseColor }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return

            path.reset()
            path.moveTo(0f, h * 0.48f)
            path.cubicTo(w * 0.28f, h * 0.10f, w * 0.62f, h * 0.72f, w, h * 0.28f)
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.close()
            canvas.drawRect(0f, 0f, w, h, basePaint)
            canvas.drawPath(path, wavePaint)
        }

        override fun setAlpha(alpha: Int) {
            wavePaint.alpha = alpha
            basePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            wavePaint.colorFilter = colorFilter
            basePaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
