// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.Locale

/**
 * What was chosen for what was typed: a suggestion picked in the strip (also when correcting a word later, with the
 * cursor in it), or the typed word itself, kept by undoing its autocorrection. The next time the same is typed, the
 * choice comes first and is the autocorrection; when the typed word was kept, it is not autocorrected. The last choice
 * wins, from the first time. A deliberate one (an autocorrection corrected afterwards, or "don't correct" in the strip)
 * is never forgotten by the keyboard on its own. Not in incognito mode or without personalized suggestions (the callers
 * check). Kept in device protected storage, as typing works before the first unlock too.
 */
object CorrectionMemory {
    private const val FILE = "correction_memory"
    private const val MAX_CHOICES = 2000
    private var prefs: SharedPreferences? = null

    /** a choice: [word] as chosen, whether it was capitalized because the typed word was, and whether [deliberate] */
    class Choice(val typed: String, val word: String, val capitalizedLikeTyped: Boolean, val time: Long, val deliberate: Boolean)

    fun init(context: Context) {
        if (prefs == null)
            prefs = context.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    @Synchronized
    @JvmOverloads
    fun remember(typed: String, chosen: String, deliberate: Boolean = false) {
        val prefs = prefs ?: return
        if (typed.isBlank() || chosen.isBlank() || typed.any { it.isWhitespace() }) return
        val capitalizedLikeTyped = typed.first().isUpperCase() && chosen.first().isUpperCase()
        prefs.edit {
            val all = prefs.all
            // the oldest tenth goes when full
            if (all.size >= MAX_CHOICES)
                all.mapNotNull { (key, value) -> (value as? String)?.let { key to it.substringBefore('\t').toLongOrNull() } }
                    .sortedBy { it.second }.take(MAX_CHOICES / 10).forEach { remove(it.first) }
            putString(key(typed), "${System.currentTimeMillis()}\t${if (capitalizedLikeTyped) 1 else 0}\t${if (deliberate) 1 else 0}\t$chosen")
        }
    }

    /** the choice made last for [typed], with the word in the case of [typed] at its first letter, or null */
    @Synchronized
    fun choiceFor(typed: String): Choice? {
        if (typed.isEmpty()) return null
        val choice = parse(key(typed), prefs?.getString(key(typed), null) ?: return null) ?: return null
        if (!choice.capitalizedLikeTyped || !typed.first().isLowerCase()) return choice
        return Choice(choice.typed, choice.word.replaceFirstChar { it.lowercase(Locale.ROOT) }, false, choice.time, choice.deliberate)
    }

    /** all the choices, the newest first */
    @Synchronized
    fun all(): List<Choice> = prefs?.all.orEmpty()
        .mapNotNull { (key, value) -> (value as? String)?.let { parse(key, it) } }
        .sortedByDescending { it.time }

    @Synchronized
    fun forget(typed: String) = prefs?.edit { remove(key(typed)) }

    @Synchronized
    fun clear() = prefs?.edit { clear() }

    private fun key(typed: String) = typed.lowercase(Locale.ROOT)

    /** time, capitalized like typed, deliberate (missing in those remembered before it was kept), chosen */
    private fun parse(typed: String, value: String): Choice? {
        val parts = value.split('\t', limit = 4)
        return when (parts.size) {
            3 -> Choice(typed, parts[2], parts[1] == "1", parts[0].toLongOrNull() ?: 0, false)
            4 -> Choice(typed, parts[3], parts[1] == "1", parts[0].toLongOrNull() ?: 0, parts[2] == "1")
            else -> null
        }
    }
}
