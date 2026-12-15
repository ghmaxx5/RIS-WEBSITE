package com.risschool.portal;

import android.content.Context;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Background AndroidX WorkManager worker that polls Supabase notices even when
 * the app is closed or suspended, firing native NotificationCompat alerts.
 */
public class NoticeSyncWorker extends Worker {

    private static final String TAG = "NoticeSyncWorker";

    public NoticeSyncWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        NoticeSyncPrefs prefs = new NoticeSyncPrefs(context);

        HttpURLConnection conn = null;
        try {
            String baseUrl = prefs.getSupabaseUrl();
            String anonKey = prefs.getSupabaseKey();
            String endpoint =
                baseUrl +
                "/rest/v1/notices?select=id,title,content,priority,target_audience,author_id,author_name,created_at&order=created_at.desc&limit=25";

            URL url = new URL(endpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("apikey", anonKey);
            if (!anonKey.startsWith("sb_")) {
                conn.setRequestProperty("Authorization", "Bearer " + anonKey);
            }
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                Log.w(TAG, "Supabase HTTP " + code + " during background notice check");
                return getRunAttemptCount() < 3 ? Result.retry() : Result.failure();
            }

            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)
            )) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }

            JSONArray notices = new JSONArray(sb.toString());
            prefs.setLastSyncEpochMs(System.currentTimeMillis());

            List<String> fetchedIds = new ArrayList<>();
            for (int i = 0; i < notices.length(); i++) {
                JSONObject item = notices.optJSONObject(i);
                if (item != null) {
                    String id = item.optString("id", "");
                    if (!id.isEmpty()) fetchedIds.add(id);
                }
            }

            // First ever background sync before WebView has opened: seed IDs quietly
            if (!prefs.hasSeededInitialNotices()) {
                prefs.mergeSeenNoticeIds(fetchedIds);
                Log.i(TAG, "Seeded " + fetchedIds.size() + " initial notices silently.");
                return Result.success();
            }

            Set<String> seenIds = prefs.getSeenNoticeIds();
            Set<String> deletedIds = prefs.getDeletedNoticeIds();
            String currentUserId = prefs.getUserId();
            String currentUserRole = prefs.getUserRole();
            String currentUserClassId = prefs.getUserClassId();

            int postedCount = 0;
            // Iterate oldest -> newest among the top 25 so notifications arrive in order
            for (int i = notices.length() - 1; i >= 0; i--) {
                JSONObject item = notices.optJSONObject(i);
                if (item == null) continue;

                String id = item.optString("id", "");
                if (id.isEmpty() || seenIds.contains(id) || deletedIds.contains(id)) continue;

                String authorId = item.optString("author_id", "");
                if (!currentUserId.isEmpty() && currentUserId.equals(authorId)) {
                    continue;
                }

                String audience = item.optString("target_audience", "Whole School");
                if ("student".equalsIgnoreCase(currentUserRole) && !matchesStudentAudience(audience, currentUserClassId)) {
                    continue;
                }

                if (postedCount >= 5) break;

                String priority = item.optString("priority", "normal");
                String rawTitle = item.optString("title", "New School Notice");
                String prefix = "urgent".equalsIgnoreCase(priority)
                    ? "\uD83D\uDEA8 URGENT: "
                    : ("important".equalsIgnoreCase(priority) ? "\u26A1 " : "\uD83D\uDCE2 ");

                if (postedCount > 0) {
                    // Android 8.1+ limits notification sounds to 1 per second per app
                    try {
                        Thread.sleep(1100);
                    } catch (InterruptedException ignored) {}
                }

                boolean shown = RisNotificationHelper.showNoticeNotification(
                    context,
                    id,
                    prefix + rawTitle,
                    item.optString("content", ""),
                    priority,
                    item.optString("author_name", "RIS Faculty"),
                    audience
                );
                if (shown) {
                    prefs.markNotified(id);
                    postedCount++;
                }
            }

            prefs.mergeSeenNoticeIds(fetchedIds);
            Log.i(TAG, "Background sync complete. Fetched=" + fetchedIds.size() + ", Notified=" + postedCount);
            return Result.success();
        } catch (Exception e) {
            Log.w(TAG, "Background notice sync failed: " + e.getMessage());
            return getRunAttemptCount() < 3 ? Result.retry() : Result.failure();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private boolean matchesStudentAudience(String audience, String classId) {
        if (audience == null || audience.isEmpty()) return true;
        if ("Whole School".equalsIgnoreCase(audience)) return true;
        if (classId == null || classId.isEmpty()) return !"Staff Only".equalsIgnoreCase(audience);
        return audience.equalsIgnoreCase(classId) || audience.equalsIgnoreCase("Class " + classId);
    }
}
