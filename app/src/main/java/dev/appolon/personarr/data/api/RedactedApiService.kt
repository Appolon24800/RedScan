package dev.appolon.personarr.data.api

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Redacted.sh API service for searching torrents
 * API Documentation: https://redacted.sh/wiki.php?action=article&id=455
 *
 * Rate limits (API Key): 10 requests per 10 seconds
 */
object RedactedApiService {

    // Debug callback to receive logs
    var debugCallback: ((String) -> Unit)? = null

    private const val BASE_URL = "https://redacted.sh"

    // Rate limiter: 10 requests per 10 seconds
    private val rateLimiter = RateLimiter(maxRequests = 10, timeWindowMs = 10_000L)

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        prettyPrint = false
    }

    private fun log(message: String) {
        debugCallback?.invoke("[Redacted] $message")
    }

    /**
     * Search for a torrent by artist and album name.
     * Respects rate limits - will wait if necessary.
     */
    suspend fun searchRelease(
        apiKey: String,
        artist: String,
        album: String,
        year: Int? = null
    ): RedactedSearchResult {
        return rateLimiter.acquire {
            performSearch(apiKey, artist, album, year)
        }
    }

    /**
     * Check if a specific release exists on Redacted.
     * Respects rate limits - will wait if necessary.
     */
    suspend fun checkRelease(
        apiKey: String,
        artist: String,
        album: String,
        year: Int? = null,
        barcode: String
    ): ReleaseCheckResult {
        log("=== CHECKING RELEASE ON REDACTED ===")
        log("Artist: $artist")
        log("Album: $album")
        log("Year: ${year ?: "N/A"}")
        log("Barcode: $barcode")

        val result = searchRelease(apiKey, artist, album, year)

        return if (result.status == "success" && result.response?.results?.isNotEmpty() == true) {
            log("✓ Release found! ${result.response.results.size} group(s)")
            result.response.results.forEach { group ->
                log("   - ${group.artist} - ${group.groupName} (${group.groupYear})")
                log("     Seeders: ${group.totalSeeders}, Leechers: ${group.totalLeechers}")
                log("     Torrents: ${group.torrents.size}")
            }
            ReleaseCheckResult(
                exists = true,
                barcode = barcode,
                artist = artist,
                album = album,
                year = year,
                torrentGroups = result.response.results
            )
        } else {
            log("❌ Release not found or request failed")
            log("Status: ${result.status}")
            ReleaseCheckResult(
                exists = false,
                barcode = barcode,
                artist = artist,
                album = album,
                year = year,
                torrentGroups = null
            )
        }
    }

    /**
     * Internal method to perform the actual HTTP request.
     * Should only be called through rateLimiter.acquire()
     */
    private suspend fun performSearch(
        apiKey: String,
        artist: String,
        album: String,
        year: Int?
    ): RedactedSearchResult {
        // Build search query: "artist album"
        val searchQuery = "$artist $album".trim()

        val url = StringBuilder("$BASE_URL/ajax.php?action=browse")
            .append("&searchstr=")
            .append(java.net.URLEncoder.encode(searchQuery, "UTF-8"))

        if (year != null && year > 0) {
            url.append("&year=").append(year)
        }

        val finalUrl = url.toString()

        log("=== REDACTED SEARCH REQUEST ===")
        log("URL: $finalUrl")
        log("Method: GET")
        log("Headers:")
        log("  Authorization: ${apiKey.take(8)}...${apiKey.takeLast(4)}")
        log("Search query: \"$searchQuery\"")

        val request = Request.Builder()
            .url(finalUrl)
            .addHeader("Authorization", apiKey)
            .get()
            .build()

        try {
            val response = client.newCall(request).execute()

            log("Response code: ${response.code}")
            log("Response message: ${response.message}")

            if (!response.isSuccessful) {
                log("❌ Request failed: HTTP ${response.code}")
                return RedactedSearchResult(
                    status = "failure",
                    response = null
                )
            }

            val responseBody = response.body?.string()
            if (responseBody != null) {
                log("Response body (first 500 chars): ${responseBody.take(500)}")

                val parsed = json.decodeFromString<RedactedSearchResult>(responseBody)
                log("Parsed response - Status: ${parsed.status}")
                if (parsed.response != null) {
                    log("Results count: ${parsed.response.results.size}")
                }
                return parsed
            } else {
                log("❌ Empty response body")
                return RedactedSearchResult(
                    status = "failure",
                    response = null
                )
            }

        } catch (e: Exception) {
            log("❌ Exception: ${e::class.simpleName}: ${e.message}")
            e.printStackTrace()
            return RedactedSearchResult(
                status = "failure",
                response = null
            )
        }
    }
}

// ============== Response Models ==============

@Serializable
data class RedactedSearchResult(
    val status: String,
    val response: RedactedSearchResponse? = null
)

@Serializable
data class RedactedSearchResponse(
    @SerialName("currentPage")
    val currentPage: Int,
    val pages: Int,
    val results: List<RedactedTorrentGroup>
)

@Serializable
data class RedactedTorrentGroup(
    @SerialName("groupId")
    val groupId: Long,

    @SerialName("groupName")
    val groupName: String,

    val artist: String,

    val tags: List<String>,

    @SerialName("bookmarked")
    val bookmarked: Boolean,

    @SerialName("vanityHouse")
    val vanityHouse: Boolean,

    @SerialName("groupYear")
    val groupYear: Int,

    @SerialName("releaseType")
    val releaseType: String,

    @SerialName("groupTime")
    val groupTime: Long,

    @SerialName("maxSize")
    val maxSize: Long,

    @SerialName("totalSnatched")
    val totalSnatched: Int,

    @SerialName("totalSeeders")
    val totalSeeders: Int,

    @SerialName("totalLeechers")
    val totalLeechers: Int,

    val torrents: List<RedactedTorrent>
)

@Serializable
data class RedactedTorrent(
    @SerialName("torrentId")
    val torrentId: Long,

    @SerialName("editionId")
    val editionId: Long,

    val artists: List<RedactedArtist>? = null,

    val remastered: Boolean,

    @SerialName("remasterYear")
    val remasterYear: Int,

    @SerialName("remasterCatalogueNumber")
    val remasterCatalogueNumber: String,

    @SerialName("remasterTitle")
    val remasterTitle: String,

    val media: String,

    val encoding: String,

    val format: String,

    @SerialName("hasLog")
    val hasLog: Boolean,

    @SerialName("logScore")
    val logScore: Int,

    @SerialName("hasCue")
    val hasCue: Boolean,

    val scene: Boolean,

    @SerialName("vanityHouse")
    val vanityHouse: Boolean,

    @SerialName("fileCount")
    val fileCount: Int,

    val time: String,

    val size: Long,

    val snatches: Int,

    val seeders: Int,

    val leechers: Int,

    @SerialName("isFreeleech")
    val isFreeleech: Boolean,

    @SerialName("isNeutralLeech")
    val isNeutralLeech: Boolean,

    @SerialName("isFreeload")
    val isFreeload: Boolean,

    @SerialName("isPersonalFreeleech")
    val isPersonalFreeleech: Boolean,

    val trumpable: Boolean,

    @SerialName("canUseToken")
    val canUseToken: Boolean
)

@Serializable
data class RedactedArtist(
    val id: Long,
    val name: String,

    @SerialName("aliasid")
    val aliasId: Long
)

// ============== Release Check Result ==============

/**
 * Result of checking if a release exists on Redacted
 */
data class ReleaseCheckResult(
    val exists: Boolean,
    val barcode: String,
    val artist: String? = null,
    val album: String? = null,
    val year: Int? = null,
    val torrentGroups: List<RedactedTorrentGroup>? = null
)
