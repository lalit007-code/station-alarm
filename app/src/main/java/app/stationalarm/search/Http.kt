package app.stationalarm.search

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

class Request(val url: String, val headers: Map<String, String> = emptyMap(), val json: String? = null)

class Response(val code: Int, val body: String)

/** Sends a request. Throws [SearchException] when there is no answer at all. */
fun interface Http {
    suspend fun send(request: Request): Response
}

object Web : Http {
    /** For the whole request. After this the app uses OpenStreetMap instead of Google. */
    private const val TIMEOUT_MS = 5_000L

    override suspend fun send(request: Request): Response = try {
        withTimeout(TIMEOUT_MS) {
            suspendCancellableCoroutine { waiting ->
                val connection = URL(request.url).openConnection() as HttpURLConnection
                val background = Dispatchers.IO.asExecutor()
                // The user typed on, or it took too long.
                waiting.invokeOnCancellation { background.execute(connection::disconnect) }
                background.execute { waiting.resumeWith(runCatching { exchange(connection, request) }) }
            }
        }
    } catch (e: TimeoutCancellationException) {
        throw SearchException("No answer within 5 seconds", cause = e)
    } catch (e: SearchException) {
        throw e
    } catch (e: IOException) {
        throw SearchException("No connection", cause = e)
    }

    private fun exchange(connection: HttpURLConnection, request: Request): Response = try {
        connection.connectTimeout = TIMEOUT_MS.toInt()
        connection.readTimeout = TIMEOUT_MS.toInt()
        request.headers.forEach(connection::setRequestProperty)
        if (request.json != null) {
            connection.doOutput = true // Makes it a POST request.
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(request.json.toByteArray()) }
        }
        val code = connection.responseCode
        val stream = if (code < 400) connection.inputStream else connection.errorStream
        Response(code, stream?.use { it.readBytes().decodeToString() }.orEmpty())
    } finally {
        connection.disconnect()
    }
}
