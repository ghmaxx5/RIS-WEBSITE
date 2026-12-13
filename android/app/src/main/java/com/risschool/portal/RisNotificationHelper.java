package com.risschool.portal;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

/**
 * Native Android NotificationManager helper following Android 8.0+ Channel and
 * Android 13+ POST_NOTIFICATIONS best practices.
 */
public final class RisNotificationHelper {

    private static final String TAG = "RisNotificationHelper";

    public static final String CHANNEL_GENERAL_ID = "ris_general_notices_v2";
    public static final String CHANNEL_URGENT_ID = "ris_urgent_notices_v2";

    public static final String EXTRA_TARGET_PAGE = "ris_target_page";
    public static final String EXTRA_NOTICE_ID = "ris_notice_id";
    public static final String EXTRA_INTERNAL_SOURCE = "ris_internal_source";
    public static final String SOURCE_NOTIFICATION = "ris_notification_shade";

    private RisNotificationHelper() {}

    public static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;

        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;

        // Clean up legacy buggy channels from earlier builds so Settings stays tidy
        try {
            nm.deleteNotificationChannel("ris_notices_channel");
            nm.deleteNotificationChannel("ris_school_notices");
        } catch (Exception ignored) {}

        Uri soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        AudioAttributes audioAttributes = new AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build();

        // 1. General School Announcements (HIGH importance -> sound + banner + shade)
        NotificationChannel general = new NotificationChannel(
            CHANNEL_GENERAL_ID,
            context.getString(R.string.channel_general_name),
            NotificationManager.IMPORTANCE_HIGH
        );
        general.setDescription(context.getString(R.string.channel_general_desc));
        general.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        general.enableVibration(true);
        general.setVibrationPattern(new long[] { 0, 200, 100, 200 });
        general.enableLights(true);
        general.setLightColor(Color.parseColor("#2563EB"));
        general.setShowBadge(true);
        if (soundUri != null) {
            general.setSound(soundUri, audioAttributes);
        }
        nm.createNotificationChannel(general);

        // 2. Urgent School Alerts (HIGH importance -> urgent vibration & sound)
        NotificationChannel urgent = new NotificationChannel(
            CHANNEL_URGENT_ID,
            context.getString(R.string.channel_urgent_name),
            NotificationManager.IMPORTANCE_HIGH
        );
        urgent.setDescription(context.getString(R.string.channel_urgent_desc));
        urgent.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        urgent.enableVibration(true);
        urgent.setVibrationPattern(new long[] { 0, 300, 120, 300, 120, 300 });
        urgent.enableLights(true);
        urgent.setLightColor(Color.parseColor("#E11D48"));
        urgent.setShowBadge(true);
        if (soundUri != null) {
            urgent.setSound(soundUri, audioAttributes);
        }
        nm.createNotificationChannel(urgent);
    }

    public static boolean areNotificationsAllowed(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            int state = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS);
            if (state != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    public static boolean showNoticeNotification(
        Context context,
        String noticeId,
        String title,
        String body,
        String priority,
        String authorName,
        String targetAudience
    ) {
        createChannels(context);

        if (!areNotificationsAllowed(context)) {
            Log.w(TAG, "Cannot post notification: POST_NOTIFICATIONS or app notifications disabled.");
            return false;
        }

        boolean isUrgent = "urgent".equalsIgnoreCase(priority) || "important".equalsIgnoreCase(priority);
        String channelId = isUrgent ? CHANNEL_URGENT_ID : CHANNEL_GENERAL_ID;
        int accentColor = isUrgent ? Color.parseColor("#E11D48") : Color.parseColor("#2563EB");

        String safeId = (noticeId != null && !noticeId.trim().isEmpty())
            ? noticeId.trim()
            : ("notice-" + System.currentTimeMillis());
        int notificationId = Math.abs(safeId.hashCode());
        if (notificationId == 0) notificationId = (int) (System.currentTimeMillis() & 0x7FFFFFFF);

        // Explicit immutable PendingIntent targeting MainActivity
        Intent launchIntent = new Intent(context, MainActivity.class);
        launchIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        launchIntent.putExtra(EXTRA_INTERNAL_SOURCE, SOURCE_NOTIFICATION);
        launchIntent.putExtra(EXTRA_TARGET_PAGE, "notices");
        launchIntent.putExtra(EXTRA_NOTICE_ID, safeId);

        PendingIntent pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        String safeTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "RIS School Notice";
        String safeBody = (body != null && !body.trim().isEmpty()) ? body.trim() : "Open RIS School App to view details.";

        StringBuilder summaryBuilder = new StringBuilder();
        if (authorName != null && !authorName.trim().isEmpty()) {
            summaryBuilder.append(authorName.trim());
        } else {
            summaryBuilder.append("Rose International School");
        }
        if (targetAudience != null && !targetAudience.trim().isEmpty()) {
            summaryBuilder.append(" • ").append(targetAudience.trim());
        }

        Uri defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_notice)
            .setLargeIcon(BitmapFactory.decodeResource(context.getResources(), R.mipmap.ic_launcher))
            .setColor(accentColor)
            .setContentTitle(safeTitle)
            .setContentText(safeBody)
            .setStyle(
                new NotificationCompat.BigTextStyle()
                    .bigText(safeBody)
                    .setSummaryText(summaryBuilder.toString())
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(pendingIntent);

        if (defaultSound != null) {
            builder.setSound(defaultSound);
        }

        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build());
            Log.i(TAG, "Posted native notification #" + notificationId + " on channel " + channelId);
            return true;
        } catch (SecurityException se) {
            Log.e(TAG, "SecurityException posting notification", se);
            return false;
        }
    }
}
