package dev.appolon.personarr.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Discogs API service for looking up release information by barcode
 * Discogs Database API - no authentication required for basic searches
 */
object DiscogsApiService {

    // Debug callback to receive logs
    var debugCallback: ((String) -> Unit)? = null

    private const val BASE_URL = "https://api.discogs.com"
    private const val USER_AGENT = "Personarr/1.0"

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
        debugCallback?.invoke("[Discogs] $message")
    }

    /**
     * Search for a release by barcode (UPC/EAN)
     * Returns: Release information including artist, album, year
     */
    suspend fun searchByBarcode(barcode: String): DiscogsRelease? {
        val url = "$BASE_URL/database/search?type=release&barcode=$barcode&per_page=1"

        log("=== DISCOGS SEARCH REQUEST ===")
        log("URL: $url")
        log("Headers: User-Agent: $USER_AGENT")

        val request = Request.Builder()
            .url(url)
            .addHeader("User-Agent", USER_AGENT)
            .get()
            .build()

        try {
            val response = client.newCall(request).execute()

            log("Response code: ${response.code}")
            log("Response message: ${response.message}")

            if (!response.isSuccessful) {
                log("❌ Request failed: ${response.code}")
                return null
            }

            val responseBody = response.body?.string()
            if (responseBody != null) {
                log("Response body (first 500 chars): ${responseBody.take(500)}")
                val searchResponse = json.decodeFromString<DiscogsSearchResponse>(responseBody)

                log("Parsed ${searchResponse.results.size} results")

                if (searchResponse.results.isEmpty()) {
                    log("❌ No results found")
                    return null
                }

                // Get the first result and fetch detailed info
                val firstResult = searchResponse.results.first()
                log("Fetching details for release ID: ${firstResult.id}")

                val releaseDetails = getReleaseDetails(firstResult.id.toString())

                if (releaseDetails != null) {
                    // Parse artist and album from the title
                    val artist = releaseDetails.artists.firstOrNull()?.name ?: "Unknown Artist"
                    val album = releaseDetails.title.substringAfter(" - ").takeIf { it != releaseDetails.title }
                        ?: releaseDetails.title

                    log("✓ Release details parsed:")
                    log("   Artist: $artist")
                    log("   Album: $album")
                    log("   Year: ${releaseDetails.year}")

                    return DiscogsRelease(
                        artist = artist,
                        album = album,
                        year = releaseDetails.year,
                        formats = releaseDetails.formats?.map { it.name },
                        barcode = barcode
                    )
                }

                // Fallback: parse from search result
                val title = firstResult.title
                val artist = title.substringBefore(" - ").takeIf { " - " in title } ?: "Unknown Artist"
                val album = title.substringAfter(" - ").takeIf { " - " in title } ?: title

                log("Using search result as fallback:")
                log("   Artist: $artist")
                log("   Album: $album")

                return DiscogsRelease(
                    artist = artist,
                    album = album,
                    year = firstResult.year,
                    formats = firstResult.format,
                    barcode = barcode
                )
            } else {
                log("❌ Empty response body")
                return null
            }

        } catch (e: Exception) {
            log("❌ Exception: ${e::class.simpleName}: ${e.message}")
            e.printStackTrace()
            return null
        }
    }

    /**
     * Get detailed release information by Discogs release ID
     */
    suspend fun getReleaseDetails(releaseId: String): DiscogsReleaseDetail? {
        val url = "$BASE_URL/releases/$releaseId"

        log("=== DISCOGS RELEASE DETAILS ===")
        log("URL: $url")

        val request = Request.Builder()
            .url(url)
            .addHeader("User-Agent", USER_AGENT)
            .get()
            .build()

        try {
            val response = client.newCall(request).execute()

            log("Response code: ${response.code}")

            if (!response.isSuccessful) {
                log("❌ Failed to get release details")
                return null
            }

            val responseBody = response.body?.string()
            if (responseBody != null) {
                log("Response body (first 300 chars): ${responseBody.take(300)}")
                return json.decodeFromString<DiscogsReleaseDetail>(responseBody)
            }

            return null

        } catch (e: Exception) {
            log("❌ Exception getting release details: ${e.message}")
            e.printStackTrace()
            return null
        }
    }
}

// ============== Response Models ==============

@Serializable
data class DiscogsSearchResponse(
    val results: List<DiscogsSearchResult>
)

@Serializable
data class DiscogsSearchResult(
    val id: Long,
    val title: String,
    val type: String,
    @SerialName("resource_url")
    val resourceUrl: String,
    val year: Int? = null,
    val format: List<String>? = null,
    val barcode: List<String>? = null
)

/**
 * Simplified release info from Discogs
 */
data class DiscogsRelease(
    val artist: String,
    val album: String,
    val year: Int?,
    val formats: List<String>?,
    val barcode: String
)

/**
 * Detailed Discogs release information
 */
@Serializable
data class DiscogsReleaseDetail(
    val id: Long,
    val title: String,
    val artists: List<DiscogsArtist>,
    val year: Int?,
    val formats: List<DiscogsFormat>? = null,
    val identifiers: List<DiscogsIdentifier>? = null
)

@Serializable
data class DiscogsArtist(
    val id: Long,
    val name: String,
    @SerialName("join")
    val join: String? = null
)

@Serializable
data class DiscogsFormat(
    val name: String,
    val descriptions: List<String>? = null
)

@Serializable
data class DiscogsIdentifier(
    val type: String,
    val value: String
)
