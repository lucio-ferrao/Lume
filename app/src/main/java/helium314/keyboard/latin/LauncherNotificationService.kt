// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification
import androidx.core.content.edit
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Gives the launcher mode the notifications in the status bar, to find them by their text and jump to where they
 * point (a chat, an email), and those swiped away in the shade in the last [KEEP_DAYS] days until dismissed or opened here.
 * Enabled in the settings under "Notification access".
 */
class LauncherNotificationService : NotificationListenerService() {

    /** a notification as shown in the launcher mode */
    class Entry(val key: String, val packageName: String, val title: String, val text: String, val time: Long,
                /** a message in a group chat (not from one person only) */
                val isGroup: Boolean,
                /** the shortcut it belongs to, as its app tells it (a session of Termarchy) */
                val shortcutId: String?,
                /** none for one kept from an earlier run of the keyboard ([kept]): no buttons, no icon, nothing to open */
                private val notification: Notification?) {
        /** "title: text", with the sender once (Element's title is "misty: misty", conversation: sender, in a one-to-one chat) */
        val label get() = listOf(title, text).filter { it.isNotBlank() }.joinToString(": ").replace('\n', ' ')
            .split(": ").fold(listOf<String>()) { parts, part -> if (parts.lastOrNull() == part) parts else parts + part }
            .joinToString(": ")

        /** the notification of a navigation going on (Google Maps), see [navigation] */
        val isNavigation get() = notification?.category == Notification.CATEGORY_NAVIGATION

        /** its icon in the status bar */
        val smallIcon: Icon? get() = notification?.smallIcon

        /**
         * the name by its icon with the screen off ([NotificationIcons]) and on the background of the Swatchy watch, from
         * the title up to ": " (Element's and MatriX's title is "conversation: sender", "Paula: Paula" in a one-to-one
         * chat): the name of a group chat whole; else the first name ("Marta Sales" → "Marta", "~Paula Costa" →
         * "Paula"), with the beginning of the next name if more than one contact has that first name ("Ana So",
         * [RepeatedFirstNames]), whole if it has less than [SHORT_NAME_LETTERS] letters or no letter at all (a phone
         * number); the name of the app, without a title
         */
        fun shortName(context: Context): String {
            val name = title.substringBefore(": ").trim().trimStart('~').trim()
            return when {
                name.isEmpty() -> appName(context, packageName)
                isGroup || name.count { it.isLetter() } < SHORT_NAME_LETTERS -> name
                else -> RepeatedFirstNames.short(context, name)
            }
        }

        /** whether a swipe in the status bar dismisses it (neither ongoing nor marked as not to be cleared) */
        val clearable get() = notification == null ||
            notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR) == 0

        /** its buttons, without those that ask for a text (a reply) */
        val actions: List<Notification.Action> get() =
            notification?.actions.orEmpty().filter { it.actionIntent != null && it.remoteInputs.isNullOrEmpty() }

        /**
         * opens what the notification points to, like a tap on it; removes it if it is meant to go away when opened, and
         * from the [kept] ones anyway; false if there is nothing to open (then the caller opens the app or the chat)
         */
        fun open(): Boolean {
            forget(key)
            if (shown[key]?.time == time) handledHere[key] = time
            val notification = notification ?: return false
            val intent = notification.contentIntent ?: return false
            if (!send(intent)) return false
            if (notification.flags and Notification.FLAG_AUTO_CANCEL != 0) cancel(key)
            return true
        }

        /** a tap on one of its [actions] */
        fun run(action: Notification.Action): Boolean = send(action.actionIntent)

        private fun send(intent: PendingIntent): Boolean = try {
            val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
            else null
            intent.send(null, 0, null, null, null, null, options)
            true
        } catch (e: Exception) {
            Log.w(TAG, "can't open the notification $key", e)
            false
        }
    }

    override fun onListenerConnected() {
        instance = this
        shown = statusBar().associateBy { it.key }
        ScreenAgentService.instance?.notificationIcons?.update()
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        shown = statusBar().associateBy { it.key }
        // a message from a person moves their entry forward, as if just opened
        val entries = entries()
        AppLauncherMode.bump(this, entries)
        onChange?.invoke()
        HomeEntriesProvider.changed(this)
        // not in the strip the silent and ongoing ones, shown in the list for some apps
        val ranking = try { currentRanking } catch (e: Exception) { null }
        entries.firstOrNull { it.key == sbn?.key }?.takeIf { sbn != null && isLoud(sbn, ranking) }
            ?.let { entry -> onPosted?.invoke(entry) }
        ScreenAgentService.instance?.notificationIcons?.update()
    }

    // before Android 8 there is no reason, so none stays in the list
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = removed(sbn, false)

    // only one swiped away or cleared in the shade stays in the list: one that its app took away was answered, read
    // elsewhere or done (a request of Keyarchy, a mail marked as read, a chat read on the computer), one tapped was opened
    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) =
        removed(sbn, reason == REASON_CANCEL || reason == REASON_CANCEL_ALL)

    private fun removed(sbn: StatusBarNotification?, byUser: Boolean) {
        // one of the list swiped away in the shade stays in the list, unless it went from here; not a reminder of the
        // calendar, whose event is in the list anyway until it ends
        val key = sbn?.key
        val entry = key?.let { shown[it] }
        if (entry != null && handledHere.remove(key) != entry.time && byUser && entry.clearable && !entry.isNavigation
            && entry.packageName != CALENDAR_PACKAGE) keep(this, entry)
        shown = statusBar().associateBy { it.key }
        onChange?.invoke()
        HomeEntriesProvider.changed(this)
        ScreenAgentService.instance?.notificationIcons?.update()
    }

    companion object {
        private const val TAG = "launcher-notifications"

        private var instance: LauncherNotificationService? = null

        /** how long a notification stays in the list after it leaves the status bar, counted from when it came */
        private const val KEEP_DAYS = 3
        /** where the [kept] ones are, in the storage readable before the first unlock, as the keyboard runs there */
        private fun keptFile(context: Context) = File((if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            context.createDeviceProtectedStorageContext() else context).filesDir, "kept_notifications.json")

        /** the entries of the status bar when it last changed, to keep the one that leaves it with its last text */
        @Volatile private var shown = mapOf<String, Entry>()

        /**
         * the notifications dismissed or opened from here, by key, with the time of that version: they don't stay in the
         * list when they leave the status bar (a new version of one does)
         */
        private val handledHere = ConcurrentHashMap<String, Long>()

        /** the notifications that left the status bar and stay in the list, by key; read from [keptFile] once */
        private var kept: MutableMap<String, Entry>? = null

        /** called (on the main thread) when a notification arrives, changes or goes away, set while the launcher mode is open */
        var onChange: (() -> Unit)? = null

        /** called (on the main thread) with a notification that arrives or changes, set while the keyboard service lives */
        var onPosted: ((Entry) -> Unit)? = null

        /** takes a notification away from the status bar, like a swipe there, and from the list */
        fun dismiss(key: String) {
            forget(key)
            shown[key]?.let { handledHere[key] = it.time }
            cancel(key)
        }

        /** takes a notification away from the status bar, without it staying in the list */
        private fun cancel(key: String) {
            try {
                instance?.cancelNotification(key)
            } catch (e: Exception) {
                Log.w(TAG, "can't dismiss the notification $key", e)
            }
        }

        /** the [kept] notifications not yet expired, reading them from [keptFile] the first time */
        private fun kept(context: Context): MutableMap<String, Entry> = synchronized(this) {
            val map = kept ?: LinkedHashMap<String, Entry>().also { map ->
                // the first version kept them in the preferences
                context.prefs().edit { remove("launcher_kept_notifications") }
                try {
                    val file = keptFile(context)
                    val array = if (file.exists()) JSONArray(file.readText()) else JSONArray()
                    for (i in 0 until array.length()) {
                        val o = array.getJSONObject(i)
                        map[o.getString("key")] = Entry(o.getString("key"), o.getString("package"), o.getString("title"),
                            o.getString("text"), o.getLong("time"), o.getBoolean("group"),
                            o.optString("shortcut").ifEmpty { null }, null)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "can't read the kept notifications", e)
                }
                kept = map
            }
            val oldest = System.currentTimeMillis() - KEEP_DAYS * 24 * 3600 * 1000L
            if (map.values.removeAll { it.time < oldest }) save(context, map)
            map
        }

        private fun save(context: Context, map: Map<String, Entry>) {
            val array = JSONArray()
            map.values.forEach {
                array.put(JSONObject().put("key", it.key).put("package", it.packageName).put("title", it.title)
                    .put("text", it.text).put("time", it.time).put("group", it.isGroup).put("shortcut", it.shortcutId ?: ""))
            }
            try {
                keptFile(context).writeText(array.toString())
            } catch (e: Exception) {
                Log.w(TAG, "can't save the kept notifications", e)
            }
        }

        private fun keep(context: Context, entry: Entry) = synchronized(this) {
            val map = kept(context)
            map[entry.key] = entry
            save(context, map)
        }

        /** takes a notification out of the [kept] ones, telling the list and the Swatchy */
        private fun forget(key: String) {
            val service = instance ?: return
            val removed = synchronized(this) {
                val map = kept(service)
                (map.remove(key) != null).also { if (it) save(service, map) }
            }
            if (!removed) return
            HomeEntriesProvider.changed(service)
            Handler(Looper.getMainLooper()).post { onChange?.invoke() }
        }

        /** taps the button named [title] of the notification [key] of the list ([entries]); false if it is no longer there */
        fun press(key: String, title: String): Boolean {
            val entry = entries().firstOrNull { it.key == key } ?: return false
            val action = entry.actions.firstOrNull { it.title.toString() == title } ?: return false
            return entry.run(action)
        }

        /** the apps whose silent and ongoing notifications are in the list, set in the settings ("Silent notifications") */
        val silentApps = ChosenApps("app_search_silent_notification_apps")
        /** the apps whose notifications show their buttons on the home screen, set in the settings ("Notification actions") */
        val actionApps = ChosenApps("app_search_notification_action_apps")

        /**
         * The notifications of the list, newest first: those of the status bar ([statusBar]) and those swiped away in
         * the shade in the last [KEEP_DAYS] days, other than by a dismiss or an open from here. Empty if not allowed.
         */
        fun entries(): List<Entry> {
            val service = instance ?: return emptyList()
            val active = statusBar()
            val keys = active.mapTo(HashSet()) { it.key }
            val kept = synchronized(this) { kept(service).values.filter { it.key !in keys } }
            return (active + kept).sortedByDescending { it.time }
        }

        /**
         * The notifications in the status bar, newest first, without group summaries and those of foreground services;
         * the ongoing and silent ones (those under "Silent" in the shade) only of the apps turned on in "Silent
         * notifications". Empty if not allowed.
         */
        fun statusBar(): List<Entry> {
            val service = instance ?: return emptyList()
            val notifications = try { service.activeNotifications } catch (e: Exception) { null } ?: return emptyList()
            val ranking = try { service.currentRanking } catch (e: Exception) { null }
            val silent = silentApps.get(service)
            return notifications.filter { isShown(it) && (it.packageName in silent || isLoud(it, ranking)) }.map { sbn ->
                val extras = sbn.notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                    ?.toString().orEmpty()
                Entry(sbn.key, sbn.packageName, title, text, sbn.postTime,
                    extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION), shortcutId(sbn), sbn.notification)
            }.filter { it.title.isNotBlank() || it.text.isNotBlank() }.sortedByDescending { it.time }
        }

        /**
         * The notification of a navigation going on (Google Maps, or another app that marks it as navigation), which
         * [entries] leaves out as ongoing: its text is the next turn and the arrival (title, text and sub text).
         */
        fun navigation(): Entry? {
            val service = instance ?: return null
            val notifications = try { service.activeNotifications } catch (e: Exception) { null } ?: return null
            val sbn = notifications.filter { it.notification.category == Notification.CATEGORY_NAVIGATION }
                .maxByOrNull { it.postTime } ?: return null
            val extras = sbn.notification.extras
            val text = listOfNotNull(extras.getCharSequence(Notification.EXTRA_TITLE), extras.getCharSequence(Notification.EXTRA_TEXT),
                extras.getCharSequence(Notification.EXTRA_SUB_TEXT)).map { it.toString().trim() }.filter { it.isNotEmpty() }
                .joinToString(" · ")
            return Entry(sbn.key, sbn.packageName, "", text, sbn.postTime, false, shortcutId(sbn), sbn.notification)
        }

        private fun shortcutId(sbn: StatusBarNotification) =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) sbn.notification.shortcutId else null

        /** the name of the app [packageName], as the launcher shows it; the package itself if it can't be read */
        fun appName(context: Context, packageName: String): String = try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName
        }

        private const val SHORT_NAME_LETTERS = 6

        /** neither ongoing nor silent */
        private fun isLoud(sbn: StatusBarNotification, ranking: RankingMap?): Boolean {
            if (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return false
            val rank = Ranking()
            return ranking == null || !ranking.getRanking(sbn.key, rank) || rank.importance >= NotificationManager.IMPORTANCE_DEFAULT
        }

        private fun isShown(sbn: StatusBarNotification): Boolean {
            val flags = sbn.notification.flags
            return flags and Notification.FLAG_FOREGROUND_SERVICE == 0 && flags and Notification.FLAG_GROUP_SUMMARY == 0
        }
    }
}

private const val HOME_ASSISTANT_PACKAGE = "io.homeassistant.companion.android"
private const val CALENDAR_PACKAGE = "com.google.android.calendar"

/** Apps turned on in a screen of the settings, by package; Home Assistant is on from the start, for the buttons of the gate. */
class ChosenApps(private val pref: String) {
    fun get(context: Context): Set<String> {
        val prefs = context.prefs()
        // Home Assistant turned on once, so turning it off afterwards stays
        val defaults = pref + "_defaults"
        if (!prefs.getBoolean(defaults, false)) prefs.edit {
            putStringSet(pref, prefs.getStringSet(pref, emptySet())!! + HOME_ASSISTANT_PACKAGE)
            putBoolean(defaults, true)
        }
        return prefs.getStringSet(pref, emptySet())!!
    }

    fun set(context: Context, packageName: String, on: Boolean) {
        val enabled = get(context)
        context.prefs().edit { putStringSet(pref, if (on) enabled + packageName else enabled - packageName) }
    }
}
