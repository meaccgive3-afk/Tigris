package com.leslie.tvhome

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.NumberFormat
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

/** The alert starts this long before the prayer. */
const val PRAYER_LEAD_MINUTES = 10L

fun Prayer.label(): String = I18n.text(when (this) {
    Prayer.FAJR -> R.string.prayer_fajr
    Prayer.DHUHR -> R.string.prayer_dhuhr
    Prayer.ASR -> R.string.prayer_asr
    Prayer.MAGHRIB -> R.string.prayer_maghrib
    Prayer.ISHA -> R.string.prayer_isha
})

fun PrayerMethod.title(): String = I18n.text(when (this) {
    PrayerMethod.UMM_AL_QURA -> R.string.prayer_method_umm_al_qura
    PrayerMethod.MWL -> R.string.prayer_method_mwl
    PrayerMethod.EGYPT -> R.string.prayer_method_egypt
    PrayerMethod.KARACHI -> R.string.prayer_method_karachi
    PrayerMethod.ISNA -> R.string.prayer_method_isna
})

/** Schedules the next "10 minutes before" alert with the system alarm clock, which survives sleep and Doze. */
object PrayerScheduler {
    private const val ACTION = "com.leslie.tvhome.PRAYER_ALERT"
    private const val EXTRA_PRAYER = "prayer"
    private const val EXTRA_AT = "at"

    private fun pending(ctx: Context, prayer: Prayer?, at: Long?): PendingIntent {
        val i = Intent(ctx, PrayerReceiver::class.java).setAction(ACTION)
        if (prayer != null) i.putExtra(EXTRA_PRAYER, prayer.name).putExtra(EXTRA_AT, at ?: 0L)
        return PendingIntent.getBroadcast(ctx, 5031, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** First prayer whose alert time is still ahead, or the one already inside its 10-minute window. */
    fun upcoming(now: ZonedDateTime, prefs: Prefs): Pair<Prayer, ZonedDateTime> {
        val lead = Duration.ofMinutes(PRAYER_LEAD_MINUTES)
        for (offset in 0L..1L) {
            val day = PrayerTimes.compute(now.toLocalDate().plusDays(offset), prefs.prayerLatitude, prefs.prayerLongitude, now.zone, prefs.prayerMethod)
            for ((p, t) in day.times.entries.sortedBy { it.value }) if (t.isAfter(now)) return p to t
        }
        error("unreachable")
    }

    fun schedule(ctx: Context, now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val prefs = Prefs(ctx)
        if (!prefs.prayerEnabled) { am.cancel(pending(ctx, null, null)); return }
        val (prayer, time) = upcoming(now, prefs)
        val alertAt = time.minusMinutes(PRAYER_LEAD_MINUTES)
        if (!alertAt.isAfter(now)) {
            // Already inside the window (boot, settings change): show now, with the true remaining time.
            if (PrayerAlerts.lastShown(ctx) != time.toEpochSecond()) PrayerAlerts.present(ctx, prayer, time)
            // The alarm below then covers the prayer after this one.
            val next = upcomingAfter(time, prefs)
            arm(ctx, am, next.first, next.second)
            return
        }
        arm(ctx, am, prayer, time)
    }

    private fun upcomingAfter(time: ZonedDateTime, prefs: Prefs): Pair<Prayer, ZonedDateTime> = upcoming(time.plusSeconds(1), prefs)

    private fun arm(ctx: Context, am: AlarmManager, prayer: Prayer, time: ZonedDateTime) {
        val at = time.minusMinutes(PRAYER_LEAD_MINUTES).toInstant().toEpochMilli()
        val show = PendingIntent.getActivity(ctx, 5032, Intent(ctx, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pending(ctx, prayer, time.toInstant().toEpochMilli()))
    }

    fun onAlarm(ctx: Context, i: Intent) {
        val prayer = runCatching { Prayer.valueOf(i.getStringExtra(EXTRA_PRAYER)!!) }.getOrNull()
        val whenMs = i.getLongExtra(EXTRA_AT, 0L)
        if (prayer != null && whenMs > System.currentTimeMillis() && Prefs(ctx).prayerEnabled) {
            PrayerAlerts.present(ctx, prayer, ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(whenMs), ZoneId.systemDefault()))
        }
        schedule(ctx, ZonedDateTime.now(ZoneId.systemDefault()).plusMinutes(PRAYER_LEAD_MINUTES).plusSeconds(1).minusMinutes(PRAYER_LEAD_MINUTES))
    }
}

class PrayerReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> PrayerScheduler.schedule(c)
            else -> PrayerScheduler.onAlarm(c, i)
        }
    }
}

/** Chooses where the alert appears: over Home, over other apps if allowed, or as a notification. */
object PrayerAlerts {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var homeHost: ((Prayer, ZonedDateTime) -> Boolean)? = null
    private var overlay: PrayerAlertView? = null

    fun lastShown(ctx: Context): Long = ctx.getSharedPreferences("prayer", Context.MODE_PRIVATE).getLong("last_shown", 0)

    fun present(ctx: Context, prayer: Prayer, time: ZonedDateTime) {
        ctx.getSharedPreferences("prayer", Context.MODE_PRIVATE).edit().putLong("last_shown", time.toEpochSecond()).apply()
        main.post {
            if (homeHost?.invoke(prayer, time) == true) return@post
            if (Settings.canDrawOverlays(ctx)) showOverlay(ctx.applicationContext, prayer, time) else notify(ctx, prayer, time)
        }
    }

    private fun showOverlay(app: Context, prayer: Prayer, time: ZonedDateTime) {
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        overlay?.let { runCatching { wm.removeView(it) } }
        val v = PrayerAlertView(app, prayer, time) { view -> runCatching { wm.removeView(view) }; overlay = null }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = v.dp(36) }
        overlay = v
        wm.addView(v, lp)
        v.start()
    }

    private fun notify(ctx: Context, prayer: Prayer, time: ZonedDateTime) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("prayer", I18n.text(R.string.prayer_channel), NotificationManager.IMPORTANCE_HIGH))
        val n = Notification.Builder(ctx, "prayer")
            .setSmallIcon(R.drawable.ic_prayer)
            .setContentTitle(I18n.text(R.string.prayer_alert_title, prayer.label()))
            .setContentText(timeText(time))
            .setWhen(time.toInstant().toEpochMilli()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter(Duration.ofMinutes(PRAYER_LEAD_MINUTES + 1).toMillis())
            .setCategory(Notification.CATEGORY_REMINDER).build()
        nm.notify(5033, n)
    }

    fun timeText(t: ZonedDateTime): String = java.time.format.DateTimeFormatter
        .ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(java.util.Locale.getDefault()).format(t)
}

/**
 * Apple-style alert: a frosted capsule that drops in from the top with a soft overshoot, a progress
 * ring that drains over the ten minutes, and a live mm:ss countdown. At zero it says it is time, then leaves.
 */
class PrayerAlertView(ctx: Context, private val prayer: Prayer, private val time: ZonedDateTime, private val onGone: (View) -> Unit) : LinearLayout(ctx) {
    companion object {
        /** Test hook: when set, the countdown reads this clock instead of the wall clock. */
        var testClock: (() -> ZonedDateTime)? = null
    }
    private fun nowZ(): ZonedDateTime = testClock?.invoke() ?: ZonedDateTime.now(time.zone)
    private val ring = object : View(ctx) {
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(5).toFloat(); color = Color.argb(60, 255, 255, 255) }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(5).toFloat(); color = Color.WHITE; strokeCap = Paint.Cap.ROUND }
        var fraction = 1f
        override fun onDraw(c: Canvas) {
            val r = RectF(arc.strokeWidth, arc.strokeWidth, width - arc.strokeWidth, height - arc.strokeWidth)
            c.drawOval(r, track); c.drawArc(r, -90f, 360f * fraction, false, arc)
        }
    }
    private val title = ctx.text(15f, Color.argb(210, 255, 255, 255), weight = 500)
    private val count = ctx.text(34f, weight = 600)
    private val sub = ctx.text(14f, Color.argb(170, 255, 255, 255))
    private val handler = Handler(Looper.getMainLooper())
    private var gone = false
    private val tick = object : Runnable {
        override fun run() {
            if (gone) return
            val left = Duration.between(nowZ(), time).seconds
            if (left <= 0) { finishState(); return }
            val nf = NumberFormat.getIntegerInstance(java.util.Locale.getDefault()).apply { minimumIntegerDigits = 2; isGroupingUsed = false }
            count.text = nf.format(left / 60) + ":" + nf.format(left % 60)
            ring.fraction = (left.toFloat() / (PRAYER_LEAD_MINUTES * 60)).coerceIn(0f, 1f); ring.invalidate()
            handler.postDelayed(this, 1000)
        }
    }

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(22), dp(16), dp(30), dp(16))
        background = GradientDrawable().apply { cornerRadius = dp(40).toFloat(); setColor(Color.argb(205, 28, 28, 32)); setStroke(dp(1), Color.argb(70, 255, 255, 255)) }
        elevation = dp(18).toFloat()
        val iconBox = FrameLayout(ctx)
        iconBox.addView(ring, FrameLayout.LayoutParams(dp(64), dp(64)))
        iconBox.addView(ImageView(ctx).apply { setImageResource(R.drawable.ic_prayer) }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        addView(iconBox, LayoutParams(dp(64), dp(64)))
        val col = LinearLayout(ctx).apply { orientation = VERTICAL; setPadding(dp(18), 0, dp(6), 0) }
        title.text = I18n.text(R.string.prayer_alert_title, prayer.label())
        sub.text = PrayerAlerts.timeText(time)
        col.addView(title); col.addView(count); col.addView(sub)
        addView(col, LayoutParams(-2, -2))
        alpha = 0f
    }

    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun start() {
        translationY = -dp(120).toFloat(); scaleX = 0.92f; scaleY = 0.92f
        animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(650).setInterpolator(OvershootInterpolator(1.1f)).start()
        tick.run()
    }

    private fun finishState() {
        title.text = I18n.text(R.string.prayer_alert_now, prayer.label())
        count.text = ""; count.visibility = GONE; ring.fraction = 0f; ring.invalidate()
        animate().scaleX(1.04f).scaleY(1.04f).setDuration(260).withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(260).start() }.start()
        handler.postDelayed({ dismiss() }, 60_000)
    }

    fun dismiss() {
        if (gone) return
        gone = true
        handler.removeCallbacksAndMessages(null)
        animate().translationY(-dp(120).toFloat()).alpha(0f).setDuration(380).withEndAction { onGone(this) }.start()
    }

    override fun onDetachedFromWindow() { gone = true; handler.removeCallbacksAndMessages(null); super.onDetachedFromWindow() }
}
