// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * The list of the home screen for the Swatchy (the app of the Fossil watch), which shows the notifications and the
 * events in the same order: the entries with a notification or of the calendar, in the order of the list without search
 * text ([AppLauncherMode.homeList]), one row each ([COLUMNS]), by kind:
 * - "notification": a notification in the status bar (also the message shown in a person's entry), by its key, with
 *   its title (or the name of its app, if it has none) and text, the names of its buttons where the list shows them
 *   (the apps turned on in "Notification actions"; one per line) and whether it can be dismissed;
 * - "event": an event with an hour, with its title alone, the calendar as detail, and its begin and end;
 * - "day": an all-day event (or one of 24 hours or more), with the calendar and the day as detail;
 * - "birthday": a contact's birthday, as the list shows it (the name, and what it says under it).
 * An entry with both a message and a birthday (a person) gives both rows. A delete with the key of an event or birthday
 * as the selection dismisses it from the list ([AppLauncherMode.dismissEvent]). A call [PRESS] taps a button of a
 * notification ([BUTTON] in the extras), and a call [DISMISS] dismisses a notification, both by its key as the argument.
 * The observers of [uri] are told when the calendar changes or an event is dismissed, and, at [notificationsUri] (under
 * [uri]), when a notification arrives, changes or goes away. Only the Swatchy may use it, by the UID Android stamps on
 * the call; any other caller gets a [SecurityException].
 */
class HomeEntriesProvider : ContentProvider() {
    private val main = Handler(Looper.getMainLooper())
    /** one mode for every query, so the refreshes it plans (when an event ends, at midnight) do not pile up */
    private val mode by lazy { AppLauncherMode(context!!) }

    override fun onCreate(): Boolean {
        val context = context ?: return false
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
            context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) = changed(context)
            })
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
                       sortOrder: String?): Cursor {
        checkCaller()
        val list = onMain { mode.homeList() }
        val actionApps = LauncherNotificationService.actionApps.get(context!!)
        return MatrixCursor(COLUMNS).apply { list.flatMap { rows(it, actionApps) }.forEach { addRow(it) } }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        checkCaller()
        val key = selection ?: return 0
        val context = context ?: return 0
        onMain { AppLauncherMode.dismissEvent(context, key) }
        return 1
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        checkCaller()
        val key = arg ?: return Bundle()
        val done = onMain {
            when (method) {
                PRESS -> LauncherNotificationService.press(key, extras?.getString(BUTTON).orEmpty())
                DISMISS -> { LauncherNotificationService.dismiss(key); true }
                else -> false
            }
        }
        return Bundle().apply { putBoolean(DONE, done) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    private fun checkCaller() {
        val packages = context?.packageManager?.getPackagesForUid(Binder.getCallingUid())
        if (packages.isNullOrEmpty() || !packages.all { it == SWATCHY }) throw SecurityException("Only the Swatchy may read the list")
    }

    /**
     * the rows of an entry of the list: its message, with its buttons if the list shows them (as [HomeActivity], only
     * those of the notification and not of the unread message, for the [actionApps]), and its event or birthday
     */
    private fun rows(app: AppLauncherMode.App, actionApps: Set<String>): List<Array<Any?>> {
        val rows = mutableListOf<Array<Any?>>()
        (app.notification ?: app.unread)?.let {
            val buttons = if (it === app.notification && it.packageName in actionApps) it.actions.map { a -> a.title } else emptyList()
            rows.add(arrayOf("notification", it.key, it.title.ifBlank { appName(it.packageName) }, it.text, 0L, 0L,
                buttons.joinToString("\n"), if (it.clearable) 1 else 0))
        }
        val key = app.eventKey ?: return rows
        val timed = app.timed
        rows.add(when {
            timed != null -> arrayOf("event", key, timed.title, app.calendar, timed.begin, timed.end, "", 1)
            // the entry of its own begins with a cake
            key.startsWith("birthday:") -> arrayOf("birthday", key, app.label.replace(LEADING_SYMBOLS, ""),
                app.birthday ?: app.calendar, 0L, 0L, "", 1)
            else -> arrayOf("day", key, app.label, app.calendar, 0L, 0L, "", 1)
        })
        return rows
    }

    /** the name of the app [packageName], as the launcher shows it; the package itself if it can't be read */
    private fun appName(packageName: String): String = try {
        val pm = context!!.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        packageName
    }

    /** runs [block] on the main thread, where the launcher mode lives, and waits for it */
    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(Callable { block() })
        main.post(task)
        return task.get(5, TimeUnit.SECONDS)
    }

    companion object {
        private const val SWATCHY = "org.ferrao.swatchy"
        private val COLUMNS = arrayOf("kind", "key", "title", "detail", "begin", "end", "buttons", "clearable")
        private const val PRESS = "press"
        private const val DISMISS = "dismiss"
        private const val BUTTON = "button"
        private const val DONE = "done"
        private val LEADING_SYMBOLS = Regex("^[^\\p{L}\\p{N}]+")

        /** What the Swatchy reads and observes: content://<package>.home/entries. */
        fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.home/entries")

        /** tells the Swatchy that the list changed */
        fun changed(context: Context) = context.contentResolver.notifyChange(uri(context), null)

        /** where the Swatchy is told that the notifications changed, under [uri] */
        private fun notificationsUri(context: Context): Uri = Uri.withAppendedPath(uri(context), "notifications")

        /** tells the Swatchy that a notification arrived, changed or went away */
        fun notificationsChanged(context: Context) = context.contentResolver.notifyChange(notificationsUri(context), null)
    }
}
