package dev.appolon.personarr.data.api

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/**
 * Rate limiter to ensure we don't exceed Redacted.sh API limits.
 *
 * API Key Login: 10 requests every 10 seconds
 */
class RateLimiter(
    private val maxRequests: Int = 10,
    private val timeWindowMs: Long = 10_000L
) {
    private val requestTimes = mutableListOf<Instant>()
    private val mutex = Mutex()

    /**
     * Suspends until a request can be made without exceeding the rate limit.
     * Call this before making any API request.
     */
    suspend fun <T> acquire(block: suspend () -> T): T {
        mutex.withLock {
            val now = Clock.System.now()

            // Remove requests outside the time window
            requestTimes.removeAll {
                now.minus(it).inWholeMilliseconds >= timeWindowMs
            }

            // If we're at the limit, wait until the oldest request expires
            if (requestTimes.size >= maxRequests) {
                val oldestRequest = requestTimes.first()
                val timeUntilOldestExpires = timeWindowMs - now.minus(oldestRequest).inWholeMilliseconds

                if (timeUntilOldestExpires > 0) {
                    mutex.releaseLock() // Release lock while waiting
                    kotlinx.coroutines.delay(timeUntilOldestExpires)
                    mutex.acquireLock()   // Reacquire before proceeding
                    // Clean up expired requests again after waiting
                    val afterWait = Clock.System.now()
                    requestTimes.removeAll {
                        afterWait.minus(it).inWholeMilliseconds >= timeWindowMs
                    }
                }
            }

            // Record this request
            requestTimes.add(now)
        }

        // Execute the actual request
        return block()
    }

    private fun Mutex.releaseLock() {
        // Internal helper - release the lock
        this.unlock()
    }

    private suspend fun Mutex.acquireLock() {
        // Internal helper - acquire the lock
        this.lock()
    }
}
