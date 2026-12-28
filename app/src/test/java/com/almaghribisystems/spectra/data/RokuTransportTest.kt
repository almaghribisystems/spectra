package com.almaghribisystems.spectra.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class RokuTransportTest {
    private val info = "<device-info><model-name>Test TV</model-name><is-tv>true</is-tv></device-info>"

    @Test fun verifyThenSendRemoteCommandsAndReconnect() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val device = TvDevice("Mock Roku", "127.0.0.1", server.port)
        val client = RokuClient()
        try {
            assertTrue(client.keypress(device, "Home").isFailure)
            server.enqueue(MockResponse().setBody(info))
            val paired = client.verify(device).getOrThrow()
            assertTrue(paired.verified)
            assertTrue(paired.isTv)
            assertEquals("Test TV", paired.model)
            assertEquals("/query/device-info", server.takeRequest(2, TimeUnit.SECONDS)?.path)
            server.enqueue(MockResponse())
            assertTrue(client.keypress(paired, "Home").isSuccess)
            val command = server.takeRequest(2, TimeUnit.SECONDS)
            assertEquals("POST", command?.method)
            assertEquals("/keypress/Home", command?.path)
            server.enqueue(MockResponse().setBody(info))
            assertTrue(client.verify(paired).isSuccess)
            assertEquals("/query/device-info", server.takeRequest(2, TimeUnit.SECONDS)?.path)
            server.enqueue(MockResponse())
            assertTrue(client.keypress(paired, "Home").isSuccess)
            assertEquals("/keypress/Home", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        } finally { server.shutdown() }
        assertTrue(client.verify(device).isFailure)
    }
}
