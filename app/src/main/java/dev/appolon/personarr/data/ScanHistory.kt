package dev.appolon.personarr.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.datetime.Clock

val Context.scanHistoryDataStore: DataStore<Preferences> by preferencesDataStore(name = "scan_history")

private val HISTORY_KEY = stringPreferencesKey("scan_history")

/**
 * Scan history entry
 */
@Serializable
data class ScanHistoryEntry(
    val id: String,
    val barcode: String,
    val timestamp: Long,
    val artist: String?,
    val album: String?,
    val year: Int?,
    val existsOnRedacted: Boolean,
    val torrentCount: Int?
)

/**
 * Scan history manager using DataStore
 */
class ScanHistoryManager(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun addScan(entry: ScanHistoryEntry) {
        val currentHistory = getHistory()
        val updatedHistory = (listOf(entry) + currentHistory).take(50) // Keep last 50 scans

        context.scanHistoryDataStore.edit { preferences ->
            preferences[HISTORY_KEY] = json.encodeToString(updatedHistory)
        }
    }

    suspend fun getHistory(): List<ScanHistoryEntry> {
        val preferences = context.scanHistoryDataStore.data.first()
        val historyJson = preferences[HISTORY_KEY]

        return if (historyJson != null) {
            try {
                json.decodeFromString<List<ScanHistoryEntry>>(historyJson)
            } catch (e: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
    }

    suspend fun clearHistory() {
        context.scanHistoryDataStore.edit { preferences ->
            preferences.remove(HISTORY_KEY)
        }
    }
}
