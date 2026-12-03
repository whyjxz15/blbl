package blbl.cat3399.core.phoneinput

import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneInputServerTest {
    @Test
    fun servesPhoneInputPageAtRootAndIndexPaths() {
        val server = PhoneInputServer(dispatchToMainThread = { it() })
        try {
            assertTrue(startWithRetry(server))

            for (path in listOf("/", "/index.html")) {
                val response = request(path)

                assertEquals(200, response.status)
                assertTrue(response.contentType.startsWith("text/html; charset=utf-8"))
                assertTrue(response.body.contains("投送到搜索框"))
                assertTrue(response.body.contains("直接搜索"))
                assertTrue(response.body.contains("已发送"))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun reportsStatusAndReturnsNotFoundForUnsupportedRoutes() {
        val server = PhoneInputServer(dispatchToMainThread = { it() })
        try {
            assertTrue(startWithRetry(server))

            val status = request("/status")
            assertEquals(200, status.status)
            assertEquals("application/json; charset=utf-8", status.contentType)
            assertEquals("""{"running":true,"port":9529}""", status.body)

            val missing = request("/missing")
            assertEquals(404, missing.status)
            assertEquals("path=/missing", missing.body)
        } finally {
            server.stop()
        }
    }

    @Test
    fun deliversUtf8FillAndSearchSubmissionsToListener() {
        val server = PhoneInputServer(dispatchToMainThread = { it() })
        val received = LinkedBlockingQueue<Input>()
        val receivedBoth = CountDownLatch(2)
        server.setListener(
            PhoneInputServer.Listener { text, action ->
                received.add(Input(text, action))
                receivedBoth.countDown()
            },
        )
        try {
            assertTrue(startWithRetry(server))

            val fill = postInput("""{"text":"中文搜索","action":"fill"}""")
            assertEquals(200, fill.status)
            assertEquals("""{"ok":true}""", fill.body)

            val search = postInput("""{"text":"日本語 search","action":"search"}""")
            assertEquals(200, search.status)
            assertEquals("""{"ok":true}""", search.body)

            assertTrue(receivedBoth.await(5, TimeUnit.SECONDS))
            assertEquals(
                listOf(
                    Input("中文搜索", PhoneInputServer.Action.FILL),
                    Input("日本語 search", PhoneInputServer.Action.SEARCH),
                ),
                listOf(received.poll(), received.poll()),
            )
        } finally {
            server.stop()
        }
    }

    @Test
    fun rejectsMalformedBlankAndMissingInputPayloads() {
        val server = PhoneInputServer(dispatchToMainThread = { it() })
        val received = LinkedBlockingQueue<Input>()
        server.setListener(PhoneInputServer.Listener { text, action -> received.add(Input(text, action)) })
        try {
            assertTrue(startWithRetry(server))

            val responses =
                listOf(
                    postRawInput("{"),
                    postRawInput("""{"text":"   ","action":"search"}"""),
                    postRawInput("""{"action":"fill"}"""),
                    postRawInput(""),
                    postRawInput("", contentLength = null),
                )

            assertTrue(responses.all { it.status == 400 })
            assertTrue(responses.all { it.body == """{"ok":false}""" })
            assertTrue(received.isEmpty())
        } finally {
            server.stop()
        }
    }

    @Test
    fun rejectsOversizedAndIntOverflowingContentLengths() {
        val server = PhoneInputServer(dispatchToMainThread = { it() })
        try {
            assertTrue(startWithRetry(server))

            val oversized = postRawInput("", contentLength = "65537")
            val intOverflow = postRawInput("", contentLength = "2147483648")

            assertEquals(413, oversized.status)
            assertEquals(413, intOverflow.status)
            assertEquals("""{"ok":false}""", oversized.body)
            assertEquals("""{"ok":false}""", intOverflow.body)
        } finally {
            server.stop()
        }
    }

    @Test
    fun stoppingServerReleasesFixedPort() {
        val server = PhoneInputServer(dispatchToMainThread = { it() })
        assertTrue(startWithRetry(server))
        assertTrue(server.isRunning)

        server.stop()

        assertFalse(server.isRunning)
        assertThrows(IOException::class.java) {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", PhoneInputServer.PORT), 500) }
        }
    }

    private fun startWithRetry(server: PhoneInputServer): Boolean {
        // CI 上偶发「9529 被短暂占用」导致绑定失败，重试几秒兜底
        repeat(30) {
            if (server.start()) return true
            Thread.sleep(500)
        }
        return server.start()
    }

    private fun request(path: String): Response {
        val connection = URL("http://127.0.0.1:${PhoneInputServer.PORT}$path").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        return readResponse(connection)
    }

    private fun postInput(body: String): Response {
        val connection = URL("http://127.0.0.1:${PhoneInputServer.PORT}/input").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return readResponse(connection)
    }

    private fun postRawInput(body: String, contentLength: String? = body.toByteArray(Charsets.UTF_8).size.toString()): Response {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val socket = Socket("127.0.0.1", PhoneInputServer.PORT)
        socket.soTimeout = 3_000
        return socket.use {
            val headers =
                buildString {
                    append("POST /input HTTP/1.1\r\n")
                    append("Host: 127.0.0.1:${PhoneInputServer.PORT}\r\n")
                    append("Connection: close\r\n")
                    append("Content-Type: application/json; charset=utf-8\r\n")
                    if (contentLength != null) append("Content-Length: $contentLength\r\n")
                    append("\r\n")
                }
            it.getOutputStream().apply {
                write(headers.toByteArray(Charsets.ISO_8859_1))
                write(bodyBytes)
                flush()
            }

            val response = it.getInputStream().bufferedReader(Charsets.ISO_8859_1).readText()
            val statusLine = response.substringBefore("\r\n")
            Response(
                status = statusLine.split(' ')[1].toInt(),
                contentType = response.lineSequence().first { it.startsWith("Content-Type: ") }.substringAfter(": "),
                body = response.substringAfter("\r\n\r\n"),
            )
        }
    }

    private fun readResponse(connection: HttpURLConnection): Response {
        return try {
            val status = connection.responseCode
            val responseStream = if (status >= 400) connection.errorStream else connection.inputStream
            Response(
                status = status,
                contentType = connection.contentType.orEmpty(),
                body = responseStream.bufferedReader(Charsets.UTF_8).use { it.readText() },
            )
        } finally {
            connection.disconnect()
        }
    }

    private data class Input(val text: String, val action: PhoneInputServer.Action)

    private data class Response(val status: Int, val contentType: String, val body: String)
}
