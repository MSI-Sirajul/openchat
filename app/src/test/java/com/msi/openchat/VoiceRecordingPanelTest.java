package com.msi.openchat;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import com.example.R;
import com.example.databinding.FragmentChatBinding;
import com.msi.openchat.core.di.ServiceLocator;
import com.msi.openchat.core.theme.ThemeResolver;
import com.msi.openchat.core.theme.ThemeConfig;
import com.msi.openchat.feature.voice.AudioWaveformView;
import com.msi.openchat.feature.voice.VoiceHoldGestureController;
import com.msi.openchat.feature.voice.VoiceRecordingManager;
import com.msi.openchat.feature.voice.VoiceRecordingPanelController;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34})
public class VoiceRecordingPanelTest {

    private Context themedContext() {
        Context base = ApplicationProvider.getApplicationContext();
        return new ContextThemeWrapper(base, R.style.Theme_MyApplication);
    }

    @Test
    public void voiceRecordingManager_normalizesAmplitudesSpeedsAndDuration() {
        assertEquals(0f, VoiceRecordingManager.normalizeAmplitude(0), 0.0001f);
        assertEquals(0f, VoiceRecordingManager.normalizeAmplitude(-500), 0.0001f);
        float mid = VoiceRecordingManager.normalizeAmplitude(9000);
        assertTrue(mid > 0.35f && mid < 0.85f);
        assertEquals(1f, VoiceRecordingManager.normalizeAmplitude(32767), 0.0001f);

        assertEquals(1.0f, VoiceRecordingManager.nextSpeedAfter(0.5f), 0.001f);
        assertEquals(1.5f, VoiceRecordingManager.nextSpeedAfter(1.0f), 0.001f);
        assertEquals(2.0f, VoiceRecordingManager.nextSpeedAfter(1.5f), 0.001f);
        assertEquals(0.5f, VoiceRecordingManager.nextSpeedAfter(2.0f), 0.001f);

        assertEquals("0.5x", VoiceRecordingManager.formatSpeedLabel(0.5f));
        assertEquals("1x", VoiceRecordingManager.formatSpeedLabel(1.0f));
        assertEquals("1.5x", VoiceRecordingManager.formatSpeedLabel(1.5f));
        assertEquals("2x", VoiceRecordingManager.formatSpeedLabel(2.0f));

        assertEquals("0:00", VoiceRecordingManager.formatDuration(0L));
        assertEquals("0:07", VoiceRecordingManager.formatDuration(7_400L));
        assertEquals("2:05", VoiceRecordingManager.formatDuration(125_000L));
    }

    @Test
    public void voiceRecordingManager_validatesAudioFileAndDuration() throws IOException {
        assertFalse(VoiceRecordingManager.isValidAudioFile(null, 5_000L));

        File tmp = File.createTempFile("voice_test_", ".aac");
        try {
            assertFalse(VoiceRecordingManager.isValidAudioFile(tmp, 5_000L));
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(new byte[512]);
            }
            assertFalse(VoiceRecordingManager.isValidAudioFile(tmp, 200L));
            assertTrue(VoiceRecordingManager.isValidAudioFile(tmp, 1_500L));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    @Test
    public void audioWaveformView_tracksLiveSamplesRetainsForPlaybackAndClampsProgress() {
        AudioWaveformView view = new AudioWaveformView(themedContext());
        assertTrue(view.isLiveMode());
        assertEquals(0, view.sampleCount());

        view.pushAmplitude(-0.3f);
        view.pushAmplitude(0.5f);
        view.pushAmplitude(1.7f);
        assertEquals(3, view.sampleCount());

        float[] snap = view.getSamplesSnapshot();
        assertEquals(0f, snap[0], 0.0001f);
        assertEquals(0.5f, snap[1], 0.0001f);
        assertEquals(1f, snap[2], 0.0001f);

        view.setLiveMode(false);
        assertFalse(view.isLiveMode());
        assertEquals(3, view.sampleCount());

        view.setProgress(-0.5f);
        assertEquals(0f, view.getProgress(), 0.0001f);
        view.setProgress(1.8f);
        assertEquals(1f, view.getProgress(), 0.0001f);
        view.setProgress(0.42f);
        assertEquals(0.42f, view.getProgress(), 0.0001f);

        view.reset();
        assertEquals(0, view.sampleCount());
        assertEquals(0f, view.getProgress(), 0.0001f);
    }

    @Test
    public void recordingPanel_inflatesAllControlsAndHandlesPauseResumeAndTheme() {
        Context ctx = themedContext();
        FragmentChatBinding binding = FragmentChatBinding.inflate(LayoutInflater.from(ctx));
        assertNotNull(binding.layoutRecordingBar);
        assertNotNull(binding.btnRecordingPlayPause);
        assertNotNull(binding.waveformLiveRecording);
        assertNotNull(binding.textRecordingDuration);
        assertNotNull(binding.btnRecordingSpeed);
        assertNotNull(binding.btnCancelRecording);
        assertNotNull(binding.btnRecordingPauseResume);
        assertNotNull(binding.btnSendRecording);
        assertEquals(View.GONE, binding.layoutRecordingBar.getVisibility());

        AtomicBoolean playClicked = new AtomicBoolean(false);
        AtomicBoolean speedClicked = new AtomicBoolean(false);
        AtomicBoolean deleteClicked = new AtomicBoolean(false);
        AtomicBoolean pauseResumeClicked = new AtomicBoolean(false);
        AtomicBoolean sendClicked = new AtomicBoolean(false);

        VoiceRecordingPanelController controller = new VoiceRecordingPanelController(
                binding,
                new VoiceRecordingPanelController.Actions() {
                    @Override public void onPlayPausePreviewClick() { playClicked.set(true); }
                    @Override public void onCycleSpeedClick() { speedClicked.set(true); }
                    @Override public void onDeleteClick() { deleteClicked.set(true); }
                    @Override public void onPauseResumeClick() { pauseResumeClicked.set(true); }
                    @Override public void onSendClick() { sendClicked.set(true); }
                    @Override public void onWaveformSeekChanged(float fraction) {}
                    @Override public void onWaveformSeekFinished(float fraction) {}
                }
        );

        ServiceLocator.INSTANCE.initialize(ctx);
        ThemeConfig cfg = ServiceLocator.INSTANCE.getThemeRuntime().getConfig().getValue();
        controller.applyTheme(new ThemeResolver().resolve(ctx, cfg, Boolean.TRUE));

        controller.renderState(
                VoiceRecordingManager.State.RECORDING,
                7_000L,
                0L,
                new float[]{0.2f, 0.7f, 0.4f},
                false,
                0f,
                1.0f
        );
        assertEquals(View.VISIBLE, binding.layoutRecordingBar.getVisibility());
        assertEquals(View.GONE, binding.layoutInputBar.getVisibility());
        assertEquals("0:07", binding.textRecordingDuration.getText().toString());
        assertEquals(ctx.getString(R.string.chat_voice_pause), binding.textRecordingPauseResume.getText().toString());
        assertTrue(binding.waveformLiveRecording.isLiveMode());

        controller.renderState(
                VoiceRecordingManager.State.PAUSED,
                7_000L,
                2_000L,
                new float[]{0.2f, 0.7f, 0.4f},
                true,
                0.35f,
                1.5f
        );
        assertEquals(ctx.getString(R.string.chat_voice_resume), binding.textRecordingPauseResume.getText().toString());
        assertEquals("0:02", binding.textRecordingDuration.getText().toString());
        assertEquals("1.5x", binding.textRecordingSpeed.getText().toString());
        assertFalse(binding.waveformLiveRecording.isLiveMode());

        binding.btnRecordingPlayPause.performClick();
        binding.btnRecordingSpeed.performClick();
        binding.btnCancelRecording.performClick();
        binding.btnRecordingPauseResume.performClick();
        binding.btnSendRecording.performClick();

        assertTrue(playClicked.get());
        assertTrue(speedClicked.get());
        assertTrue(deleteClicked.get());
        assertTrue(pauseResumeClicked.get());
        assertTrue(sendClicked.get());

        controller.resetImmediate();
        assertEquals(View.GONE, binding.layoutRecordingBar.getVisibility());
    }

    @Test
    public void holdGestureController_evaluatesSwipeDirectionsThemesAndInsets() {
        assertEquals(
                VoiceHoldGestureController.GestureAction.NONE,
                VoiceHoldGestureController.evaluateGestureAction(-20f, -20f, 100f, 80f)
        );
        assertEquals(
                VoiceHoldGestureController.GestureAction.CANCEL,
                VoiceHoldGestureController.evaluateGestureAction(-120f, -15f, 100f, 80f)
        );
        assertEquals(
                VoiceHoldGestureController.GestureAction.LOCK,
                VoiceHoldGestureController.evaluateGestureAction(-10f, -95f, 100f, 80f)
        );

        Context ctx = themedContext();
        FragmentChatBinding binding = FragmentChatBinding.inflate(LayoutInflater.from(ctx));
        assertNotNull(binding.layoutHoldRecordingBar);
        assertNotNull(binding.layoutRecordingLockPill);
        assertNotNull(binding.layoutHoldMicBubble);
        assertEquals(View.GONE, binding.layoutHoldRecordingBar.getVisibility());
        assertEquals(View.GONE, binding.layoutRecordingLockPill.getVisibility());
        assertEquals(View.GONE, binding.layoutHoldMicBubble.getVisibility());

        VoiceHoldGestureController hold = new VoiceHoldGestureController(
                binding,
                new VoiceHoldGestureController.Actions() {
                    @Override public boolean hasTextInComposer() { return false; }
                    @Override public boolean hasMicPermission() { return true; }
                    @Override public void requestMicPermission() {}
                    @Override public void onBeforeStartRecording() {}
                    @Override public boolean onStartHoldRecording() { return true; }
                    @Override public void onLockToBottomPanel() {}
                    @Override public void onCancelRecording() {}
                    @Override public void onReleaseToSend() {}
                }
        );

        ServiceLocator.INSTANCE.initialize(ctx);
        ThemeConfig cfg = ServiceLocator.INSTANCE.getThemeRuntime().getConfig().getValue();
        hold.applyTheme(new ThemeResolver().resolve(ctx, cfg, Boolean.TRUE));
        hold.applyTheme(new ThemeResolver().resolve(ctx, cfg, Boolean.FALSE));
        hold.updateBottomInset(24);
        assertEquals(24, ((android.view.ViewGroup.MarginLayoutParams) binding.layoutHoldMicBubble.getLayoutParams()).bottomMargin);

        hold.applyDragFeedback(-50f, 0f);
        assertTrue(binding.layoutHoldSlideCancel.getTranslationX() < 0f);

        hold.resetImmediate();
        assertEquals(0f, binding.layoutHoldSlideCancel.getTranslationX(), 0.001f);
        assertEquals(View.GONE, binding.layoutHoldRecordingBar.getVisibility());
        assertEquals(View.GONE, binding.layoutRecordingLockPill.getVisibility());
        assertEquals(View.GONE, binding.layoutHoldMicBubble.getVisibility());
    }
}
