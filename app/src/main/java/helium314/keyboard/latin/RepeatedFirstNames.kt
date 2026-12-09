package helium314.keyboard.latin

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.provider.ContactsContract
import android.util.Log
import java.text.Normalizer

/**
 * the first names that more than one contact has ("Ana Costa" and "Ana Sousa"): whoever has one of them takes the
 * beginning of the next name ([short]); read from the contacts the first time and again when they change, none
 * without access to the contacts. The Swatchy has the same rule (NomesRepetidos), for the names it takes from its own
 * notifications.
 */
object RepeatedFirstNames {
    /** by repeated first name ([key]), the next name ([next], also by [key]) of each contact */
    private var repeated: Map<String, List<String>>? = null
    private var observer: ContentObserver? = null

    /**
     * the first name of [name] ("Ana Costa" → "Ana") or, if more than one contact has it, with the beginning of the
     * next name, without a full stop: the letters that are enough for no other contact with the same first name to
     * have a next name starting like that ("Ana Sousa" → "Ana So" with an "Ana Sequeira" in the contacts, "Ana C" if
     * no other has a C), or the whole next name if not even that is enough
     */
    fun short(context: Context, name: String): String {
        val words = name.trim().split(Regex("\\s+"))
        val first = words[0]
        val others = repeated(context)[key(first)] ?: return first
        val next = next(words) ?: return first
        val mine = key(next)
        val different = others.filter { it != mine }
        val letters = (1..mine.length).firstOrNull { n -> different.none { it.startsWith(mine.take(n)) } }
            ?: mine.length
        return "$first ${next[0].uppercaseChar()}${next.substring(1).take(letters - 1)}"
    }

    /** the name after the first one, without the particles ("de", "da"…); null if there's none */
    private fun next(words: List<String>) =
        words.drop(1).firstOrNull { it.lowercase() !in PARTICLES && it[0].isLetter() }

    @Synchronized
    private fun repeated(context: Context): Map<String, List<String>> {
        repeated?.let { return it }
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return emptyMap()
        }
        val app = context.applicationContext
        if (observer == null) observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) = synchronized(this@RepeatedFirstNames) { repeated = null }
        }.also { app.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, it) }
        val byName = HashMap<String, MutableList<String?>>()
        try {
            app.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val words = c.getString(0)?.trim()?.split(Regex("\\s+")) ?: continue
                    if (words[0].none { it.isLetter() }) continue
                    byName.getOrPut(key(words[0])) { ArrayList() } += next(words)?.let(::key)
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "can't read the contacts", e)
            return emptyMap()
        }
        return byName.filterValues { it.size > 1 }.mapValues { (_, l) -> l.filterNotNull() }.also { repeated = it }
    }

    /** to compare: lower case and without accents ("João" and "Joao" are the same name) */
    private fun key(name: String) =
        Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    private val PARTICLES = setOf("de", "da", "do", "das", "dos", "e")
    private const val TAG = "RepeatedFirstNames"
}
