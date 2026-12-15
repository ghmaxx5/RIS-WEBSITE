package com.risschool.portal;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import androidx.core.app.ActivityCompat;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.util.ArrayList;
import java.util.List;

/**
 * Capacitor Native Bridge for RIS School App:
 * - Direct NotificationCompat alerts (sound + vibration + high-importance channels)
 * - Safe Android 13+ POST_NOTIFICATIONS 3-state permission workflow
 * - WorkManager background Supabase sync coordination & deep-linking
 */
@CapacitorPlugin(
    name = "RisNative",
    permissions = {
        @Permission(
            strings = { Manifest.permission.POST_NOTIFICATIONS },
            alias = RisNativePlugin.NOTIF_ALIAS
        )
    }
)
public class RisNativePlugin extends Plugin {

    static final String NOTIF_ALIAS = "notifications";
    private static RisNativePlugin activeInstance;

    @Override
    public void load() {
        super.load();
        activeInstance = this;
        RisNotificationHelper.createChannels(getContext());
        NoticeSyncScheduler.ensurePeriodicSync(getContext());
    }

    public static void dispatchDeepLinkIfActive(String page, String noticeId) {
        if (activeInstance != null) {
            JSObject payload = new JSObject();
            payload.put("targetPage", page);
            payload.put("noticeId", noticeId != null ? noticeId : "");
            activeInstance.notifyListeners("deepLinkNavigate", payload, true);
        }
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        RisNotificationHelper.createChannels(getContext());
        NoticeSyncPrefs prefs = new NoticeSyncPrefs(getContext());

        boolean allowed = RisNotificationHelper.areNotificationsAllowed(getContext());
        String permText = allowed ? "granted" : "denied";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionState state = getPermissionState(NOTIF_ALIAS);
            if (state != null) {
                permText = state.toString();
            }
        }

        JSObject res = new JSObject();
        res.put("isNative", true);
        res.put("notificationsAllowed", allowed);
        res.put("permissionState", permText);
        res.put("lastSyncEpochMs", prefs.getLastSyncEpochMs());
        res.put("sdkInt", Build.VERSION.SDK_INT);
        call.resolve(res);
    }

    @PluginMethod
    public void requestNotificationPermission(PluginCall call) {
        RisNotificationHelper.createChannels(getContext());
        NoticeSyncScheduler.ensurePeriodicSync(getContext());

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            JSObject res = new JSObject();
            res.put("granted", RisNotificationHelper.areNotificationsAllowed(getContext()));
            res.put("permanentlyDenied", false);
            call.resolve(res);
            return;
        }

        if (RisNotificationHelper.areNotificationsAllowed(getContext())) {
            JSObject res = new JSObject();
            res.put("granted", true);
            res.put("permanentlyDenied", false);
            call.resolve(res);
            return;
        }

        requestPermissionForAlias(NOTIF_ALIAS, call, "onNotificationPermissionResult");
    }

    @PermissionCallback
    private void onNotificationPermissionResult(PluginCall call) {
        boolean granted = RisNotificationHelper.areNotificationsAllowed(getContext());
        boolean rationale = false;
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && getActivity() != null) {
            rationale = ActivityCompat.shouldShowRequestPermissionRationale(
                getActivity(),
                Manifest.permission.POST_NOTIFICATIONS
            );
        }

        JSObject res = new JSObject();
        res.put("granted", granted);
        res.put("shouldShowRationale", rationale);
        res.put("permanentlyDenied", !granted && !rationale);
        call.resolve(res);
    }

    @PluginMethod
    public void openNotificationSettings(PluginCall call) {
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getContext().getPackageName());
        } else {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", getContext().getPackageName(), null));
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(intent);
        call.resolve();
    }

    @PluginMethod
    public void showNoticeNotification(PluginCall call) {
        String id = call.getString("id", "notice-" + System.currentTimeMillis());
        String title = call.getString("title", "RIS School Notice");
        String body = call.getString("body", "");
        String priority = call.getString("priority", "normal");
        String authorName = call.getString("authorName", "RIS Faculty");
        String targetAudience = call.getString("targetAudience", "Whole School");

        NoticeSyncPrefs prefs = new NoticeSyncPrefs(getContext());
        boolean isTest = id != null && id.startsWith("test-");
        if (!isTest && prefs.hasNotified(id)) {
            JSObject res = new JSObject();
            res.put("posted", false);
            res.put("alreadyNotified", true);
            res.put("notificationsAllowed", RisNotificationHelper.areNotificationsAllowed(getContext()));
            call.resolve(res);
            return;
        }

        boolean posted = RisNotificationHelper.showNoticeNotification(
            getContext(),
            id,
            title,
            body,
            priority,
            authorName,
            targetAudience
        );
        if (posted && !isTest) {
            prefs.markNotified(id);
        }

        JSObject res = new JSObject();
        res.put("posted", posted);
        res.put("notificationsAllowed", RisNotificationHelper.areNotificationsAllowed(getContext()));
        call.resolve(res);
    }

    @PluginMethod
    public void syncNoticeContext(PluginCall call) {
        NoticeSyncPrefs prefs = new NoticeSyncPrefs(getContext());

        String supabaseUrl = call.getString("supabaseUrl", null);
        String supabaseKey = call.getString("supabaseKey", null);
        if (supabaseUrl != null || supabaseKey != null) {
            prefs.setSupabaseConfig(supabaseUrl, supabaseKey);
        }

        String userId = call.getString("userId", "");
        String userRole = call.getString("userRole", "");
        String classId = call.getString("classId", "");
        prefs.setUserContext(userId, userRole, classId);

        JSArray knownArr = call.getArray("knownNoticeIds");
        boolean hasSeeded = Boolean.TRUE.equals(call.getBoolean("hasSeeded", false));
        if (knownArr != null) {
            List<String> knownList = new ArrayList<>();
            for (int i = 0; i < knownArr.length(); i++) {
                String nid = knownArr.optString(i, "");
                if (!nid.isEmpty()) knownList.add(nid);
            }
            if (!knownList.isEmpty()) {
                prefs.mergeSeenNoticeIds(knownList);
            } else if (hasSeeded) {
                prefs.setSeededInitialNotices(true);
            }
        } else if (hasSeeded) {
            prefs.setSeededInitialNotices(true);
        }

        JSArray deletedArr = call.getArray("deletedNoticeIds");
        if (deletedArr != null) {
            List<String> deletedList = new ArrayList<>();
            for (int i = 0; i < deletedArr.length(); i++) {
                String did = deletedArr.optString(i, "");
                if (!did.isEmpty()) deletedList.add(did);
            }
            prefs.setDeletedNoticeIds(deletedList);
        }

        NoticeSyncScheduler.ensurePeriodicSync(getContext());
        call.resolve();
    }

    @PluginMethod
    public void checkPendingDeepLink(PluginCall call) {
        NoticeSyncPrefs prefs = new NoticeSyncPrefs(getContext());
        String[] pending = prefs.consumePendingDeepLink();
        JSObject res = new JSObject();
        if (pending != null) {
            res.put("targetPage", pending[0]);
            res.put("noticeId", pending[1]);
        } else {
            res.put("targetPage", "");
            res.put("noticeId", "");
        }
        call.resolve(res);
    }

    @PluginMethod
    public void runBackgroundCheckNow(PluginCall call) {
        NoticeSyncScheduler.triggerImmediateSync(getContext());
        JSObject res = new JSObject();
        res.put("scheduled", true);
        call.resolve(res);
    }
}
