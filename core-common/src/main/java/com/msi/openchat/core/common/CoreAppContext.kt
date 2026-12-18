package com.msi.openchat.core.common

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.StringRes

/**
 * Lightweight shared context & hook bridge for library modules so they stay decoupled
 * from :app's ServiceLocator.
 */
object CoreAppContext {
    @Volatile
    private var appContext: Context? = null

    @Volatile
    var networkConnectivityProvider: (() -> Boolean)? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @SuppressLint("PrivateApi")
    fun contextOrNull(): Context? {
        appContext?.let { return it }
        return try {
            val cls = Class.forName("android.app.ActivityThread")
            val app = cls.getMethod("currentApplication").invoke(null) as? Context
            app?.applicationContext?.also { appContext = it }
        } catch (_: Exception) {
            null
        }
    }

    fun getString(@StringRes resId: Int, vararg formatArgs: Any): String {
        val ctx = contextOrNull() ?: throw IllegalStateException("CoreAppContext not initialized")
        return if (formatArgs.isEmpty()) {
            ctx.getString(resId)
        } else {
            ctx.getString(resId, *formatArgs)
        }
    }

    internal fun getStringOrFallback(fallback: String, @StringRes resId: Int, vararg formatArgs: Any): String {
        val ctx = contextOrNull() ?: return fallback
        return if (formatArgs.isEmpty()) {
            ctx.getString(resId)
        } else {
            ctx.getString(resId, *formatArgs)
        }
    }

    fun isNetworkConnected(): Boolean {
        return try {
            networkConnectivityProvider?.invoke() ?: true
        } catch (_: Exception) {
            true
        }
    }
}
