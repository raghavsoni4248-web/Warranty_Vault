package com.example.warrantyvault

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Locale

object AlarmScheduler {

    fun syncAllAlarms(context: Context, dbHelper: DatabaseHelper) {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val now = System.currentTimeMillis()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val dayMillis = 24L * 60L * 60L * 1000L

        val cursor = dbHelper.getAllItems()
        while (cursor.moveToNext()) {
            val id = cursor.getInt(cursor.getColumnIndexOrThrow(DatabaseHelper.COLUMN_ID))
            val name = cursor.getString(cursor.getColumnIndexOrThrow(DatabaseHelper.COLUMN_ITEM_NAME))
            val expiryStr = cursor.getString(cursor.getColumnIndexOrThrow(DatabaseHelper.COLUMN_CALCULATED_EXPIRATION)) ?: continue
            val expDate = sdf.parse(expiryStr) ?: continue

            val thresholds = listOf(
                30 to (30L * dayMillis),
                15 to (15L * dayMillis),
                1 to (1L * dayMillis)
            )

            thresholds.forEachIndexed { index, (daysLeft, offset) ->
                val reqCode = (id * 100) + index
                val intent = Intent(context, AlarmReceiver::class.java).apply {
                    putExtra("item_name", name)
                    putExtra("days_left", daysLeft)
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    reqCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                alarmManager.cancel(pendingIntent)

                val triggerAt = expDate.time - offset
                if (triggerAt > now) {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
                }
            }
        }
        cursor.close()

        val tasks = dbHelper.getAllMaintenanceTasks()
        for (task in tasks) {
            val reqCode = 50000 + task.taskId.toInt()
            val intent = Intent(context, AlarmReceiver::class.java).apply {
                putExtra("item_name", task.title)
                putExtra("days_left", 0)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pendingIntent)

            if (task.isPaused) continue
            val dueStr = if (task.snoozedUntil.isNotEmpty()) task.snoozedUntil else task.nextDueDate
            val dueDate = sdf.parse(dueStr) ?: continue
            if (dueDate.time > now) {
                alarmManager.set(AlarmManager.RTC_WAKEUP, dueDate.time, pendingIntent)
            }
        }
    }
}