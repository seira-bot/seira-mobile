package bot.seira.companion.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking

class LaunchClaimedTest {
    private fun claimedSlot(): Pair<PairingSecretStore, String> {
        val store = PairingSecretStore()
        val handle = checkNotNull(store.open())
        assertTrue(store.beginAttempt(handle))
        assertTrue(store.isRedeeming())
        return store to handle
    }

    private fun assertFree(store: PairingSecretStore, handle: String, released: Boolean) {
        assertTrue(released, "release must run")
        assertFalse(store.isRedeeming())
        assertTrue(store.beginAttempt(handle))
    }

    @Test
    fun theCodeRequestPathFreesTheSlotWhenTheScreenScopeIsAlreadyCancelled() = runBlocking<Unit> {
        val (store, handle) = claimedSlot()
        var released = false
        val scope = CoroutineScope(Job().apply { cancel() })
        scope.launchClaimed(release = { released = true; store.endAttempt(handle) }) {
            try {
                awaitCancellation()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
            }
        }.join()
        assertFree(store, handle, released)
    }

    @Test
    fun theVerifyPathFreesTheSlotWhenTheScreenScopeIsAlreadyCancelled() = runBlocking<Unit> {
        val (store, handle) = claimedSlot()
        var released = false
        var cleared = false
        val scope = CoroutineScope(Job().apply { cancel() })
        scope.launchClaimed(release = { released = true; store.endAttempt(handle) }) {
            try {
                awaitCancellation()
                cleared = true
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
            }
        }.join()
        assertFalse(cleared)
        assertFree(store, handle, released)
    }

    @Test
    fun theSlotIsFreedWhenTheBlockFails() = runBlocking<Unit> {
        val (store, handle) = claimedSlot()
        var released = false
        val job = CoroutineScope(Job() + CoroutineExceptionHandler { _, _ -> }).launchClaimed(release = { released = true; store.endAttempt(handle) }) {
            throw IllegalStateException("failed")
        }
        job.join()
        assertFree(store, handle, released)
    }
}
