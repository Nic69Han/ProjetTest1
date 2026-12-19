package app.grappin.journal

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class JournalNetListenerTest {
    private fun client(log: JournalLog) = OkHttpClient.Builder().eventListenerFactory(JournalNetListener.Factory(log)).build()

    @Test fun a_refused_reply_is_a_line_with_the_domain_status_and_code_but_no_path() {
        val log = JournalLog(50, { 1L }, 0)
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setResponseCode(503))
            s.enqueue(MockResponse().setResponseCode(404))
            s.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            s.start()
            val c = client(log)
            for (path in listOf("/private/one?token=abc", "/two", "/three")) c.newCall(Request.Builder().url(s.url(path)).build()).execute().close()
        }
        val lines = log.snapshot().asReversed()
        assertEquals(2, lines.size)
        assertEquals(JournalLevel.ERROR, lines[0].level)
        assertEquals("503", lines[0].detail[JournalKeys.HTTP]); assertEquals("ERR_HTTP_503", lines[0].detail[JournalKeys.CODE])
        assertEquals(JournalLevel.WARN, lines[1].level); assertEquals("404", lines[1].detail[JournalKeys.HTTP])
        for (l in lines) { assertTrue(l.message, l.message.startsWith("Refused · ")); assertFalse("private" in l.message || "token" in l.message || "/" in l.message) }
    }

    @Test fun a_failed_connection_is_an_error_with_a_code_and_a_cancelled_call_is_not() {
        val log = JournalLog(50, { 1L }, 0)
        val closed = ServerSocket(0).use { it.localPort }
        val c = client(log)
        try { c.newCall(Request.Builder().url("http://127.0.0.1:$closed/secret/path").build()).execute() } catch (_: IOException) { }
        val e = log.snapshot().single()
        assertEquals(JournalLevel.ERROR, e.level); assertEquals(JournalTag.NET, e.tag)
        assertEquals("Could not connect · [ip]", e.message)
        assertEquals("ERR_CONNECT", e.detail[JournalKeys.CODE])
        assertFalse("secret" in e.toString() || "$closed" in e.message)

        val log2 = JournalLog(50, { 1L }, 0)
        val call = client(log2).newCall(Request.Builder().url("http://127.0.0.1:$closed/x").build())
        call.cancel()
        try { call.execute() } catch (_: IOException) { }
        assertEquals(0, log2.size)
    }

    @Test fun exceptions_map_to_short_codes() {
        assertEquals("ERR_TIMEOUT", JournalNetListener.codeOf(SocketTimeoutException()))
        assertEquals("ERR_DNS", JournalNetListener.codeOf(UnknownHostException("x")))
        assertEquals("ERR_TLS", JournalNetListener.codeOf(javax.net.ssl.SSLException("x")))
        assertEquals("ERR_IO", JournalNetListener.codeOf(IOException("x")))
        assertEquals("Timeout", JournalNetListener.messageOf("ERR_TIMEOUT"))
    }
}
