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
 * - "notification": the key of the notification in the status bar (also the message shown in a person's entry);
 * - "event": an event with an hour, with its title alone, the calendar as detail, and its begin and end;
 * - "day": an all-day event (or one of 24 hours or more), with the calendar and the day as detail;
 * - "birthday": a contact's birthday, as the list shows it (the name, and what it says under it).
 * An entry with both a message and a birthday (a person) gives both rows. A delete with the key of an event or birthday
 * as the selection dismisses it from the list ([AppLauncherMode.dismissEvent]). The observers of [uri] are told when the
 * calendar changes or an event is dismissed. Only the Swatchy may use it, by the UID Android stamps on the call; any
 * other caller gets a [SecurityException].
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
        return MatrixCursor(COLUMNS).apply { list.flatMap(::rows).forEach { addRow(it) } }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        checkCaller()
        val key = selection ?: return 0
        val context = context ?: return 0
        onMain { AppLauncherMode.dismissEvent(context, key) }
        return 1
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    private fun checkCaller() {
        val packages = context?.packageManager?.getPackagesForUid(Binder.getCallingUid())
        if (packages.isNullOrEmpty() || !packages.all { it == SWATCHY }) throw SecurityException("Only the Swatchy may read the list")
    }

    /** the rows of an entry of the list: its message, and its event or birthday */
    private fun rows(app: AppLauncherMode.App): List<Array<Any?>> {
        val rows = mutableListOf<Array<Any?>>()
        (app.notification ?: app.unread)?.let { rows.add(arrayOf("notification", it.key, null, null, 0L, 0L)) }
        val key = app.eventKey ?: return rows
        val timed = app.timed
        rows.add(when {
            timed != null -> arrayOf("event", key, timed.title, app.calendar, timed.begin, timed.end)
            // the entry of its own begins with a cake
            key.startsWith("birthday:") -> arrayOf("birthday", key, app.label.replace(LEADING_SYMBOLS, ""),
                app.birthday ?: app.calendar, 0L, 0L)
            else -> arrayOf("day", key, app.label, app.calendar, 0L, 0L)
        })
        return rows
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
        private val COLUMNS = arrayOf("kind", "key", "title", "detail", "begin", "end")
        private val LEADING_SYMBOLS = Regex("^[^\\p{L}\\p{N}]+")

        /** What the Swatchy reads and observes: content://<package>.home/entries. */
        fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.home/entries")

        /** tells the Swatchy that the list changed */
        fun changed(context: Context) = context.contentResolver.notifyChange(uri(context), null)
    }
}
