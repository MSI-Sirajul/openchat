package com.msi.openchat.feature.notifications;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * RecyclerView with an enforceable vertical height cap so picker dialogs remain compact,
 * smoothly scrollable, and never clip action buttons on small or landscape screens.
 */
public class MaxHeightRecyclerView extends RecyclerView {

    private static final int DEFAULT_MAX_HEIGHT_DP = 248;
    private int maxHeightPx;

    public MaxHeightRecyclerView(@NonNull Context context) {
        this(context, null);
    }

    public MaxHeightRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MaxHeightRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        int dimenPx = 0;
        try {
            dimenPx = context.getResources().getDimensionPixelSize(com.example.R.dimen.oc_dialog_list_max_height);
        } catch (Exception ignored) {
        }
        if (dimenPx > 0) {
            this.maxHeightPx = dimenPx;
        } else {
            float density = context.getResources().getDisplayMetrics().density;
            this.maxHeightPx = Math.round(DEFAULT_MAX_HEIGHT_DP * density);
        }
    }

    public void setMaxHeightPx(int maxHeightPx) {
        if (maxHeightPx > 0 && this.maxHeightPx != maxHeightPx) {
            this.maxHeightPx = maxHeightPx;
            requestLayout();
        }
    }

    public int getMaxHeightPx() {
        return maxHeightPx;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int measuredHeightSpec = heightSpec;
        if (maxHeightPx > 0) {
            int mode = MeasureSpec.getMode(heightSpec);
            int size = MeasureSpec.getSize(heightSpec);
            if (mode == MeasureSpec.UNSPECIFIED) {
                measuredHeightSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            } else if (size > maxHeightPx) {
                measuredHeightSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            }
        }
        super.onMeasure(widthSpec, measuredHeightSpec);
    }
}
