// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.text.Normalizer
import java.util.Locale

/**
 * What was chosen for what was typed: a suggestion picked in the strip (also when correcting a word later, with the
 * cursor in it), or the typed word itself, kept by undoing its autocorrection. The next time the same is typed, the
 * choice comes first and is the autocorrection; when the typed word was kept, it is not autocorrected. A choice counts
 * at once, but an autocorrection undone ([rememberIfRepeated]): that one counts when it happens twice, as one alone is
 * often by accident, a backspace meant for the space after the autocorrection. A longer word that only goes on with
 * what is typed (brasil -> brasileiro) completes it, which the dictionary does anyway: it is no correction. A deliberate
 * one (an autocorrection corrected afterwards) is never forgotten by the keyboard on its own, and one told by the user
 * ("don't correct" in the strip, [rememberNow]) is forgotten only by the user. Not in incognito mode or without personalized
 * suggestions (the callers check). Kept in device protected storage, as typing works before the first unlock too.
 */
object CorrectionMemory {
    private const val FILE = "correction_memory"
    private const val PENDING_FILE = "correction_memory_pending"
    private const val MAX_CHOICES = 2000
    private const val RULE = 0
    private const val DELIBERATE = 1
    private const val EXPLICIT = 2
    private var prefs: SharedPreferences? = null
    /** the choices made once: typed text -> "time, chosen" */
    private var pending: SharedPreferences? = null

    /**
     * a choice: [word] as chosen, whether it was capitalized because the typed word was, whether [deliberate], and
     * whether [explicit] (told by the user)
     */
    class Choice(val typed: String, val word: String, val capitalizedLikeTyped: Boolean, val time: Long,
                 val deliberate: Boolean, val explicit: Boolean)

    fun init(context: Context) {
        if (prefs == null) {
            val storage = context.createDeviceProtectedStorageContext()
            prefs = storage.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            pending = storage.getSharedPreferences(PENDING_FILE, Context.MODE_PRIVATE)
        }
    }

    /** [chosen] for [typed]: it counts at once */
    @Synchronized
    @JvmOverloads
    fun remember(typed: String, chosen: String, deliberate: Boolean = false) {
        if (typed.isBlank() || chosen.isBlank() || typed.any { it.isWhitespace() }) return
        if (chosen.length > typed.length && plain(chosen).startsWith(plain(typed))) return
        pending?.edit { remove(key(typed)) }
        store(typed, chosen, if (deliberate) DELIBERATE else RULE)
    }

    /** [chosen] for [typed], from what may be by accident: it counts from the second time ([deliberate] then, if so) */
    @Synchronized
    @JvmOverloads
    fun rememberIfRepeated(typed: String, chosen: String, deliberate: Boolean = false) {
        val pending = pending ?: return
        if (typed.isBlank() || chosen.isBlank() || typed.any { it.isWhitespace() }) return
        val before = pending.getString(key(typed), null)?.substringAfter('\t')
        if (before != null && before.equals(chosen, ignoreCase = true)) {
            pending.edit { remove(key(typed)) }
            store(typed, chosen, if (deliberate) DELIBERATE else RULE)
        } else {
            pending.edit {
                trim(pending, this)
                putString(key(typed), "${System.currentTimeMillis()}\t$chosen")
            }
        }
    }

    /** [chosen] for [typed], told by the user: it counts at once */
    @Synchronized
    fun rememberNow(typed: String, chosen: String) {
        if (typed.isBlank() || chosen.isBlank() || typed.any { it.isWhitespace() }) return
        pending?.edit { remove(key(typed)) }
        store(typed, chosen, EXPLICIT)
    }

    private fun store(typed: String, chosen: String, kind: Int) {
        val prefs = prefs ?: return
        val capitalizedLikeTyped = typed.first().isUpperCase() && chosen.first().isUpperCase()
        prefs.edit {
            trim(prefs, this)
            putString(key(typed), "${System.currentTimeMillis()}\t${if (capitalizedLikeTyped) 1 else 0}\t$kind\t$chosen")
        }
    }

    /** the oldest tenth goes when full */
    private fun trim(prefs: SharedPreferences, editor: SharedPreferences.Editor) {
        val all = prefs.all
        if (all.size < MAX_CHOICES) return
        all.mapNotNull { (key, value) -> (value as? String)?.let { key to it.substringBefore('\t').toLongOrNull() } }
            .sortedBy { it.second }.take(MAX_CHOICES / 10).forEach { editor.remove(it.first) }
    }

    /** the choice made last for [typed], with the word in the case of [typed] at its first letter, or null */
    @Synchronized
    fun choiceFor(typed: String): Choice? {
        if (typed.isEmpty()) return null
        val choice = parse(key(typed), prefs?.getString(key(typed), null) ?: return null) ?: return null
        if (!choice.capitalizedLikeTyped || !typed.first().isLowerCase()) return choice
        return Choice(choice.typed, choice.word.replaceFirstChar { it.lowercase(Locale.ROOT) }, false, choice.time,
            choice.deliberate, choice.explicit)
    }

    /** all the choices, the newest first */
    @Synchronized
    fun all(): List<Choice> = prefs?.all.orEmpty()
        .mapNotNull { (key, value) -> (value as? String)?.let { parse(key, it) } }
        .sortedByDescending { it.time }

    @Synchronized
    fun forget(typed: String) {
        prefs?.edit { remove(key(typed)) }
        pending?.edit { remove(key(typed)) }
    }

    @Synchronized
    fun clear() {
        prefs?.edit { clear() }
        pending?.edit { clear() }
    }

    /**
     * Whether [word] can be what [typed] meant: it completes it, or differs in few letters (a third of the longer,
     * at least one), ignoring case and accents. Another word altogether is a change of mind, not a correction.
     */
    fun resembles(typed: String, word: String): Boolean {
        val a = plain(typed)
        val b = plain(word)
        if (b.startsWith(a)) return true
        return editDistance(a, b) <= maxOf(1, maxOf(a.length, b.length) / 3)
    }

    private fun plain(text: String) =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(COMBINING_MARKS, "")

    private val COMBINING_MARKS = Regex("\\p{Mn}+")

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length)
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            previous = current
        }
        return previous[b.length]
    }

    private fun key(typed: String) = typed.lowercase(Locale.ROOT)

    /** time, capitalized like typed, kind (missing in those remembered before it was kept), chosen */
    private fun parse(typed: String, value: String): Choice? {
        val parts = value.split('\t', limit = 4)
        return when (parts.size) {
            3 -> Choice(typed, parts[2], parts[1] == "1", parts[0].toLongOrNull() ?: 0, false, false)
            4 -> Choice(typed, parts[3], parts[1] == "1", parts[0].toLongOrNull() ?: 0,
                parts[2] != RULE.toString(), parts[2] == EXPLICIT.toString())
            else -> null
        }
    }
}
