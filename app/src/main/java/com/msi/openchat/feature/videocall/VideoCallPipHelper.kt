package com.msi.openchat.feature.videocall

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.util.Rational
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.example.R
import com.msi.openchat.core.common.Constants

/**
 * Shared Picture-in-Picture configuration helper for video call Activities.
 * Dynamically adapts aspect ratio to device orientation (9:16 portrait, 16:9 landscape),
 * anchors sourceRectHint to remoteVideoView, enables API 31+ seamless auto-enter PiP,
 * and configures isolated RemoteActions routed via VideoCallActionReceiver.
 */
object VideoCallPipHelper {
    private const val TAG = "OpenChat_VideoPip"

    val PORTRAIT_ASPECT_RATIO: Rational = Rational(9, 16)
    val LANDSCAPE_ASPECT_RATIO: Rational = Rational(16, 9)

    fun computeAspectRatio(isPortrait: Boolean): Rational {
        return if (isPortrait) PORTRAIT_ASPECT_RATIO else LANDSCAPE_ASPECT_RATIO
    }

    fun computeAspectRatio(context: Context): Rational {
        val orientation = context.resources.configuration.orientation
        val isPortrait = when (orientation) {
            Configuration.ORIENTATION_PORTRAIT -> true
            Configuration.ORIENTATION_LANDSCAPE -> false
            else -> {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
                    val bounds = wm.currentWindowMetrics.bounds
                    bounds.height() >= bounds.width()
                } else {
                    @Suppress("DEPRECATION")
                    val size = Point().also { wm?.defaultDisplay?.getSize(it) }
                    if (size.x > 0 && size.y > 0) {
                        size.y >= size.x
                    } else {
                        val dm = context.resources.displayMetrics
                        dm.heightPixels >= dm.widthPixels
                    }
                }
            }
        }
        return computeAspectRatio(isPortrait)
    }

    fun buildParams(
        context: Context,
        remoteVideoView: View,
        isMuted: Boolean,
        autoEnterEnabled: Boolean = false
    ): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return buildParamsO(context, remoteVideoView, isMuted, autoEnterEnabled)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildParamsO(
        context: Context,
        remoteVideoView: View,
        isMuted: Boolean,
        autoEnterEnabled: Boolean
    ): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(computeAspectRatio(context))

        val sourceRect = Rect()
        if (remoteVideoView.isShown && remoteVideoView.getGlobalVisibleRect(sourceRect) && !sourceRect.isEmpty) {
            builder.setSourceRectHint(sourceRect)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnterEnabled)
            builder.setSeamlessResizeEnabled(true)
        }

        val muteIntent = Intent(context, VideoCallActionReceiver::class.java).apply {
            action = VideoCallActionReceiver.ACTION_TOGGLE_MUTE_VIDEO_CALL
        }
        val mutePendingIntent = PendingIntent.getBroadcast(
            context,
            Constants.REQ_VIDEO_PIP_MUTE,
            muteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val muteAction = RemoteAction(
            Icon.createWithResource(context, if (isMuted) R.drawable.ic_mic_off_24 else R.drawable.ic_mic_24),
            context.getString(if (isMuted) R.string.call_unmute else R.string.call_mute),
            context.getString(if (isMuted) R.string.call_unmute_mic_cd else R.string.call_mute_mic_cd),
            mutePendingIntent
        )

        val switchCamIntent = Intent(context, VideoCallActionReceiver::class.java).apply {
            action = VideoCallActionReceiver.ACTION_SWITCH_CAMERA_VIDEO_CALL
        }
        val switchCamPendingIntent = PendingIntent.getBroadcast(
            context,
            Constants.REQ_VIDEO_PIP_SWITCH_CAM,
            switchCamIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val switchCamAction = RemoteAction(
            Icon.createWithResource(context, R.drawable.baseline_cameraswitch_24),
            context.getString(R.string.call_video_pip_flip_camera),
            context.getString(R.string.call_video_pip_flip_camera_desc),
            switchCamPendingIntent
        )

        val endIntent = Intent(context, VideoCallActionReceiver::class.java).apply {
            action = VideoCallActionReceiver.ACTION_END_VIDEO_CALL
        }
        val endPendingIntent = PendingIntent.getBroadcast(
            context,
            Constants.REQ_VIDEO_PIP_END,
            endIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val endAction = RemoteAction(
            Icon.createWithResource(context, R.drawable.ic_call_end_24),
            context.getString(R.string.call_end),
            context.getString(R.string.call_video_pip_end_desc),
            endPendingIntent
        )

        builder.setActions(listOf(muteAction, switchCamAction, endAction))
        return builder.build()
    }

    fun enterPip(
        activity: Activity,
        remoteVideoView: View,
        isMuted: Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            val params = buildParams(activity, remoteVideoView, isMuted, autoEnterEnabled = true) ?: return false
            activity.enterPictureInPictureMode(params)
        } catch (e: Exception) {
            Log.w(TAG, "enterPip failed: ${e.message}")
            false
        }
    }

    fun updateParamsForCallState(
        activity: Activity,
        remoteVideoView: View,
        isMuted: Boolean,
        autoEnterEnabled: Boolean
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (activity.isFinishing || activity.isDestroyed) return
        try {
            val params = buildParams(activity, remoteVideoView, isMuted, autoEnterEnabled) ?: return
            activity.setPictureInPictureParams(params)
        } catch (e: Exception) {
            Log.w(TAG, "setPictureInPictureParams failed: ${e.message}")
        }
    }

    fun updateParamsIfInPip(
        activity: Activity,
        remoteVideoView: View,
        isMuted: Boolean
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!activity.isInPictureInPictureMode) return
        updateParamsForCallState(activity, remoteVideoView, isMuted, autoEnterEnabled = true)
    }

    fun canDrawOverlays(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }
    }

    fun openOverlayPermissionSettings(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open overlay permission settings: ${e.message}")
            false
        }
    }
}
