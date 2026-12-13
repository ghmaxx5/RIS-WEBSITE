package com.risschool.portal;

import android.content.Intent;
import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    private boolean bridgeReady = false;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(RisNativePlugin.class);
        super.onCreate(savedInstanceState);
        bridgeReady = true;

        RisNotificationHelper.createChannels(this);
        NoticeSyncScheduler.ensurePeriodicSync(this);
        handleNotificationIntent(getIntent(), false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // BridgeActivity.load() invokes onNewIntent during super.onCreate before JS mounts;
        // store pending deep link during cold start, dispatch live event only on true warm resume.
        handleNotificationIntent(intent, bridgeReady);
    }

    @Override
    public void onStop() {
        super.onStop();
        if (!isChangingConfigurations()) {
            NoticeSyncScheduler.triggerDelayedBackgroundSync(this);
        }
    }

    private void handleNotificationIntent(Intent intent, boolean isWarmStart) {
        if (intent == null) return;
        String source = intent.getStringExtra(RisNotificationHelper.EXTRA_INTERNAL_SOURCE);
        if (!RisNotificationHelper.SOURCE_NOTIFICATION.equals(source)) {
            return;
        }

        String targetPage = intent.getStringExtra(RisNotificationHelper.EXTRA_TARGET_PAGE);
        if (!"notices".equals(targetPage)) {
            return;
        }

        String noticeId = intent.getStringExtra(RisNotificationHelper.EXTRA_NOTICE_ID);
        // Consume extras so rotation / re-create won't replay navigation
        intent.removeExtra(RisNotificationHelper.EXTRA_INTERNAL_SOURCE);
        intent.removeExtra(RisNotificationHelper.EXTRA_TARGET_PAGE);

        if (isWarmStart) {
            RisNativePlugin.dispatchDeepLinkIfActive(targetPage, noticeId);
        } else {
            new NoticeSyncPrefs(this).setPendingDeepLink(targetPage, noticeId);
        }
    }
}
