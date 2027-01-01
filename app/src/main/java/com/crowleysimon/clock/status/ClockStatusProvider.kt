package com.crowleysimon.clock.status

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.crowleysimon.family.ui.status.FamilyStatusContract

/**
 * Exported read-only ContentProvider exposing Clock's next active timer or
 * alarm for the Launcher glanceable status strip.
 */
class ClockStatusProvider : ContentProvider() {

    private val uriMatcher by lazy {
        UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(
                "${requireNotNull(context).packageName}.status",
                FamilyStatusContract.PATH_SUMMARY,
                CODE_SUMMARY,
            )
        }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val columns = projection?.takeIf { it.isNotEmpty() } ?: FamilyStatusContract.Clock.PROJECTION
        val cursor = MatrixCursor(columns)
        if (uriMatcher.match(uri) != CODE_SUMMARY) {
            return cursor
        }
        val ctx = context ?: return cursor
        val snapshot = ClockStatusStore.read(ctx)
        if (snapshot != null) {
            val row = Array<Any?>(columns.size) { index ->
                when (columns[index]) {
                    FamilyStatusContract.COL_TEXT -> snapshot.text
                    FamilyStatusContract.Clock.COL_KIND -> snapshot.kind
                    FamilyStatusContract.Clock.COL_TARGET_EPOCH_MS -> snapshot.targetEpochMs
                    FamilyStatusContract.Clock.COL_LABEL -> snapshot.label
                    else -> null
                }
            }
            cursor.addRow(row)
        }
        cursor.setNotificationUri(ctx.contentResolver, FamilyStatusContract.Clock.CONTENT_URI)
        return cursor
    }

    override fun getType(uri: Uri): String? =
        if (uriMatcher.match(uri) == CODE_SUMMARY) {
            "vnd.android.cursor.item/vnd.${FamilyStatusContract.Clock.AUTHORITY}.${FamilyStatusContract.PATH_SUMMARY}"
        } else {
            null
        }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("ClockStatusProvider is read-only")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("ClockStatusProvider is read-only")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        throw UnsupportedOperationException("ClockStatusProvider is read-only")
    }

    private companion object {
        const val CODE_SUMMARY = 1
    }
}
