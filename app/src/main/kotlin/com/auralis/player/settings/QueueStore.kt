package com.auralis.player.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

// Its own physical file, so rewriting the queue never touches the settings file and vice versa.
private val Context.queueDataStore by preferencesDataStore(name = "playback_queue")

/** The saved queue: song ids in play order (duplicates kept) and the revision it was saved as. */
data class SavedQueue(val songIds: List<Long>, val revision: Long)

/** The saved position, modes and the queue [revision] they belong to (see [QueueStore] for why). */
data class PlaybackState(
    val index: Int = 0,
    val positionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = 0,
    val revision: Long = 0L,
)

/**
 * Persists the playback queue (ids only) in a dedicated DataStore file.
 *
 * The position, index, shuffle and repeat live in the settings file, tagged with the queue [SavedQueue.revision] they
 * were taken for. The two files cannot be written in one transaction, so consistency comes from ordering instead:
 * the queue is always written first, then the state that refers to it. If the process dies in between, the revisions
 * differ on the next start and the old index and position are discarded rather than applied to a different queue.
 */
@Singleton
class QueueStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val IDS = stringPreferencesKey("queue_ids")
        val REVISION = longPreferencesKey("revision")
        val FORMAT = intPreferencesKey("format")
        val LEGACY_MIGRATED = booleanPreferencesKey("legacy_migrated")
    }

    suspend fun load(): SavedQueue = try {
        val prefs = context.queueDataStore.data.first()
        SavedQueue(parseIds(prefs[Keys.IDS]), prefs[Keys.REVISION] ?: 0L)
    } catch (e: IOException) {
        SavedQueue(emptyList(), 0L) // An unreadable file restores nothing instead of crashing the start.
    }

    /** One atomic write of the ids and their revision. Also marks the legacy queue as no longer relevant. */
    suspend fun save(songIds: List<Long>, revision: Long) {
        context.queueDataStore.edit {
            it[Keys.IDS] = encodeIds(songIds)
            it[Keys.REVISION] = revision
            it[Keys.FORMAT] = FORMAT_VERSION
            it[Keys.LEGACY_MIGRATED] = true
        }
    }

    /**
     * One-time move of a queue saved by older versions inside the settings file. Safe to call on every start:
     *  1. a new queue already exists (marker set) -> the legacy entry, if still there, is only deleted, never copied;
     *  2. otherwise the legacy ids are parsed and written to this file together with the marker, in one atomic edit
     *     that re-checks the marker;
     *  3. only after reading that back and finding the same ids is the legacy entry removed.
     * A kill at any point leaves either the untouched legacy entry (retried next start) or both copies (cleaned up
     * next start). A legacy value with no readable id at all is left untouched.
     */
    suspend fun migrateLegacy(settings: SettingsDataStore) {
        try {
            if (context.queueDataStore.data.first()[Keys.LEGACY_MIGRATED] == true) {
                if (settings.legacyQueueIds() != null) settings.removeLegacyQueue()
                return
            }
            val raw = settings.legacyQueueIds()
            val ids = parseIds(raw)
            if (!raw.isNullOrBlank() && ids.isEmpty()) return
            var wrote = false
            context.queueDataStore.edit {
                if (it[Keys.LEGACY_MIGRATED] != true) {
                    it[Keys.IDS] = encodeIds(ids)
                    it[Keys.REVISION] = 0L
                    it[Keys.FORMAT] = FORMAT_VERSION
                    it[Keys.LEGACY_MIGRATED] = true
                    wrote = true
                }
            }
            val confirmed = context.queueDataStore.data.first()
            val persisted = confirmed[Keys.LEGACY_MIGRATED] == true && (!wrote || parseIds(confirmed[Keys.IDS]) == ids)
            if (persisted && raw != null) settings.removeLegacyQueue()
        } catch (e: IOException) {
            // Nothing was removed; the next start tries again.
        }
    }

    companion object {
        const val FORMAT_VERSION = 1

        /** Tolerant: skips anything that is not a number, keeps order and duplicates. */
        fun parseIds(raw: String?): List<Long> =
            raw?.split(',')?.mapNotNull { it.trim().toLongOrNull() }.orEmpty()

        fun encodeIds(ids: List<Long>): String = ids.joinToString(",")
    }
}
