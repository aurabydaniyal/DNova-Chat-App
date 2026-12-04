package com.example.dnova;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.view.View;
import android.widget.ImageButton;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.ui.about.AboutHelpActivity;
import com.example.dnova.ui.auth.UsernameSetupActivity;
import com.example.dnova.ui.call.VoiceCallActivity;
import com.example.dnova.ui.chat.ChatActivity;
import com.example.dnova.ui.files.FileTransferActivity;
import com.example.dnova.ui.onboarding.OnboardingActivity;
import com.example.dnova.ui.onboarding.SplashActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/**
 * Verifies DnovaApplication startup, ServiceLocator wiring, and every Activity's
 * inflation/lifecycle launch without uncaught runtime exceptions (guards release APK startup).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = DnovaApplication.class)
public class AppLaunchAndUiSmokeTest {

    @Test
    public void applicationAndServiceLocatorInitializeCleanly() {
        DnovaApplication app = DnovaApplication.getInstance();
        assertNotNull(app);
        ServiceLocator services = app.getServices();
        assertNotNull(services);
        assertNotNull(services.database);
        assertNotNull(services.connectionManager);
        assertNotNull(services.messagingRepository);
        assertNotNull(services.fileTransferRepository);
        assertNotNull(services.voiceCallManager);
        assertNotNull(services.vpnManager);
    }

    @Test
    public void splashOnboardingAndUsernameSetupLaunchWithoutErrors() {
        try (ActivityController<SplashActivity> splash = Robolectric.buildActivity(SplashActivity.class).setup()) {
            assertNotNull(splash.get().findViewById(android.R.id.content));
        }
        try (ActivityController<OnboardingActivity> onboarding = Robolectric.buildActivity(OnboardingActivity.class).setup()) {
            assertNotNull(onboarding.get().findViewById(android.R.id.content));
        }
        try (ActivityController<UsernameSetupActivity> setup = Robolectric.buildActivity(UsernameSetupActivity.class).setup()) {
            assertNotNull(setup.get().findViewById(android.R.id.content));
        }
    }

    @Test
    public void mainChatCallFilesAndAboutActivitiesLaunchCleanly() {
        try (ActivityController<MainActivity> main = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = main.get();
            assertNotNull(activity.findViewById(R.id.bottomNavigation));
            activity.navigateToDiscoverTab();
            activity.navigateToVpnTab();
        }

        Intent chatIntent = ChatActivity.createIntent(
                DnovaApplication.getInstance(), "Peer_01", "peer_01");
        try (ActivityController<ChatActivity> chat = Robolectric.buildActivity(ChatActivity.class, chatIntent).setup()) {
            ChatActivity c = chat.get();
            ImageButton btnMic = c.findViewById(R.id.btnMic);
            ImageButton btnSend = c.findViewById(R.id.btnSend);
            ImageButton btnCall = c.findViewById(R.id.btnVoiceCall);
            assertNotNull(btnMic);
            assertNotNull(btnSend);
            assertNotNull(btnCall);
            assertTrue(btnMic.getVisibility() == View.VISIBLE);
            assertTrue(btnSend.getVisibility() == View.GONE);
        }

        try (ActivityController<VoiceCallActivity> call = Robolectric.buildActivity(VoiceCallActivity.class).setup()) {
            // When VoiceCallManager is IDLE, VoiceCallActivity finishes safely without crashing
            assertNotNull(call.get());
            assertTrue(call.get().isFinishing());
        }

        try (ActivityController<FileTransferActivity> files = Robolectric.buildActivity(FileTransferActivity.class).setup()) {
            assertNotNull(files.get());
            assertFalse(files.get().isFinishing());
        }

        try (ActivityController<AboutHelpActivity> about = Robolectric.buildActivity(AboutHelpActivity.class).setup()) {
            assertNotNull(about.get());
            assertFalse(about.get().isFinishing());
        }

        assertEqualsCheck();
    }

    private static void assertEqualsCheck() {
        assertTrue(DnovaConstants.MSG_TYPE_VOICE.equals("VOICE"));
        assertTrue(DnovaConstants.MSG_TYPE_CALL.equals("CALL"));
    }
}
