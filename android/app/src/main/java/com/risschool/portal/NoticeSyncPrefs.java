package com.risschool.portal;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Thread-safe SharedPreferences store shared between MainActivity, RisNativePlugin,
 * and background WorkManager NoticeSyncWorker.
 */
public final class NoticeSyncPrefs {

    private static final String PREFS_NAME = "RisNativePrefs";
    private static final String KEY_SUPABASE_URL = "supabase_url";
    private static final String KEY_SUPABASE_KEY = "supabase_key";
    private static final String KEY_USER_ID = "user_id";
    private static final String KEY_USER_ROLE = "user_role";
    private static final String KEY_USER_CLASS_ID = "user_class_id";
    private static final String KEY_SEEN_IDS = "seen_notice_ids";
    private static final String KEY_NOTIFIED_IDS = "notified_notice_ids";
    private static final String KEY_DELETED_IDS = "deleted_notice_ids";
    private static final String KEY_SEEDED = "has_seeded_initial_notices";
    private static final String KEY_LAST_SYNC_MS = "last_sync_ms";
    private static final String KEY_PENDING_PAGE = "pending_deep_link_page";
    private static final String KEY_PENDING_NOTICE_ID = "pending_deep_link_notice_id";

    public static final String DEFAULT_SUPABASE_URL = "https://lkfadbzppxypxfdlepkl.supabase.co";
    public static final String DEFAULT_SUPABASE_KEY = "sb_publishable_4daF2w1rRyvUWxA5_l7--w_DIQcOo-g";
    private static final String RETIRED_SUPABASE_HOST = "mqrytfngbnwxolatcnng.supabase.co";

    private static final int MAX_TRACKED_IDS = 250;

    private final SharedPreferences prefs;

    public NoticeSyncPrefs(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public String getSupabaseUrl() {
        String url = prefs.getString(KEY_SUPABASE_URL, DEFAULT_SUPABASE_URL);
        if (url == null || url.trim().isEmpty() || url.contains(RETIRED_SUPABASE_HOST)) {
            return DEFAULT_SUPABASE_URL;
        }
        return url.trim().replaceAll("/+$", "");
    }

    public String getSupabaseKey() {
        String url = prefs.getString(KEY_SUPABASE_URL, "");
        if (url != null && url.contains(RETIRED_SUPABASE_HOST)) {
            return DEFAULT_SUPABASE_KEY;
        }
        String key = prefs.getString(KEY_SUPABASE_KEY, DEFAULT_SUPABASE_KEY);
        if (key == null || key.trim().isEmpty()) return DEFAULT_SUPABASE_KEY;
        return key.trim();
    }

    public void setSupabaseConfig(String url, String key) {
        SharedPreferences.Editor editor = prefs.edit();
        if (url != null && url.trim().startsWith("https://") && !url.contains(RETIRED_SUPABASE_HOST)) {
            editor.putString(KEY_SUPABASE_URL, url.trim().replaceAll("/+$", ""));
            if (key != null && !key.trim().isEmpty()) {
                editor.putString(KEY_SUPABASE_KEY, key.trim());
            }
        }
        editor.apply();
    }

    public void setUserContext(String userId, String role, String classId) {
        prefs.edit()
            .putString(KEY_USER_ID, userId != null ? userId : "")
            .putString(KEY_USER_ROLE, role != null ? role : "")
            .putString(KEY_USER_CLASS_ID, classId != null ? classId : "")
            .apply();
    }

    public String getUserId() {
        return prefs.getString(KEY_USER_ID, "");
    }

    public String getUserRole() {
        return prefs.getString(KEY_USER_ROLE, "");
    }

    public String getUserClassId() {
        return prefs.getString(KEY_USER_CLASS_ID, "");
    }

    public boolean hasSeededInitialNotices() {
        return prefs.getBoolean(KEY_SEEDED, false);
    }

    public void setSeededInitialNotices(boolean seeded) {
        prefs.edit().putBoolean(KEY_SEEDED, seeded).apply();
    }

    public Set<String> getSeenNoticeIds() {
        return readIdSet(KEY_SEEN_IDS);
    }

    public synchronized void mergeSeenNoticeIds(List<String> ids) {
        if (ids == null) return;
        if (!ids.isEmpty()) {
            Set<String> merged = new LinkedHashSet<>(ids);
            merged.addAll(readIdSet(KEY_SEEN_IDS));
            writeIdSet(KEY_SEEN_IDS, merged);
        }
        prefs.edit().putBoolean(KEY_SEEDED, true).apply();
    }

    public boolean hasNotified(String id) {
        if (id == null || id.isEmpty()) return false;
        return readIdSet(KEY_NOTIFIED_IDS).contains(id);
    }

    public synchronized void markNotified(String id) {
        if (id == null || id.isEmpty()) return;
        Set<String> merged = new LinkedHashSet<>();
        merged.add(id);
        merged.addAll(readIdSet(KEY_NOTIFIED_IDS));
        writeIdSet(KEY_NOTIFIED_IDS, merged);
    }

    public Set<String> getDeletedNoticeIds() {
        return readIdSet(KEY_DELETED_IDS);
    }

    public synchronized void setDeletedNoticeIds(List<String> ids) {
        if (ids == null) {
            prefs.edit().remove(KEY_DELETED_IDS).apply();
            return;
        }
        writeIdSet(KEY_DELETED_IDS, new LinkedHashSet<>(ids));
    }

    public long getLastSyncEpochMs() {
        return prefs.getLong(KEY_LAST_SYNC_MS, 0L);
    }

    public void setLastSyncEpochMs(long epochMs) {
        prefs.edit().putLong(KEY_LAST_SYNC_MS, epochMs).apply();
    }

    public void setPendingDeepLink(String page, String noticeId) {
        prefs.edit()
            .putString(KEY_PENDING_PAGE, page != null ? page : "")
            .putString(KEY_PENDING_NOTICE_ID, noticeId != null ? noticeId : "")
            .apply();
    }

    public String[] consumePendingDeepLink() {
        String page = prefs.getString(KEY_PENDING_PAGE, "");
        String noticeId = prefs.getString(KEY_PENDING_NOTICE_ID, "");
        if (page != null && !page.isEmpty()) {
            prefs.edit().remove(KEY_PENDING_PAGE).remove(KEY_PENDING_NOTICE_ID).apply();
            return new String[] { page, noticeId != null ? noticeId : "" };
        }
        return null;
    }

    private Set<String> readIdSet(String key) {
        Set<String> out = new LinkedHashSet<>();
        String raw = prefs.getString(key, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String id = arr.optString(i, "");
                if (!id.isEmpty()) out.add(id);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void writeIdSet(String key, Set<String> set) {
        JSONArray arr = new JSONArray();
        List<String> list = new ArrayList<>(set);
        int limit = Math.min(list.size(), MAX_TRACKED_IDS);
        for (int i = 0; i < limit; i++) {
            arr.put(list.get(i));
        }
        prefs.edit().putString(key, arr.toString()).apply();
    }
}
