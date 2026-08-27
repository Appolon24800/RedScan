package dev.appolon.personarr.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.appolon.personarr.data.PreferencesManager
import dev.appolon.personarr.data.ScanHistoryEntry
import dev.appolon.personarr.data.ScanHistoryManager
import dev.appolon.personarr.data.api.DiscogsApiService
import dev.appolon.personarr.data.api.RedactedApiService
import dev.appolon.personarr.data.api.ReleaseCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock

/**
 * ViewModel for scan state that persists across navigation
 * Allows API calls to continue running when user leaves the scan page
 */
class ScanViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesManager = PreferencesManager(application)
    private val historyManager = ScanHistoryManager(application)

    // State flows
    private val _scanState = MutableStateFlow<ScanState>(ScanState.Idle)
    val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

    private val _logs = MutableStateFlow<List<ScanLog>>(emptyList())
    val logs: StateFlow<List<ScanLog>> = _logs.asStateFlow()

    private var currentJob: kotlinx.coroutines.Job? = null

    init {
        // Wire up debug callbacks
        DiscogsApiService.debugCallback = { message ->
            addLog(message, LogType.INFO)
        }
        RedactedApiService.debugCallback = { message ->
            addLog(message, LogType.INFO)
        }
    }

    fun addLog(message: String, type: LogType = LogType.INFO) {
        _logs.value = _logs.value + ScanLog(message, type)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun resetScan() {
        currentJob?.cancel()
        _scanState.value = ScanState.Idle
    }

    fun startScan(barcode: String) {
        // Cancel any existing job
        currentJob?.cancel()

        _scanState.value = ScanState.Scanning
        clearLogs()
        addLog("🎯 Barcode scanned: $barcode", LogType.SUCCESS)

        currentJob = viewModelScope.launch {
            var scannedBarcode: String? = barcode
            var resultArtist: String? = null
            var resultAlbum: String? = null
            var resultYear: Int? = null
            var resultExists: Boolean? = null
            var torrentCount: Int? = null

            try {
                // Step 1: Check API key
                addLog("📋 Checking API key...", LogType.INFO)

                val apiKey = preferencesManager.apiKey.first()

                if (apiKey.isEmpty()) {
                    addLog("❌ No API key found! Please set it in Settings.", LogType.ERROR)
                    addLog("💡 Go to Settings tab and enter your Redacted.sh API key", LogType.WARNING)
                    _scanState.value = ScanState.Error("No API key configured")
                    return@launch
                }
                addLog("✓ API key configured", LogType.SUCCESS)

                // Step 2: Discogs lookup
                addLog("🔍 Looking up barcode on Discogs...", LogType.INFO)

                val discogsRelease = withContext(Dispatchers.IO) {
                    DiscogsApiService.searchByBarcode(barcode)
                }

                if (discogsRelease == null) {
                    addLog("❌ Release not found on Discogs", LogType.ERROR)
                    addLog("💡 Try scanning again or check if the barcode is clear", LogType.WARNING)
                    addLog("📝 Barcode: $barcode", LogType.INFO)
                    _scanState.value = ScanState.Error("Release not found on Discogs")

                    // Save failed scan to history
                    saveToHistory(barcode, null, null, null, false, 0)
                    return@launch
                }

                resultArtist = discogsRelease.artist
                resultAlbum = discogsRelease.album
                resultYear = discogsRelease.year

                addLog("✓ Found on Discogs:", LogType.SUCCESS)
                addLog("   Artist: ${discogsRelease.artist}", LogType.INFO)
                addLog("   Album: ${discogsRelease.album}", LogType.INFO)
                if (discogsRelease.year != null) {
                    addLog("   Year: ${discogsRelease.year}", LogType.INFO)
                }

                // Step 3: Search Redacted
                addLog("🌐 Searching Redacted.sh...", LogType.INFO)
                _scanState.value = ScanState.Searching(discogsRelease.artist, discogsRelease.album)

                val result = withContext(Dispatchers.IO) {
                    RedactedApiService.checkRelease(
                        apiKey = apiKey,
                        artist = discogsRelease.artist,
                        album = discogsRelease.album,
                        year = discogsRelease.year,
                        barcode = barcode
                    )
                }

                resultExists = result.exists
                torrentCount = result.torrentGroups?.size

                if (result.exists) {
                    addLog("✓ FOUND on Redacted.sh!", LogType.SUCCESS)
                    val count = result.torrentGroups?.size ?: 0
                    addLog("   $count version(s) available", LogType.INFO)
                } else {
                    addLog("❌ Not found on Redacted.sh", LogType.ERROR)
                    addLog("💡 Consider requesting it!", LogType.WARNING)
                }

                // Save successful scan to history
                saveToHistory(
                    barcode,
                    discogsRelease.artist,
                    discogsRelease.album,
                    discogsRelease.year,
                    result.exists,
                    result.torrentGroups?.size
                )

                _scanState.value = ScanState.Complete(result)

            } catch (e: Exception) {
                addLog("❌ Error: ${e.message}", LogType.ERROR)
                addLog("📝 Details: ${e::class.simpleName}", LogType.INFO)
                _scanState.value = ScanState.Error(e.message ?: "Unknown error")

                // Save failed scan to history if we got release info
                if (resultArtist != null) {
                    saveToHistory(
                        barcode,
                        resultArtist,
                        resultAlbum,
                        resultYear,
                        resultExists ?: false,
                        torrentCount
                    )
                }
            }
        }
    }

    private suspend fun saveToHistory(
        barcode: String,
        artist: String?,
        album: String?,
        year: Int?,
        exists: Boolean,
        torrentCount: Int?
    ) {
        val entry = ScanHistoryEntry(
            id = "${barcode}_${Clock.System.now().toEpochMilliseconds()}",
            barcode = barcode,
            timestamp = Clock.System.now().toEpochMilliseconds(),
            artist = artist,
            album = album,
            year = year,
            existsOnRedacted = exists,
            torrentCount = torrentCount
        )
        historyManager.addScan(entry)
    }

    suspend fun getHistory(): List<ScanHistoryEntry> {
        return historyManager.getHistory()
    }

    suspend fun clearHistory() {
        historyManager.clearHistory()
    }

    override fun onCleared() {
        super.onCleared()
        currentJob?.cancel()
    }
}

// ============== State Models ==============

sealed class ScanState {
    object Idle : ScanState()
    object Scanning : ScanState()
    data class Searching(val artist: String, val album: String) : ScanState()
    data class Complete(val result: ReleaseCheckResult) : ScanState()
    data class Error(val message: String) : ScanState()
}

data class ScanLog(
    val message: String,
    val type: LogType = LogType.INFO
)

enum class LogType {
    INFO,
    SUCCESS,
    ERROR,
    WARNING
}
