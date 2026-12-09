package com.msi.openchat.feature.privacy;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.databinding.ActivityPrivateVaultBinding;
import com.example.databinding.ItemVaultMediaBinding;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.privacy.LocalDataCleanupManager;
import com.msi.openchat.core.privacy.PrivateMediaVaultManager;
import com.msi.openchat.core.privacy.ScreenSecurityManager;
import com.msi.openchat.core.privacy.SecurityAutomationController;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemedActivity;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local app-private encrypted media vault UI.
 *
 * <ul>
 *     <li>Uses the zero-permission Android Photo Picker ({@link ActivityResultContracts.PickVisualMedia})
 *         for Google Play policy compliance — no broad storage permissions required.</li>
 *     <li>Encrypts a copy into app-private storage via AES-256-GCM without modifying or deleting the
 *         original user file.</li>
 *     <li>Decrypts images strictly in memory for fullscreen preview and clears the bitmap on close or pause.</li>
 * </ul>
 */
public final class PrivateVaultActivity extends ThemedActivity
        implements SecurityAutomationController.SecureSurfaceProvider {

    private ActivityPrivateVaultBinding binding;
    private ResolvedTheme currentResolved;
    private final List<PrivateMediaVaultManager.VaultItem> items = new ArrayList<>();
    private VaultAdapter adapter;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    @Nullable private Bitmap activePreviewBitmap;

    private final ActivityResultLauncher<PickVisualMediaRequest> photoPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) {
                    importMediaUri(uri);
                }
            });

    @NonNull
    @Override
    public ScreenSecurityManager.ScreenSurface getPrivacyScreenSurface() {
        return ScreenSecurityManager.ScreenSurface.PRIVATE_MEDIA_VIEWER;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.PRIVATE_MEDIA_VIEWER);

        binding = ActivityPrivateVaultBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setupInsets();
        binding.toolbarPrivateVault.setNavigationOnClickListener(v -> finish());

        adapter = new VaultAdapter();
        binding.recyclerVaultItems.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerVaultItems.setAdapter(adapter);

        binding.fabVaultImport.setOnClickListener(v -> launchPhotoPicker());
        binding.btnVaultClosePreview.setOnClickListener(v -> closePreview());
        binding.layoutVaultPreviewOverlay.setOnClickListener(v -> closePreview());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (binding.layoutVaultPreviewOverlay.getVisibility() == View.VISIBLE) {
                    closePreview();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        currentResolved = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
        PrivacySecurityThemeApplier.applyVault(this, binding, currentResolved);
        com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(binding.recyclerVaultItems, false);

        refreshVaultList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.PRIVATE_MEDIA_VIEWER);
        if (binding != null && binding.layoutVaultEmpty.getVisibility() == View.VISIBLE) {
            syncEmptyStateLottie(true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (binding != null) {
            com.msi.openchat.core.motion.AppMotion.pauseLottie(binding.lottieVaultEmpty);
        }
        // Clear decrypted in-memory bitmap immediately when leaving foreground
        closePreview();
    }

    @Override
    protected void onDestroy() {
        if (binding != null) {
            com.msi.openchat.core.motion.AppMotion.releaseLottie(binding.lottieVaultEmpty);
        }
        closePreview();
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolved, @NonNull Set<? extends ThemeDomain> changed) {
        currentResolved = resolved;
        if (binding != null) {
            PrivacySecurityThemeApplier.applyVault(this, binding, resolved);
            syncEmptyStateLottie(binding.layoutVaultEmpty.getVisibility() == View.VISIBLE);
            if (adapter != null) adapter.notifyDataSetChanged();
        }
    }

    private void syncEmptyStateLottie(boolean visible) {
        if (binding == null) return;
        Integer accent = currentResolved != null ? currentResolved.getGlobal().getPrimary() : null;
        com.msi.openchat.core.motion.AppMotion.bindEmptyStateLottie(
                binding.lottieVaultEmpty,
                binding.imgVaultEmpty,
                R.raw.lottie_security_shield,
                visible,
                accent
        );
    }

    private void setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.privateVaultRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            binding.layoutPrivateVaultHeader.setPadding(0, sys.top, 0, 0);
            binding.layoutVaultPreviewBar.setPadding(16, sys.top + 12, 12, 12);
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) binding.fabVaultImport.getLayoutParams();
            int base = Math.round(16f * getResources().getDisplayMetrics().density);
            lp.bottomMargin = base + sys.bottom;
            binding.fabVaultImport.setLayoutParams(lp);
            return insets;
        });
    }

    private void launchPhotoPicker() {
        try {
            PickVisualMediaRequest request = new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                    .build();
            photoPickerLauncher.launch(request);
        } catch (Exception e) {
            Toast.makeText(
                    this,
                    getString(R.string.privacy_vault_import_failed, "Photo picker unavailable"),
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    private void importMediaUri(@NonNull Uri uri) {
        binding.fabVaultImport.setEnabled(false);
        ioExecutor.execute(() -> {
            try {
                PrivateMediaVaultManager.importFromUri(getApplicationContext(), uri, null, null);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    binding.fabVaultImport.setEnabled(true);
                    Toast.makeText(this, R.string.privacy_vault_imported_toast, Toast.LENGTH_SHORT).show();
                    refreshVaultList();
                });
            } catch (Exception e) {
                String reason = e.getMessage() != null ? e.getMessage() : "Error";
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    binding.fabVaultImport.setEnabled(true);
                    Toast.makeText(
                            this,
                            getString(R.string.privacy_vault_import_failed, reason),
                            Toast.LENGTH_LONG
                    ).show();
                });
            }
        });
    }

    private void refreshVaultList() {
        ioExecutor.execute(() -> {
            List<PrivateMediaVaultManager.VaultItem> loaded =
                    PrivateMediaVaultManager.listItems(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                items.clear();
                items.addAll(loaded);
                boolean empty = items.isEmpty();
                binding.layoutVaultEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                binding.recyclerVaultItems.setVisibility(empty ? View.GONE : View.VISIBLE);
                syncEmptyStateLottie(empty);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private void openPreview(@NonNull PrivateMediaVaultManager.VaultItem item) {
        ioExecutor.execute(() -> {
            try {
                byte[] plain = PrivateMediaVaultManager.readDecryptedBytes(getApplicationContext(), item.id);
                if (!item.isImage()) {
                    String size = LocalDataCleanupManager.formatSize(getApplicationContext(), plain.length);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(
                                this,
                                getString(R.string.privacy_vault_non_image_note, size),
                                Toast.LENGTH_SHORT
                        ).show();
                    });
                    return;
                }
                Bitmap bmp = decodeSampledBitmap(plain, 1920, 1920);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        if (bmp != null) bmp.recycle();
                        return;
                    }
                    if (bmp == null) {
                        Toast.makeText(this, R.string.privacy_vault_preview_failed, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    closePreview();
                    activePreviewBitmap = bmp;
                    binding.textVaultPreviewTitle.setText(item.displayName);
                    binding.imgVaultPreviewFull.setImageBitmap(bmp);
                    com.msi.openchat.core.motion.AppMotion.animateOverlayIn(binding.layoutVaultPreviewOverlay);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, R.string.privacy_vault_preview_failed, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void closePreview() {
        if (binding != null) {
            binding.layoutVaultPreviewOverlay.setVisibility(View.GONE);
            binding.imgVaultPreviewFull.setImageDrawable(null);
        }
        if (activePreviewBitmap != null && !activePreviewBitmap.isRecycled()) {
            activePreviewBitmap.recycle();
        }
        activePreviewBitmap = null;
    }

    @Nullable
    private static Bitmap decodeSampledBitmap(@NonNull byte[] data, int maxW, int maxH) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        int sample = 1;
        while (bounds.outWidth > maxW * sample || bounds.outHeight > maxH * sample) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    private void confirmDelete(@NonNull PrivateMediaVaultManager.VaultItem item) {
        PrivacyDialogHelper.showConfirmDialog(
                this,
                getString(R.string.privacy_vault_delete_title),
                getString(R.string.privacy_vault_delete_body, item.displayName),
                getString(R.string.common_delete),
                true,
                currentResolved,
                () -> ioExecutor.execute(() -> {
                    boolean deleted = PrivateMediaVaultManager.deleteItem(getApplicationContext(), item.id);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (deleted) {
                            Toast.makeText(this, R.string.privacy_vault_deleted_toast, Toast.LENGTH_SHORT).show();
                            refreshVaultList();
                        }
                    });
                })
        );
    }

    private final class VaultAdapter extends RecyclerView.Adapter<VaultAdapter.Holder> {

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemVaultMediaBinding b = ItemVaultMediaBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new Holder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            PrivateMediaVaultManager.VaultItem item = items.get(position);
            holder.b.textVaultItemName.setText(item.displayName);
            String size = LocalDataCleanupManager.formatSize(PrivateVaultActivity.this, item.originalSizeBytes);
            String date = item.addedAtMs > 0L
                    ? DateFormat.getMediumDateFormat(PrivateVaultActivity.this).format(new Date(item.addedAtMs))
                    : "";
            holder.b.textVaultItemMeta.setText(date.isEmpty() ? size : size + " • " + date + " • AES-GCM");
            holder.b.imgVaultItemIcon.setImageResource(item.isImage() ? R.drawable.ic_image_24 : R.drawable.ic_file_24);

            if (currentResolved != null) {
                ResolvedGlobalTheme g = currentResolved.getGlobal();
                holder.b.textVaultItemName.setTextColor(g.getPrimaryText());
                holder.b.textVaultItemMeta.setTextColor(g.getSecondaryText());
                holder.b.imgVaultItemIcon.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
                holder.b.btnVaultItemDelete.setImageTintList(ColorStateList.valueOf(g.getSecondaryText()));
                holder.b.viewVaultItemDivider.setBackgroundColor(g.getDivider());
            }

            holder.b.rowVaultItem.setOnClickListener(v -> openPreview(item));
            holder.b.btnVaultItemDelete.setOnClickListener(v -> confirmDelete(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final ItemVaultMediaBinding b;

            Holder(@NonNull ItemVaultMediaBinding binding) {
                super(binding.getRoot());
                this.b = binding;
            }
        }
    }
}
