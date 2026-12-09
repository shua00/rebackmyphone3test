package com.example.devicefinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.AlarmManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;

import java.lang.reflect.Field;
import java.util.List;

@RunWith(org.robolectric.RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServiceTaskRemovedTest {

    @Test
    public void taskRemovedRequestsDelayedAlarmAndFallbackJob() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        try {
            TrackingService service = controller.get();

            Field lastRemoved = TrackingService.class.getDeclaredField("lastOnTaskRemovedTime");
            lastRemoved.setAccessible(true);
            lastRemoved.setLong(null, 0L);

            AlarmManager alarmManager =
                    (AlarmManager) service.getSystemService(android.content.Context.ALARM_SERVICE);
            ShadowAlarmManager alarmShadow = Shadows.shadowOf(alarmManager);
            alarmShadow.getScheduledAlarms().clear();

            JobScheduler jobScheduler =
                    (JobScheduler) service.getSystemService(
                            android.content.Context.JOB_SCHEDULER_SERVICE);
            jobScheduler.cancelAll();

            long before = System.currentTimeMillis();
            service.onTaskRemoved(new Intent("test.task.removed"));
            long after = System.currentTimeMillis();

            List<ShadowAlarmManager.ScheduledAlarm> alarms =
                    alarmShadow.getScheduledAlarms();
            assertEquals("TaskRemoved must request exactly one delayed rescue alarm", 1,
                    alarms.size());
            ShadowAlarmManager.ScheduledAlarm alarm = alarms.get(0);
            assertEquals(AlarmManager.RTC_WAKEUP, alarm.type);
            assertNotNull("rescue alarm must carry a PendingIntent", alarm.operation);
            assertTrue("rescue alarm must use the configured two-second delay",
                    alarm.triggerAtTime >= before + 2000L
                            && alarm.triggerAtTime <= after + 2500L);

            JobInfo rescueJob = null;
            for (JobInfo job : jobScheduler.getAllPendingJobs()) {
                if (job.getId() == 10087) rescueJob = job;
            }
            assertNotNull("TaskRemoved must request the fallback KeepAliveJobService job",
                    rescueJob);
            assertEquals(new ComponentName(service, KeepAliveJobService.class),
                    rescueJob.getService());
            assertEquals("fallback job must use the same configured delay",
                    2000L, rescueJob.getMinLatencyMillis());

            service.onTaskRemoved(new Intent("test.task.removed.duplicate"));
            assertEquals("the ten-minute throttle must suppress a second rescue alarm",
                    1, alarmShadow.getScheduledAlarms().size());
            assertEquals("the ten-minute throttle must suppress a second rescue job",
                    1, jobScheduler.getAllPendingJobs().size());
        } finally {
            controller.destroy();
        }
    }
}
