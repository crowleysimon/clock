package com.crowleysimon.clock.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

/** Durable per-alarm revisions, rather than a lossy operation queue. */
@Singleton
class ScheduleStore : ScheduleStoreApi {
    private val store: DataStore<Preferences>

    @Inject constructor(@ApplicationContext context: Context) {
        store = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        ) { context.preferencesDataStoreFile("alarm_reconciliation") }
    }

    constructor(store: DataStore<Preferences>) {
        this.store = store
    }

    override suspend fun markDirty(alarmId: String): Long {
        var revision = 0L
        store.edit {
            revision = (it[key(alarmId)] ?: 0L) + 1L
            it[key(alarmId)] = revision
        }
        return revision
    }

    override suspend fun pending(): Map<String, Long> = store.data.first().asMap().mapNotNull { (key, value) ->
        val id = id(key) ?: return@mapNotNull null
        val revision = value as? Long ?: return@mapNotNull null
        id to revision
    }.toMap()

    /** Clear only the revision applied; never acknowledge a newer user edit. */
    override suspend fun completed(alarmId: String, appliedRevision: Long) {
        store.edit {
            if (it[key(alarmId)] == appliedRevision) it.remove(key(alarmId))
        }
    }

    private companion object {
        const val PREFIX = "alarm_"
        fun key(id: String) = longPreferencesKey(PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(id.toByteArray()))
        fun id(key: Preferences.Key<*>): String? = key.name.takeIf { it.startsWith(PREFIX) }?.let {
            runCatching { String(Base64.getUrlDecoder().decode(it.removePrefix(PREFIX)), Charsets.UTF_8) }.getOrNull()
        }
    }
}

interface ScheduleStoreApi {
    suspend fun markDirty(alarmId: String): Long
    suspend fun pending(): Map<String, Long>
    suspend fun completed(alarmId: String, appliedRevision: Long)
}
