package com.risschool.portal;

import android.content.Context;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import java.util.concurrent.TimeUnit;

/**
 * Coordinates AndroidX WorkManager periodic background notice syncing and
 * immediate/delayed sync requests.
 */
public final class NoticeSyncScheduler {

    private static final String PERIODIC_WORK_NAME = "ris_notice_periodic_sync";
    private static final String BG_CHECK_WORK_NAME = "ris_notice_background_check";
    private static final String IMMEDIATE_WORK_NAME = "ris_notice_immediate_sync";

    private NoticeSyncScheduler() {}

    public static void ensurePeriodicSync(Context context) {
        Constraints constraints = new Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build();

        PeriodicWorkRequest periodicRequest = new PeriodicWorkRequest.Builder(
            NoticeSyncWorker.class,
            15,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag("ris_notice_sync")
            .build();

        WorkManager.getInstance(context.getApplicationContext()).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            periodicRequest
        );
    }

    public static void triggerDelayedBackgroundSync(Context context) {
        Constraints constraints = new Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build();

        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(NoticeSyncWorker.class)
            .setConstraints(constraints)
            .setInitialDelay(45, TimeUnit.SECONDS)
            .addTag("ris_notice_sync")
            .build();

        WorkManager.getInstance(context.getApplicationContext()).enqueueUniqueWork(
            BG_CHECK_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        );
    }

    public static void triggerImmediateSync(Context context) {
        Constraints constraints = new Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build();

        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(NoticeSyncWorker.class)
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag("ris_notice_sync")
            .build();

        WorkManager.getInstance(context.getApplicationContext()).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        );
    }
}
