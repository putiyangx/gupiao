package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.server.ServerRead
import com.example.data.server.ServerSession
import com.example.data.server.ServerSessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerOfflineCacheTest {
    @Test
    fun snapshotsSurviveRestartOnlyWithinTheSameSessionAndCannotReturnAfterLogout() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val store = ServerSessionStore(context)
        val original = ServerSession("https://stocks.test/", "alice", "token", UUID.randomUUID().toString())
        val otherServer = original.copy(endpoint = "https://other.test/")
        val otherUser = original.copy(username = "bob")
        val freshLogin = original.copy(scopeId = UUID.randomUUID().toString())
        val cache = store.cacheFor(original)
        val path = "/api/v1/state"
        try {
            cache.write(path, ServerRead("state", 42L))
            assertEquals("state", ServerSessionStore(context).cacheFor(original).read(path)?.value)
            assertEquals(42L, cache.read(path)?.asOf)
            assertNull(store.cacheFor(otherServer).read(path))
            assertNull(store.cacheFor(otherUser).read(path))
            assertNull(store.cacheFor(freshLogin).read(path))

            cache.clear()
            cache.write(path, ServerRead("in-flight stale result", 43L))
            assertNull(store.cacheFor(original).read(path))
        } finally {
            cache.clear()
        }
    }
}
