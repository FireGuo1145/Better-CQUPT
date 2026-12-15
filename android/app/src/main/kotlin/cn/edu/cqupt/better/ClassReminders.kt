package cn.edu.cqupt.better

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import cn.edu.cqupt.better.data.DAY_MS
import cn.edu.cqupt.better.data.ScheduleItem
import cn.edu.cqupt.better.data.jsonOf
import cn.edu.cqupt.better.data.objects
import cn.edu.cqupt.better.data.text
import org.json.JSONArray
import kotlin.math.ceil

internal val leadOptions = listOf(5, 10, 15, 20, 30)

internal data class Reminder(
    val title: String, val location: String, val range: String, val todo: Boolean,
    val start: Long, val end: Long,
) {
    fun json() = jsonOf(
        "title" to title, "location" to location, "timeRange" to range,
        "kind" to if (todo) "todo" else "lesson", "startMs" to start, "endMs" to end,
    )
}

internal fun remindersFor(items: List<ScheduleItem>, now: Long): List<Reminder> = items.asSequence()
    .filter { it.endMs > now && it.startMs <= now + 14 * DAY_MS }
    .sortedBy { it.startMs }.take(80)
    .map { Reminder(it.title, it.location, it.timeRange, it.isTodo, it.startMs, it.endMs) }
    .toList()

internal data class ReminderState(val active: Reminder?, val nextAlarm: Long?)

internal fun reminderState(items: List<Reminder>, now: Long, lead: Int): ReminderState {
    val current = items.filter { it.start <= now && it.end > now }.minByOrNull { it.end }
    if (current != null) return ReminderState(current, current.end)
    val next = items.filter { it.start > now }.minByOrNull { it.start } ?: return ReminderState(null, null)
    val window = next.start - lead * 60_000L
    return if (window <= now) ReminderState(next, next.start) else ReminderState(null, window)
}

private const val CLASS_CHANNEL = "live-class-updates"
private const val NOTICE_ID = 2002
private const val ACTION_TICK = "cn.edu.cqupt.better.action.CLASS_REMINDER_TICK"
private fun Context.reminderPrefs() = getSharedPreferences("better_class_reminder_v1", Context.MODE_PRIVATE)

internal fun Context.notificationsAllowed(): Boolean {
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
        return false
    }
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 ||
        manager.getNotificationChannel(CLASS_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
}

internal fun Context.setClassReminders(lead: Int?, items: List<Reminder> = emptyList()) {
    reminderPrefs().edit {
        putBoolean("enabled", lead != null)
        putInt("leadMinutes", lead ?: 15)
        putString("itemsJson", JSONArray(items.map { it.json() }).toString())
    }
    updateReminders()
}

private fun Context.reminderWindow(now: Long): Pair<ReminderState, Int> {
    val prefs = reminderPrefs()
    val lead = prefs.getInt("leadMinutes", 15).coerceIn(1, 120)
    val entries = if (prefs.getBoolean("enabled", false) && notificationsAllowed()) {
        runCatching { JSONArray(prefs.getString("itemsJson", "[]")).objects() }.getOrDefault(emptyList())
    } else emptyList()
    val reminders = entries.map { row ->
        Reminder(row.text("title"), row.text("location"), row.text("timeRange"),
            row.text("kind") == "todo", row.optLong("startMs"), row.optLong("endMs"))
    }.filter { it.title.isNotBlank() && it.start > 0 && it.end > it.start }
    return reminderState(reminders, now, lead) to lead
}

internal fun Context.updateReminders() {
    val now = System.currentTimeMillis()
    val (state, lead) = reminderWindow(now)
    val alarm = getSystemService(AlarmManager::class.java)
    val pending = PendingIntent.getBroadcast(
        this, 20020, Intent(this, ClassReminderReceiver::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    // Reserve Doze wakeups for class boundaries. The live service handles minute updates.
    if (state.nextAlarm == null) alarm.cancel(pending)
    else {
        try {
            if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, state.nextAlarm, pending)
            } else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, state.nextAlarm, pending)
        } catch (_: SecurityException) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, state.nextAlarm, pending)
        }
    }
    val service = Intent(this, ClassReminderForegroundService::class.java)
    val manager = getSystemService(NotificationManager::class.java)
    if (state.active == null) {
        stopService(service)
        manager.cancel(NOTICE_ID)
    } else {
        startLiveOrNotify(state.active, now, lead) {
            ContextCompat.startForegroundService(this, service)
        }
    }
}

private inline fun Context.startLiveOrNotify(
    item: Reminder, now: Long, lead: Int, launch: () -> Unit,
): Boolean {
    try {
        launch()
        return true
    } catch (e: RuntimeException) {
        // Doze can disallow an FGS after a background alarm, even after scheduling succeeded.
        if (e !is IllegalStateException && e !is SecurityException) throw e
        if (notificationsAllowed()) {
            try { getSystemService(NotificationManager::class.java).notify(NOTICE_ID, reminderNotice(item, now, lead)) }
            catch (_: SecurityException) { /* Permission was revoked. */ }
        }
        return false
    }
}

private fun Context.reminderNotice(item: Reminder, now: Long, lead: Int): Notification {
    if (Build.VERSION.SDK_INT >= 26) {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CLASS_CHANNEL, "课前与上课实时提醒", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }
    val before = now < item.start
    val deadline = if (before) item.start else item.end
    val total = if (before) lead * 60_000L else item.end - item.start
    val minutes = ceil((deadline - now) / 60_000.0).toInt().coerceAtLeast(1)
    val progress = ((1.0 - (deadline - now).toDouble() / total) * 100).toInt().coerceIn(0, 100)
    val status = if (item.todo) {
        if (before) "即将开始" else "正在进行"
    } else if (before) "即将上课" else "正在上课"
    val intent = PendingIntent.getActivity(
        this, NOTICE_ID, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val builder = NotificationCompat.Builder(this, CLASS_CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_class)
        .setContentTitle("$status · ${item.title}")
        .setContentText(listOf(item.range, item.location).filter { it.isNotBlank() }.joinToString(" · "))
        .setSubText(if (before) "$minutes 分钟后开始" else "剩余 $minutes 分钟")
        .setContentIntent(intent).setCategory(NotificationCompat.CATEGORY_EVENT)
        .setOngoing(true).setOnlyAlertOnce(true).setSilent(!before)
        .setWhen(deadline).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        .setTimeoutAfter(deadline - now)
    if (Build.VERSION.SDK_INT >= 36) {
        val segment = NotificationCompat.ProgressStyle.Segment(100)
            .setColor(if (before) 0xFF38BDF8.toInt() else 0xFF4ADE80.toInt())
        builder.setRequestPromotedOngoing(true).setShortCriticalText(if (before) "${minutes}分后" else "剩${minutes}分")
            .setStyle(NotificationCompat.ProgressStyle().setStyledByProgress(true)
                .setProgressSegments(listOf(segment)).setProgress(progress))
    } else builder.setProgress(100, progress, false)
    return builder.build()
}

class ClassReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TICK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> context.updateReminders()
        }
    }
}

class ClassReminderForegroundService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { refresh() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        refresh()
        return START_NOT_STICKY
    }

    private fun refresh() {
        handler.removeCallbacks(tick)
        val now = System.currentTimeMillis()
        val (state, lead) = reminderWindow(now)
        if (state.active == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val running = startLiveOrNotify(state.active, now, lead) {
            startForeground(NOTICE_ID, reminderNotice(state.active, now, lead))
        }
        if (!running) {
            stopSelf()
            return
        }
        val remaining = checkNotNull(state.nextAlarm) - now
        val nextMinute = (remaining - 1) % 60_000L + 1
        handler.postDelayed(tick, nextMinute.coerceAtLeast(1_000L))
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        unregisterReceiver(receiver)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
