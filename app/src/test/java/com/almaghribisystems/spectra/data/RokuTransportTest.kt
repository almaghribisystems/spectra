package com.almaghribisystems.spectra.data

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class RokuTransportTest {
    @Test fun verifyThenSendRemoteCommandsAndReconnect() = runBlocking {
        val commands = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val device = TvDevice("Mock Roku", "127.0.0.1", server.address.port)
        val client = RokuClient()
        server.createContext("/query/device-info") { exchange ->
            val body = "<device-info><model-name>Test TV</model-name><is-tv>true</is-tv></device-info>".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/keypress/Home") { exchange ->
            if (exchange.requestMethod == "POST") commands.incrementAndGet()
            exchange.requestBody.close()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            assertTrue(client.keypress(device, "Home").isFailure)
            val paired = client.verify(device).getOrThrow()
            assertTrue(paired.verified)
            assertTrue(paired.isTv)
            assertEquals("Test TV", paired.model)
            assertTrue(client.keypress(paired, "Home").isSuccess)
            assertEquals(1, commands.get())
            assertTrue(client.verify(paired).isSuccess)
            assertTrue(client.keypress(paired, "Home").isSuccess)
            assertEquals(2, commands.get())
        } finally { server.stop(0) }
        assertTrue(client.verify(device).isFailure)
    }
}
