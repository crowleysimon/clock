package com.crowleysimon.clock.status

import android.content.Context
import android.content.SharedPreferences
import com.crowleysimon.family.ui.status.FamilyStatusContract

/**
 * Lightweight SharedPreferences store holding the latest glanceable status
 * snapshot for [ClockStatusProvider]. Every update writes synchronously-visible
 * prefs and notifies [FamilyStatusContract.Clock.CONTENT_URI].
 */
class ClockStatusStore(context: Context) {

    private val appContext: Context = context.applicationContext

    fun update(snapshot: ClockStatusSnapshot?) {
        val prefs = prefs(appContext)
        if (snapshot == null) {
            prefs.edit().clear().apply()
        } else {
            prefs.edit()
                .putString(KEY_TEXT, snapshot.text)
                .putString(KEY_KIND, snapshot.kind)
                .putLong(KEY_TARGET_EPOCH_MS, snapshot.targetEpochMs)
                .putString(KEY_LABEL, snapshot.label)
                .apply()
        }
        appContext.contentResolver.notifyChange(FamilyStatusContract.Clock.CONTENT_URI, null)
    }

    fun read(): ClockStatusSnapshot? = read(appContext)

    companion object {
        private const val PREFS_NAME = "clock_status_snapshot"
        private const val KEY_TEXT = "text"
        private const val KEY_KIND = "kind"
        private const val KEY_TARGET_EPOCH_MS = "target_epoch_ms"
        private const val KEY_LABEL = "label"

        private fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun read(context: Context): ClockStatusSnapshot? {
            val prefs = prefs(context)
            val text = prefs.getString(KEY_TEXT, null) ?: return null
            val kind = prefs.getString(KEY_KIND, null) ?: return null
            if (!prefs.contains(KEY_TARGET_EPOCH_MS)) return null
            val targetEpochMs = prefs.getLong(KEY_TARGET_EPOCH_MS, 0L)
            val label = prefs.getString(KEY_LABEL, "").orEmpty()
            return ClockStatusSnapshot(
                text = text,
                kind = kind,
                targetEpochMs = targetEpochMs,
                label = label,
            )
        }
    }
}
