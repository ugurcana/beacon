package io.github.ugurcana.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class StreamRetryPolicyTest {
    @Test
    fun `a missing connection is worth waiting for`() {
        listOf(UnknownHostException(), ConnectException(), SocketTimeoutException()).forEach {
            assertTrue(StreamRetryPolicy.isTemporary(it))
        }
    }

    @Test
    fun `a busy server is asked again, a refusal is final`() {
        listOf(408, 429, 500, 502, 503, 504).forEach { assertTrue(StreamRetryPolicy.isTemporaryStatus(it)) }
        listOf(400, 401, 403, 404, 410, 416).forEach { assertFalse(StreamRetryPolicy.isTemporaryStatus(it)) }
    }

    @Test
    fun `however long it has been away, the next attempt is seconds off`() {
        assertEquals(1_000L, StreamRetryPolicy.delayFor(1))
        assertEquals(5_000L, StreamRetryPolicy.delayFor(100_000))
    }
}
