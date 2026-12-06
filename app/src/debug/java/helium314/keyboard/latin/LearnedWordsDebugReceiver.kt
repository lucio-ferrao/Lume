// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import helium314.keyboard.latin.dictionary.history.UserHistoryDictUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.getSecondaryLocales
import helium314.keyboard.latin.utils.locale
import java.io.File
import java.util.Locale

/**
 * For cleaning what the keyboard learned from the computer, only in debug builds and only for adb (DUMP permission):
 * - `am broadcast -a org.ferrao.homekey.LEARNED_DUMP -n <package>/helium314.keyboard.latin.LearnedWordsDebugReceiver`
 *   writes files/learned.tsv: `word <locale> <word> <probability> <uses>` for the user history, and
 *   `correction <typed> <chosen>` for the [CorrectionMemory];
 * - `am broadcast -a org.ferrao.homekey.LEARNED_FORGET -n … --esa words pt-PT:word,… --esa corrections typed,…`
 *   takes those words out of the history of their language, and those corrections out of the memory.
 */
class LearnedWordsDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        Thread {
            try {
                when (intent.action) {
                    ACTION_DUMP -> dump(context)
                    ACTION_FORGET -> forget(context, intent.getStringArrayExtra("words").orEmpty(),
                        intent.getStringArrayExtra("corrections").orEmpty())
                }
            } catch (e: Exception) {
                Log.w(TAG, "failed", e)
            } finally {
                result.finish()
            }
        }.start()
    }

    private fun locales() = SubtypeSettings.getEnabledSubtypes(true)
        .flatMap { listOf(it.locale()) + getSecondaryLocales(it.extraValue) }.distinct()

    private fun dump(context: Context) {
        CorrectionMemory.init(context)
        val lines = mutableListOf<String>()
        for (locale in locales()) {
            val history = UserHistoryDictUtils.getUserHistoryDictionary(context, locale)
            var words = history.wordProperties
            repeat(10) { if (words.isEmpty()) { Thread.sleep(200); words = history.wordProperties } }
            words.forEach { lines.add("word\t${locale.toLanguageTag()}\t${it.mWord}\t${it.mProbabilityInfo.mProbability}\t${it.mProbabilityInfo.mCount}") }
        }
        CorrectionMemory.all().forEach { lines.add("correction\t${it.typed}\t${it.word}") }
        File(context.filesDir, "learned.tsv").writeText(lines.joinToString("\n", postfix = "\n"))
        Log.i(TAG, "dumped ${lines.size} lines")
    }

    private fun forget(context: Context, words: Array<out String>, corrections: Array<out String>) {
        CorrectionMemory.init(context)
        for (entry in words) {
            val tag = entry.substringBefore(':')
            val word = entry.substringAfter(':')
            UserHistoryDictUtils.getUserHistoryDictionary(context, Locale.forLanguageTag(tag)).removeUnigramEntryDynamically(word)
        }
        corrections.forEach { CorrectionMemory.forget(it) }
        Log.i(TAG, "forgot ${words.size} words and ${corrections.size} corrections")
    }

    private companion object {
        const val TAG = "LearnedWordsDebug"
        const val ACTION_DUMP = "org.ferrao.homekey.LEARNED_DUMP"
        const val ACTION_FORGET = "org.ferrao.homekey.LEARNED_FORGET"
    }
}
