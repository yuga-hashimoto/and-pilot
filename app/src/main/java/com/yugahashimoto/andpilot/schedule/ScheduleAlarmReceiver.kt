package com.yugahashimoto.andpilot.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ScheduleAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val pendingResult = goAsync()
        val manager = ScheduleManager(context.applicationContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    -> {
                        manager.rescheduleAllEnabled()
                    }
                    ACTION_RUN_SCHEDULE -> {
                        val scheduleId = intent.getStringExtra(EXTRA_SCHEDULE_ID)
                        if (!scheduleId.isNullOrBlank()) {
                            manager.triggerImmediateRun(scheduleId)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_RUN_SCHEDULE = "com.yugahashimoto.andpilot.ACTION_RUN_SCHEDULE"
        const val EXTRA_SCHEDULE_ID = "extra_schedule_id"
    }
}
