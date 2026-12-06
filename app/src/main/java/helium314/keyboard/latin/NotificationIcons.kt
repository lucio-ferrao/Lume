// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextClock
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Notifications with the screen off, in place of the LED of old phones: while the screen is off, a black field over the
 * whole always-on display, hiding the clock and the date of the system, with a clock of its own (hours over minutes, in
 * grey, no date) where the clock of the system is, the icon of Keyarchy on the fingerprint sensor and, around it, the
 * notifications of the list of the home screen ([Ring], as on the background of the Swatchy watch). No wake lock and no
 * animation (the clock and the shades of the icons change with the minute ticks of the system); the clock and the
 * notifications a few pixels elsewhere at each screen off, against burn-in. Turned on in the settings ("Notifications
 * with the screen off"); needs the accessibility service, whose window type draws over the lock screen.
 */
class NotificationIcons(private val service: AccessibilityService) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    /** the black field, while shown */
    private var field: FrameLayout? = null
    /** the notifications, in the [field] */
    private var ring: Ring? = null
    private var screenOff = !service.getSystemService(PowerManager::class.java).isInteractive

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // the icons darken as the notifications get older
            if (intent.action == Intent.ACTION_TIME_TICK) {
                ring?.invalidate()
                return
            }
            screenOff = intent.action == Intent.ACTION_SCREEN_OFF
            hide() // shown again elsewhere
            update()
        }
    }

    fun start() {
        service.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_TIME_TICK)
        })
        update()
    }

    fun stop() {
        service.unregisterReceiver(receiver)
        hide()
    }

    /** shows or hides the field and what is in it for the screen and the notifications now; called when either changes */
    fun update() {
        if (!screenOff || Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                || !service.prefs().getBoolean(Settings.PREF_NOTIFICATION_ICONS, Defaults.PREF_NOTIFICATION_ICONS)) {
            hide()
            return
        }
        if (field == null) show()
        val ring = ring ?: return
        ring.items = LauncherNotificationService.entries().take(MAX_ICONS).map { entry ->
            val icon = try { entry.smallIcon?.loadDrawable(service) } catch (e: Exception) { null }
            Ring.Item(icon, entry.shortName(service), entry.time)
        }
        ring.invalidate()
    }

    private fun show() {
        val metrics = windowManager.maximumWindowMetrics
        val shift = { Random.nextInt(-SHIFT_DP, SHIFT_DP + 1) * density }
        val notifications = Ring(service, density)
        val logo = ImageView(service).apply {
            setImageResource(R.drawable.ic_launcher_monochrome)
            setColorFilter(LOGO_COLOR)
        }
        val clock = TextClock(service).apply {
            // the hours over the minutes, in thin figures
            format12Hour = "hh\nmm"
            format24Hour = "HH\nmm"
            gravity = Gravity.CENTER_HORIZONTAL
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, CLOCK_TEXT_DP)
            setLineSpacing(0f, CLOCK_LINE_SPACING)
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
            includeFontPadding = false
            setTextColor(LOGO_COLOR)
        }
        val view = FrameLayout(service).apply {
            setBackgroundColor(Color.BLACK)
            addView(clock, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(CLOCK_TOP_DP) })
            addView(notifications, FrameLayout.LayoutParams(dp(Ring.SIDE_DP), dp(Ring.SIDE_DP), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = ((SENSOR_CENTER_DP - Ring.SIDE_DP / 2f) * density).roundToInt() })
            addView(logo, FrameLayout.LayoutParams((LOGO_DP * density).roundToInt(), (LOGO_DP * density).roundToInt(),
                Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ((SENSOR_CENTER_DP - LOGO_DP / 2) * density).roundToInt() })
        }
        // the icon of Keyarchy stays put, on the sensor
        notifications.translationX = shift()
        notifications.translationY = shift()
        clock.translationX = shift()
        clock.translationY = shift()
        val params = WindowManager.LayoutParams(metrics.bounds.width(), metrics.bounds.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        try {
            windowManager.addView(view, params)
            field = view
            ring = notifications
        } catch (e: Exception) {
            Log.w(TAG, "can't show the notification light", e)
        }
    }

    private fun hide() {
        val view = field ?: return
        field = null
        ring = null
        try { windowManager.removeView(view) } catch (_: Exception) { }
    }

    private fun dp(value: Int) = (value * density).roundToInt()

    /**
     * The notifications around the fingerprint sensor, as on the background of the Swatchy watch: an icon each (that of
     * the status bar), side by side in an arc centred at 12 o'clock, from the newest clockwise; the short name of each
     * outside its icon, small, in an arc and always upright (in the lower half it reads from left to right, with the
     * letters towards the middle), the icon turned with it. The icons darken as the notifications get older ([tone]);
     * the names stay white. A name that doesn't fit shrinks to [NAME_MIN_DP], then is cut between words with "…".
     */
    private class Ring(context: Context, private val density: Float) : View(context) {
        class Item(val icon: Drawable?, val name: String, val time: Long)

        var items: List<Item> = emptyList()
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = Color.WHITE
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val now = System.currentTimeMillis()
            val r = ICONS_RADIUS_DP * density
            val half = (ICON_DP * density / 2).roundToInt()
            for ((i, item) in items.withIndex()) {
                val degrees = (i - (items.size - 1) / 2.0) * STEP_DEGREES
                val lower = abs(degrees) > 90
                val x = cx + r * sin(Math.toRadians(degrees)).toFloat()
                val y = cy - r * cos(Math.toRadians(degrees)).toFloat()
                item.icon?.mutate()?.run {
                    setTint(tone(now - item.time))
                    setBounds(x.roundToInt() - half, y.roundToInt() - half, x.roundToInt() + half, y.roundToInt() + half)
                    canvas.save()
                    // at the top with its top towards the edge, at the bottom towards the middle, as the name
                    canvas.rotate((if (lower) degrees - 180 else degrees).toFloat(), x, y)
                    draw(canvas)
                    canvas.restore()
                }
                val name = fit(item.name.replace(Regex("\\s+"), " ").trim())
                if (name.isEmpty()) continue
                // half a circle centred on the icon (Android's angles start at 3 o'clock), clockwise at the top and the
                // other way at the bottom, for the letters to stand up; the name in the middle of it
                val rn = (if (lower) NAME_LOWER_RADIUS_DP else NAME_UPPER_RADIUS_DP) * density
                val arc = Path().apply {
                    addArc(RectF(cx - rn, cy - rn, cx + rn, cy + rn), (degrees - 90 + if (lower) 90 else -90).toFloat(),
                        if (lower) -180f else 180f)
                }
                canvas.drawTextOnPath(name, arc, 0f, 0f, text)
            }
        }

        /** [name] as it fits in [NAME_WIDTH_DP], leaving [text] at the size it goes */
        private fun fit(name: String): String {
            val width = NAME_WIDTH_DP * density
            var size = NAME_DP
            while (size >= NAME_MIN_DP) {
                text.textSize = size * density
                if (text.measureText(name) <= width) return name
                size -= 1f
            }
            text.textSize = NAME_MIN_DP * density
            val words = name.split(' ')
            for (k in words.size - 1 downTo 1) {
                val cut = words.take(k).joinToString(" ") + "…"
                if (text.measureText(cut) <= width) return cut
            }
            // a first word that doesn't fit alone is cut letter by letter
            var n = name.length
            while (n > 0 && text.measureText(name.take(n) + "…") > width) n--
            return name.take(n) + "…"
        }

        /** white, then light grey after [AGES_MS] [0], then dark grey after [AGES_MS] [1], as on the watch */
        private fun tone(age: Long): Int {
            val v = TONES[AGES_MS.count { age >= it }]
            return Color.rgb(v, v, v)
        }

        companion object {
            /** the icons: their side, and from the middle of the sensor to the middle of each */
            const val ICON_DP = 24
            const val ICONS_RADIUS_DP = 70f
            /** degrees between two icons in a row */
            const val STEP_DEGREES = 40.0
            /**
             * the baseline of the names: at the top the letters grow towards the edge, a few dp from the icons; at the
             * bottom they grow towards the middle, so the baseline is further out
             */
            const val NAME_UPPER_RADIUS_DP = 86f
            const val NAME_LOWER_RADIUS_DP = 95f
            const val NAME_DP = 12f
            const val NAME_MIN_DP = 10f
            /** along the arc: this way it doesn't touch the names of the icons next to it */
            const val NAME_WIDTH_DP = 52f
            /** the side of the view, with room for the names of the lower half */
            const val SIDE_DP = 210
            val AGES_MS = longArrayOf(15 * 60_000L, 60 * 60_000L)
            val TONES = intArrayOf(255, 170, 85)
        }
    }

    companion object {
        private const val TAG = "notification-icons"
        /** the notifications around the sensor: those of the newest, as on the watch */
        private const val MAX_ICONS = 6
        /**
         * The fingerprint sensor under the screen, where the icon of Keyarchy is to know where to put the thumb: its
         * size and the middle of it from the top, from the bounds that SystemUI of the Pixel 8 Pro reports
         * (udfpsBounds 557,2146-787,2376 at 3 pixels per dp); it is in the middle across.
         */
        private const val SENSOR_DP = 230 / 3f
        private const val SENSOR_CENTER_DP = 2261 / 3f
        /**
         * The monochrome icon, without its background: the crown is 42 % as wide as the drawable, so this makes it two
         * thirds as wide as the sensor
         */
        private const val LOGO_DP = SENSOR_DP * 1.6f
        /** a discreet grey, also of the clock */
        private const val LOGO_COLOR = 0xFF808080.toInt()
        /** the clock where the system has its clock and date on the Pixel 8 Pro (425 to 604 pixels from the top) */
        private const val CLOCK_TOP_DP = 142
        private const val CLOCK_TEXT_DP = 120f
        /** the two lines of the clock close together */
        private const val CLOCK_LINE_SPACING = 0.85f
        /** the most it moves each time, in each direction */
        private const val SHIFT_DP = 3
    }
}
