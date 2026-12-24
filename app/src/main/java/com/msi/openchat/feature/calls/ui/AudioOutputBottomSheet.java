package com.msi.openchat.feature.calls.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.example.R;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.msi.openchat.core.audio.AudioDeviceModel;
import com.msi.openchat.core.audio.AudioRouteListener;
import com.msi.openchat.core.audio.AudioRouteState;
import com.msi.openchat.core.audio.AudioRouteType;
import com.msi.openchat.core.audio.AudioRoutingManager;
import com.msi.openchat.core.theme.ResolvedTheme;

/**
 * Compact, theme-aware native XML Bottom Sheet for selecting active call audio output devices
 * (Bluetooth SCO/BLE headset, Wired headset/headphones, USB headset, Speaker, Earpiece).
 *
 * Observes {@link AudioRoutingManager} live while visible so newly connected/disconnected headsets
 * and OS-confirmed active indicators update in real time.
 */
public class AudioOutputBottomSheet extends BottomSheetDialog {

    public interface OnDeviceSelectedListener {
        void onDeviceSelected(@NonNull AudioDeviceModel device);
    }

    private final OnDeviceSelectedListener listener;
    @Nullable
    private final ResolvedTheme resolvedTheme;
    private final boolean forceDarkSurface;
    private final AudioRoutingManager routingManager;

    private LinearLayout rootLayout;
    private View handleView;
    private TextView titleView;
    private TextView subtitleView;
    private ProgressBar headerProgress;
    private LinearLayout deviceContainer;

    private final AudioRouteListener routeListener = this::renderState;

    public AudioOutputBottomSheet(
            @NonNull Context context,
            @Nullable ResolvedTheme resolvedTheme,
            boolean forceDarkSurface,
            @NonNull OnDeviceSelectedListener listener
    ) {
        super(context);
        this.resolvedTheme = resolvedTheme;
        this.forceDarkSurface = forceDarkSurface;
        this.listener = listener;
        this.routingManager = AudioRoutingManager.getInstance(context.getApplicationContext());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        View content = LayoutInflater.from(getContext()).inflate(R.layout.sheet_audio_output, null);
        setContentView(content);

        rootLayout = content.findViewById(R.id.root_audio_output_sheet);
        handleView = content.findViewById(R.id.view_sheet_handle);
        titleView = content.findViewById(R.id.text_audio_output_title);
        subtitleView = content.findViewById(R.id.text_audio_output_subtitle);
        headerProgress = content.findViewById(R.id.progress_audio_switching);
        deviceContainer = content.findViewById(R.id.container_audio_devices);

        applySurfaceTheme();
        renderState(routingManager.getState());
    }

    @Override
    protected void onStart() {
        super.onStart();
        routingManager.addListener(routeListener);
        routingManager.refreshAvailableDevices();
    }

    @Override
    protected void onStop() {
        routingManager.removeListener(routeListener);
        super.onStop();
    }

    private boolean isDarkSurface() {
        return forceDarkSurface || (resolvedTheme != null && resolvedTheme.isDark());
    }

    private int getSurfaceColor() {
        if (forceDarkSurface) return 0xFF141B26;
        if (resolvedTheme != null) return resolvedTheme.getGlobal().getSurface();
        return Color.WHITE;
    }

    private int getPrimaryColor() {
        if (resolvedTheme != null) return resolvedTheme.getGlobal().getPrimary();
        return 0xFF2563EB;
    }

    private int getPrimaryTextColor() {
        if (forceDarkSurface) return Color.WHITE;
        if (resolvedTheme != null) return resolvedTheme.getGlobal().getPrimaryText();
        return 0xFF111827;
    }

    private int getSecondaryTextColor() {
        if (forceDarkSurface) return 0xFFB0BEC5;
        if (resolvedTheme != null) return resolvedTheme.getGlobal().getSecondaryText();
        return 0xFF6B7280;
    }

    private int getChipNeutralColor() {
        if (forceDarkSurface) return 0x26FFFFFF;
        if (resolvedTheme != null) {
            return ColorUtils.blendARGB(
                    resolvedTheme.getGlobal().getSurfaceVariant(),
                    resolvedTheme.getGlobal().getPrimary(),
                    resolvedTheme.isDark() ? 0.14f : 0.06f
            );
        }
        return 0xFFF3F4F6;
    }

    private void applySurfaceTheme() {
        if (rootLayout == null) return;
        float density = getContext().getResources().getDisplayMetrics().density;
        float topRadius = 24f * density;

        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setShape(GradientDrawable.RECTANGLE);
        sheetBg.setColor(getSurfaceColor());
        sheetBg.setCornerRadii(new float[]{topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f});
        rootLayout.setBackground(sheetBg);

        // Remove default Material white container tint so rounded corners stay crisp.
        View bottomSheetInternal = findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (bottomSheetInternal != null) {
            bottomSheetInternal.setBackgroundColor(Color.TRANSPARENT);
        }

        if (handleView != null) {
            GradientDrawable handleBg = new GradientDrawable();
            handleBg.setShape(GradientDrawable.RECTANGLE);
            handleBg.setCornerRadius(2f * density);
            handleBg.setColor(isDarkSurface() ? 0x44FFFFFF : 0x33000000);
            handleView.setBackground(handleBg);
        }

        if (titleView != null) titleView.setTextColor(getPrimaryTextColor());
        if (subtitleView != null) subtitleView.setTextColor(getSecondaryTextColor());
        if (headerProgress != null) {
            headerProgress.setIndeterminateTintList(ColorStateList.valueOf(getPrimaryColor()));
        }
    }

    public void renderState(@NonNull AudioRouteState state) {
        if (deviceContainer == null) return;
        Context ctx = getContext();
        float density = ctx.getResources().getDisplayMetrics().density;

        if (headerProgress != null) {
            headerProgress.setVisibility(state.isSwitching ? View.VISIBLE : View.GONE);
        }
        if (subtitleView != null) {
            subtitleView.setText(state.isSwitching
                    ? ctx.getString(R.string.call_audio_switching)
                    : ctx.getString(R.string.call_audio_output_subtitle));
        }

        deviceContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(ctx);

        int primary = getPrimaryColor();
        int primaryText = getPrimaryTextColor();
        int secondaryText = getSecondaryTextColor();
        int neutralChip = getChipNeutralColor();
        int activeRowBg = ColorUtils.setAlphaComponent(primary, isDarkSurface() ? 48 : 26);
        int activeIconBg = ColorUtils.setAlphaComponent(primary, isDarkSurface() ? 76 : 42);

        for (AudioDeviceModel device : state.availableDevices) {
            View row = inflater.inflate(R.layout.item_audio_output_device, deviceContainer, false);
            FrameLayout iconWrap = row.findViewById(R.id.container_device_icon);
            ImageView iconView = row.findViewById(R.id.icon_audio_device);
            TextView nameView = row.findViewById(R.id.text_device_name);
            TextView subView = row.findViewById(R.id.text_device_subtitle);
            ImageView activeCheck = row.findViewById(R.id.icon_device_active);
            ProgressBar rowProgress = row.findViewById(R.id.progress_device_switching);

            boolean isRowActive = device.isActive();
            boolean isRowPending = state.isSwitching && state.pendingRoute == device.getRouteType() && !isRowActive;

            GradientDrawable rowBg = new GradientDrawable();
            rowBg.setShape(GradientDrawable.RECTANGLE);
            rowBg.setCornerRadius(14f * density);
            rowBg.setColor(isRowActive ? activeRowBg : Color.TRANSPARENT);
            row.setBackground(rowBg);

            GradientDrawable iconBg = new GradientDrawable();
            iconBg.setShape(GradientDrawable.OVAL);
            iconBg.setColor(isRowActive ? activeIconBg : neutralChip);
            iconWrap.setBackground(iconBg);

            iconView.setImageResource(iconResForRoute(device.getRouteType()));
            iconView.setImageTintList(ColorStateList.valueOf(isRowActive ? primary : primaryText));

            nameView.setText(device.getDisplayName());
            nameView.setTextColor(isRowActive ? primary : primaryText);

            String subText = isRowPending
                    ? ctx.getString(R.string.call_audio_switching)
                    : device.getSubtitle();
            subView.setText(subText);
            subView.setTextColor(isRowPending ? primary : secondaryText);

            activeCheck.setImageTintList(ColorStateList.valueOf(primary));
            activeCheck.setVisibility(isRowActive && !isRowPending ? View.VISIBLE : View.GONE);

            rowProgress.setIndeterminateTintList(ColorStateList.valueOf(primary));
            rowProgress.setVisibility(isRowPending ? View.VISIBLE : View.GONE);

            row.setContentDescription(device.getDisplayName() + ", " + subText);
            row.setOnClickListener(v -> {
                listener.onDeviceSelected(device);
                dismiss();
            });

            deviceContainer.addView(row);
        }
    }

    @DrawableRes
    private static int iconResForRoute(@NonNull AudioRouteType type) {
        switch (type) {
            case BLUETOOTH:
                return R.drawable.ic_bluetooth_audio_24;
            case WIRED_HEADSET:
                return R.drawable.ic_headset_24;
            case USB_HEADSET:
                return R.drawable.ic_usb_24;
            case SPEAKER:
                return R.drawable.ic_volume_up_24;
            case EARPIECE:
            case OTHER:
            default:
                return R.drawable.ic_earpiece_24;
        }
    }
}
