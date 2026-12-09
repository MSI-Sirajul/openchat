package com.msi.openchat.feature.privacy;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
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
import com.example.databinding.ActivityProtectedChatsBinding;
import com.example.databinding.ItemProtectedChatBinding;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.privacy.ChatPrivacyManager;
import com.msi.openchat.core.privacy.PrivacyPinManager;
import com.msi.openchat.core.privacy.ScreenSecurityManager;
import com.msi.openchat.core.privacy.SecurityAutomationController;
import com.msi.openchat.core.theme.ResolvedGlobalTheme;
import com.msi.openchat.core.theme.ResolvedTheme;
import com.msi.openchat.core.theme.ThemeDomain;
import com.msi.openchat.core.theme.ThemedActivity;
import com.msi.openchat.data.local.entity.ConversationEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Manages locally Locked Chats and Hidden Chats on this device.
 *
 * <p>Never modifies remote Firebase data or deletes remote messages.</p>
 */
public final class ProtectedChatsActivity extends ThemedActivity
        implements SecurityAutomationController.SecureSurfaceProvider {

    public static final String EXTRA_INITIAL_TAB = "extra_protected_initial_tab";
    public static final String RESULT_OPEN_CONVERSATION_ID = "result_open_conversation_id";
    public static final String RESULT_OPEN_OTHER_USER_ID = "result_open_other_user_id";
    public static final String RESULT_OPEN_OTHER_USER_NAME = "result_open_other_user_name";

    public static final int TAB_LOCKED = 0;
    public static final int TAB_HIDDEN = 1;
    public static final int TAB_ALL = 2;

    private ActivityProtectedChatsBinding binding;
    private ResolvedTheme currentResolved;
    private int activeTab = TAB_LOCKED;
    private final List<ConversationEntity> allConversations = new ArrayList<>();
    private final List<ConversationEntity> visibleConversations = new ArrayList<>();
    private ProtectedChatsAdapter adapter;

    @Nullable private Runnable pendingActionAfterPinCreate;

    private final ActivityResultLauncher<Intent> createPinLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && pendingActionAfterPinCreate != null) {
                    Runnable r = pendingActionAfterPinCreate;
                    pendingActionAfterPinCreate = null;
                    r.run();
                } else {
                    pendingActionAfterPinCreate = null;
                }
            });

    @NonNull
    public static Intent createIntent(@NonNull Context context, int initialTab) {
        Intent i = new Intent(context, ProtectedChatsActivity.class);
        i.putExtra(EXTRA_INITIAL_TAB, initialTab);
        return i;
    }

    @NonNull
    @Override
    public ScreenSecurityManager.ScreenSurface getPrivacyScreenSurface() {
        return ScreenSecurityManager.ScreenSurface.LOCKED_SECTION;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);

        binding = ActivityProtectedChatsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        Intent i = getIntent();
        if (i != null) {
            activeTab = i.getIntExtra(EXTRA_INITIAL_TAB, TAB_LOCKED);
        }

        setupInsets();
        binding.toolbarProtectedChats.setNavigationOnClickListener(v -> finish());

        adapter = new ProtectedChatsAdapter();
        binding.recyclerProtectedChats.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerProtectedChats.setAdapter(adapter);

        binding.btnTabLocked.setOnClickListener(v -> selectTab(TAB_LOCKED));
        binding.btnTabHidden.setOnClickListener(v -> selectTab(TAB_HIDDEN));
        binding.btnTabAllChats.setOnClickListener(v -> selectTab(TAB_ALL));

        currentResolved = ServiceLocator.INSTANCE.getThemeRuntime().getResolvedTheme().getValue();
        PrivacySecurityThemeApplier.applyProtectedChats(this, binding, currentResolved);
        com.msi.openchat.core.performance.DevicePerformanceTier.optimizeRecyclerView(binding.recyclerProtectedChats, false);

        loadConversations();
        selectTab(activeTab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScreenSecurityManager.applyToActivity(this, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION);
        loadConversations();
        refreshVisibleList();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (binding != null) {
            com.msi.openchat.core.motion.AppMotion.pauseLottie(binding.lottieProtectedChatsEmpty);
        }
    }

    @Override
    protected void onDestroy() {
        if (binding != null) {
            com.msi.openchat.core.motion.AppMotion.releaseLottie(binding.lottieProtectedChatsEmpty);
        }
        super.onDestroy();
    }

    @Override
    public void onThemeChanged(@NonNull ResolvedTheme resolved, @NonNull Set<? extends ThemeDomain> changed) {
        currentResolved = resolved;
        if (binding != null) {
            PrivacySecurityThemeApplier.applyProtectedChats(this, binding, resolved);
            updateTabStyles();
            syncEmptyStateLottie(visibleConversations.isEmpty());
            if (adapter != null) adapter.notifyDataSetChanged();
        }
    }

    private void syncEmptyStateLottie(boolean empty) {
        if (binding == null) return;
        Integer accent = currentResolved != null ? currentResolved.getGlobal().getPrimary() : null;
        com.msi.openchat.core.motion.AppMotion.bindEmptyStateLottie(
                binding.lottieProtectedChatsEmpty,
                null,
                R.raw.lottie_security_shield,
                empty,
                accent
        );
    }

    private void setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.protectedChatsRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            binding.layoutProtectedChatsHeader.setPadding(0, sys.top, 0, 0);
            binding.recyclerProtectedChats.setPadding(0, 4, 0, sys.bottom + 12);
            return insets;
        });
    }

    private void loadConversations() {
        allConversations.clear();
        try {
            String uid = ServiceLocator.INSTANCE.getSessionManager().getUserId();
            List<ConversationEntity> list = (uid != null && !uid.trim().isEmpty())
                    ? ServiceLocator.INSTANCE.getConversationDao().getConversationsForUserListSync(uid)
                    : ServiceLocator.INSTANCE.getConversationDao().getAllConversationsListSync();
            if (list != null) {
                allConversations.addAll(list);
            }
        } catch (Exception ignored) {
        }
    }

    private void selectTab(int tab) {
        activeTab = tab;
        updateTabStyles();
        refreshVisibleList();
    }

    private void updateTabStyles() {
        if (currentResolved == null || binding == null) return;
        PrivacySecurityThemeApplier.styleFilterTabButton(binding.btnTabLocked, currentResolved, activeTab == TAB_LOCKED);
        PrivacySecurityThemeApplier.styleFilterTabButton(binding.btnTabHidden, currentResolved, activeTab == TAB_HIDDEN);
        PrivacySecurityThemeApplier.styleFilterTabButton(binding.btnTabAllChats, currentResolved, activeTab == TAB_ALL);
    }

    private void refreshVisibleList() {
        visibleConversations.clear();
        for (ConversationEntity c : allConversations) {
            boolean locked = ChatPrivacyManager.isLocked(this, c.getId());
            boolean hidden = ChatPrivacyManager.isHidden(this, c.getId());
            if (activeTab == TAB_LOCKED && locked) {
                visibleConversations.add(c);
            } else if (activeTab == TAB_HIDDEN && hidden) {
                visibleConversations.add(c);
            } else if (activeTab == TAB_ALL) {
                visibleConversations.add(c);
            }
        }
        boolean empty = visibleConversations.isEmpty();
        binding.layoutProtectedChatsEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.textProtectedChatsEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.recyclerProtectedChats.setVisibility(empty ? View.GONE : View.VISIBLE);
        syncEmptyStateLottie(empty);
        adapter.notifyDataSetChanged();
    }

    private void ensurePinThen(@NonNull Runnable action) {
        if (PrivacyPinManager.hasPinConfigured(this)) {
            action.run();
            return;
        }
        Toast.makeText(this, R.string.privacy_need_pin_for_chat_lock, Toast.LENGTH_SHORT).show();
        pendingActionAfterPinCreate = action;
        createPinLauncher.launch(PrivacyAuthActivity.createCreatePinIntent(this));
    }

    private void openProtectedConversation(@NonNull ConversationEntity entity) {
        // User already authenticated to reach ProtectedChatsActivity; mark unlocked for this open
        ChatPrivacyManager.markUnlocked(entity.getId());
        String displayName = resolveDisplayName(entity);

        Intent result = new Intent();
        result.putExtra(RESULT_OPEN_CONVERSATION_ID, entity.getId());
        result.putExtra(RESULT_OPEN_OTHER_USER_ID, entity.getOtherUserId());
        result.putExtra(RESULT_OPEN_OTHER_USER_NAME, displayName);
        setResult(RESULT_OK, result);

        // If launched directly from PrivacySecurityActivity (not ChatsTabFragment), route back to MainActivity cleanly
        if (getCallingActivity() == null) {
            try {
                Class<?> mainCls = Class.forName("com.example.MainActivity");
                Intent main = new Intent(this, mainCls);
                main.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                main.putExtra("open_chat_conversation_id", entity.getId());
                main.putExtra("open_chat_other_user_id", entity.getOtherUserId());
                main.putExtra("open_chat_other_user_name", displayName);
                startActivity(main);
            } catch (Exception ignored) {
            }
        }
        finish();
    }

    @NonNull
    private String resolveDisplayName(@NonNull ConversationEntity e) {
        if (e.getOtherUserName() != null && !e.getOtherUserName().trim().isEmpty()) {
            return e.getOtherUserName().trim();
        }
        if (e.getOtherUserUsername() != null && !e.getOtherUserUsername().trim().isEmpty()) {
            return "@" + e.getOtherUserUsername().trim();
        }
        return getString(R.string.common_user);
    }

    private final class ProtectedChatsAdapter extends RecyclerView.Adapter<ProtectedChatsAdapter.Holder> {

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemProtectedChatBinding itemBinding = ItemProtectedChatBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new Holder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            ConversationEntity item = visibleConversations.get(position);
            boolean locked = ChatPrivacyManager.isLocked(ProtectedChatsActivity.this, item.getId());
            boolean hidden = ChatPrivacyManager.isHidden(ProtectedChatsActivity.this, item.getId());

            holder.b.textChatName.setText(resolveDisplayName(item));

            StringBuilder status = new StringBuilder();
            if (locked) status.append(getString(R.string.privacy_protected_badge_locked));
            if (hidden) {
                if (status.length() > 0) status.append(" • ");
                status.append(getString(R.string.privacy_protected_badge_hidden));
            }
            if (status.length() == 0) {
                String snippet = item.getLastMessageText();
                status.append(snippet != null && !snippet.trim().isEmpty()
                        ? snippet.trim()
                        : getString(R.string.privacy_protected_open_chat));
            }
            holder.b.textChatStatus.setText(status.toString());

            if (currentResolved != null) {
                ResolvedGlobalTheme g = currentResolved.getGlobal();
                holder.b.textChatName.setTextColor(g.getPrimaryText());
                holder.b.textChatStatus.setTextColor(g.getSecondaryText());
                holder.b.viewItemDivider.setBackgroundColor(g.getDivider());
                holder.b.imgChatAvatarIcon.setImageTintList(ColorStateList.valueOf(g.getPrimary()));
                holder.b.btnToggleLock.setImageTintList(ColorStateList.valueOf(
                        locked ? g.getPrimary() : g.getSecondaryText()));
                holder.b.btnToggleLock.setAlpha(locked ? 1f : 0.45f);
                holder.b.btnToggleHide.setImageTintList(ColorStateList.valueOf(
                        hidden ? g.getPrimary() : g.getSecondaryText()));
                holder.b.btnToggleHide.setAlpha(hidden ? 1f : 0.45f);
            }

            holder.b.rowProtectedChat.setOnClickListener(v -> openProtectedConversation(item));
            holder.b.btnToggleLock.setOnClickListener(v -> {
                if (!locked) {
                    ensurePinThen(() -> {
                        ChatPrivacyManager.setLocked(ProtectedChatsActivity.this, item.getId(), true);
                        Toast.makeText(ProtectedChatsActivity.this, R.string.privacy_chat_locked_toast, Toast.LENGTH_SHORT).show();
                        refreshVisibleList();
                    });
                } else {
                    ChatPrivacyManager.setLocked(ProtectedChatsActivity.this, item.getId(), false);
                    Toast.makeText(ProtectedChatsActivity.this, R.string.privacy_chat_unlocked_toast, Toast.LENGTH_SHORT).show();
                    refreshVisibleList();
                }
            });
            holder.b.btnToggleHide.setOnClickListener(v -> {
                if (!hidden) {
                    ensurePinThen(() -> {
                        ChatPrivacyManager.setHidden(ProtectedChatsActivity.this, item.getId(), true);
                        Toast.makeText(ProtectedChatsActivity.this, R.string.privacy_chat_hidden_toast, Toast.LENGTH_SHORT).show();
                        refreshVisibleList();
                    });
                } else {
                    ChatPrivacyManager.setHidden(ProtectedChatsActivity.this, item.getId(), false);
                    Toast.makeText(ProtectedChatsActivity.this, R.string.privacy_chat_unhidden_toast, Toast.LENGTH_SHORT).show();
                    refreshVisibleList();
                }
            });
        }

        @Override
        public int getItemCount() {
            return visibleConversations.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final ItemProtectedChatBinding b;

            Holder(@NonNull ItemProtectedChatBinding binding) {
                super(binding.getRoot());
                this.b = binding;
            }
        }
    }
}
