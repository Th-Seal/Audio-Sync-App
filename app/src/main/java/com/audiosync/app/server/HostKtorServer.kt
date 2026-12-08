package com.audiosync.app.server

import android.content.Context
import com.audiosync.app.audio.ChirpSignalGenerator
import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.ProtocolJson
import com.audiosync.app.protocol.ProtocolMessage
import com.audiosync.app.protocol.TrackMeta
import io.ktor.http.ContentRange
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.autohead.AutoHeadResponse
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import java.io.File
import java.time.Duration
import java.util.UUID

interface TrackContentProvider {
    fun getTrackMeta(trackId: String): TrackMeta?
    fun openTrackFile(trackId: String): File? = null
    fun openTrackBytes(trackId: String): ByteArray? = null
}

fun interface WebAssetProvider {
    fun readAsset(fileName: String): ByteArray?
}

class AndroidWebAssetProvider(private val context: Context) : WebAssetProvider {
    override fun readAsset(fileName: String): ByteArray? {
        val cleanName = fileName.trimStart('/').substringAfterLast('/')
        return runCatching {
            context.assets.open("web/$cleanName").use { it.readBytes() }
        }.getOrNull()
    }
}

@Serializable
data class SessionInfoResponse(
    val roomName: String,
    val currentTrack: TrackMeta? = null
)

class HostKtorServer(
    private val sessionManager: HostSessionManager,
    private val trackProvider: TrackContentProvider,
    private val webAssetProvider: WebAssetProvider,
    private val chirpWavProvider: () -> ByteArray = { ChirpSignalGenerator.generateChirpWavBytes() },
    private val onProtocolEvent: (ProtocolMessage) -> Unit = {}
) {
    private var engine: ApplicationEngine? = null
    var boundPort: Int = 0
        private set

    fun start(preferredPort: Int = DEFAULT_PORT): Int {
        if (engine != null) return boundPort
        val candidates = if (preferredPort == 0) {
            listOf(0)
        } else {
            (preferredPort..(preferredPort + 10)).toList() + 0
        }
        var lastError: Throwable? = null
        for (portCandidate in candidates) {
            val attempt = runCatching {
                val server = embeddedServer(CIO, host = "0.0.0.0", port = portCandidate) {
                    configureAudioSyncModule(
                        sessionManager = sessionManager,
                        trackProvider = trackProvider,
                        webAssetProvider = webAssetProvider,
                        chirpWavProvider = chirpWavProvider,
                        onProtocolEvent = onProtocolEvent
                    )
                }
                server.start(wait = false)
                val actualPort = runCatching {
                    runBlocking {
                        (server as? CIOApplicationEngine)?.resolvedConnectors()?.firstOrNull()?.port
                    }
                }.getOrNull() ?: portCandidate
                server to actualPort
            }
            if (attempt.isSuccess) {
                val (server, actualPort) = attempt.getOrThrow()
                engine = server
                boundPort = actualPort
                return boundPort
            } else {
                lastError = attempt.exceptionOrNull()
            }
        }
        throw IllegalStateException("No se pudo iniciar el servidor local: ${lastError?.message}", lastError)
    }

    fun stop() {
        engine?.stop(gracePeriodMillis = 200, timeoutMillis = 500)
        engine = null
        boundPort = 0
    }

    companion object {
        const val DEFAULT_PORT = 8765
    }
}

fun Application.configureAudioSyncModule(
    sessionManager: HostSessionManager,
    trackProvider: TrackContentProvider,
    webAssetProvider: WebAssetProvider,
    chirpWavProvider: () -> ByteArray = { ChirpSignalGenerator.generateChirpWavBytes() },
    onProtocolEvent: (ProtocolMessage) -> Unit = {}
) {
    install(WebSockets) {
        pingPeriod = Duration.ofSeconds(10)
        timeout = Duration.ofSeconds(30)
        maxFrameSize = Long.MAX_VALUE
        masking = false
    }
    install(ContentNegotiation) {
        json(ProtocolJson)
    }
    install(AutoHeadResponse)
    install(PartialContent)

    routing {
        get("/") {
            val token = call.request.queryParameters["token"]
            if (!sessionManager.isValidToken(token)) {
                call.respondText(
                    "Token de sesión inválido o faltante.",
                    status = HttpStatusCode.Unauthorized
                )
                return@get
            }
            serveHtmlAsset(webAssetProvider) { bytes ->
                call.respondBytes(bytes, ContentType.Text.Html)
            } ?: call.respondText("Cliente Web no disponible", status = HttpStatusCode.NotFound)
        }

        get("/join") {
            val token = call.request.queryParameters["token"]
            if (!sessionManager.isValidToken(token)) {
                call.respondText(
                    "Token de sesión inválido o faltante.",
                    status = HttpStatusCode.Unauthorized
                )
                return@get
            }
            serveHtmlAsset(webAssetProvider) { bytes ->
                call.respondBytes(bytes, ContentType.Text.Html)
            } ?: call.respondText("Cliente Web no disponible", status = HttpStatusCode.NotFound)
        }

        get("/assets/{fileName}") {
            val fileName = call.parameters["fileName"].orEmpty()
            if (fileName.isBlank() || fileName.contains("..")) {
                call.respond(HttpStatusCode.BadRequest)
                return@get
            }
            val bytes = webAssetProvider.readAsset(fileName)
            if (bytes == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }
            val contentType = when {
                fileName.endsWith(".css") -> ContentType.Text.CSS
                fileName.endsWith(".js") -> ContentType.Application.JavaScript
                fileName.endsWith(".html") -> ContentType.Text.Html
                fileName.endsWith(".svg") -> ContentType.Image.SVG
                else -> ContentType.Application.OctetStream
            }
            call.respondBytes(bytes, contentType)
        }

        get("/api/session") {
            val token = call.request.queryParameters["token"]
                ?: call.request.headers["X-Session-Token"]
            if (!sessionManager.isValidToken(token)) {
                call.respond(HttpStatusCode.Unauthorized)
                return@get
            }
            call.respond(
                SessionInfoResponse(
                    roomName = sessionManager.roomName,
                    currentTrack = sessionManager.currentTrack.value
                )
            )
        }

        get("/api/chirp.wav") {
            val token = call.request.queryParameters["token"]
                ?: call.request.headers["X-Session-Token"]
            if (!sessionManager.isValidToken(token)) {
                call.respond(HttpStatusCode.Unauthorized)
                return@get
            }
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondBytes(chirpWavProvider(), ContentType.parse("audio/wav"))
        }

        get("/api/tracks/{trackId}") {
            val token = call.request.queryParameters["token"]
                ?: call.request.headers["X-Session-Token"]
            if (!sessionManager.isValidToken(token)) {
                call.respond(HttpStatusCode.Unauthorized)
                return@get
            }
            val trackId = call.parameters["trackId"].orEmpty()
            val meta = trackProvider.getTrackMeta(trackId)
            if (meta == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }

            val file = trackProvider.openTrackFile(trackId)
            if (file != null && file.exists()) {
                call.response.header(HttpHeaders.AcceptRanges, "bytes")
                call.respondFile(file)
                return@get
            }

            val bytes = trackProvider.openTrackBytes(trackId)
            if (bytes == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }

            val mime = runCatching { ContentType.parse(meta.mimeType) }
                .getOrDefault(ContentType.Application.OctetStream)
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            val rangeHeader = call.request.headers[HttpHeaders.Range]
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val spec = rangeHeader.removePrefix("bytes=").trim()
                val parts = spec.split("-", limit = 2)
                val total = bytes.size.toLong()
                val start = parts[0].toLongOrNull() ?: 0L
                val end = parts.getOrNull(1)?.toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1)
                if (start in 0..end && end < total) {
                    val slice = bytes.copyOfRange(start.toInt(), end.toInt() + 1)
                    call.response.header(
                        HttpHeaders.ContentRange,
                        "bytes $start-$end/$total"
                    )
                    call.respondBytes(slice, mime, HttpStatusCode.PartialContent)
                    return@get
                }
            }
            call.respondBytes(bytes, mime, HttpStatusCode.OK)
        }

        webSocket("/ws") {
            val token = call.request.queryParameters["token"]
            if (!sessionManager.isValidToken(token)) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid session token"))
                return@webSocket
            }

            var registeredId: String? = null
            val queryDeviceId = call.request.queryParameters["deviceId"]
            val queryName = call.request.queryParameters["name"]
            val queryType = call.request.queryParameters["clientType"]
                ?.let { runCatching { ClientType.valueOf(it) }.getOrNull() }

            if (!queryDeviceId.isNullOrBlank()) {
                val welcome = sessionManager.registerPeer(
                    deviceId = queryDeviceId,
                    displayName = queryName ?: "Dispositivo",
                    clientType = queryType ?: ClientType.WEB,
                    session = this
                )
                registeredId = queryDeviceId
                send(
                    Frame.Text(
                        ProtocolJson.encodeToString(ProtocolMessage.serializer(), welcome)
                    )
                )
            }

            try {
                for (frame in incoming) {
                    if (frame !is Frame.Text) continue
                    val raw = frame.readText()
                    val msg = runCatching {
                        ProtocolJson.decodeFromString(ProtocolMessage.serializer(), raw)
                    }.getOrNull() ?: continue

                    when (msg) {
                        is ProtocolMessage.HelloRequest -> {
                            val id = msg.deviceId.ifBlank { UUID.randomUUID().toString() }
                            registeredId = id
                            val welcome = sessionManager.registerPeer(
                                deviceId = id,
                                displayName = msg.displayName,
                                clientType = msg.clientType,
                                session = this
                            )
                            send(
                                Frame.Text(
                                    ProtocolJson.encodeToString(ProtocolMessage.serializer(), welcome)
                                )
                            )
                        }
                        is ProtocolMessage.ClockPing -> {
                            val t2 = sessionManager.clockMs()
                            val pong = ProtocolMessage.ClockPong(
                                seq = msg.seq,
                                t1ClientMs = msg.t1ClientMs,
                                t2HostMs = t2,
                                t3HostMs = sessionManager.clockMs()
                            )
                            send(
                                Frame.Text(
                                    ProtocolJson.encodeToString(ProtocolMessage.serializer(), pong)
                                )
                            )
                        }
                        is ProtocolMessage.ClientTrackReady -> {
                            sessionManager.markTrackReady(
                                deviceId = msg.deviceId,
                                trackId = msg.trackId,
                                ready = msg.ready
                            )
                            onProtocolEvent(msg)
                        }
                        is ProtocolMessage.OffsetUpdate -> {
                            sessionManager.updateOffset(
                                deviceId = msg.deviceId,
                                offsetMs = msg.offsetMs,
                                source = msg.source,
                                calibrationMode = msg.calibrationMode,
                                listenerDeviceId = msg.listenerDeviceId
                            )
                            onProtocolEvent(msg)
                        }
                        else -> {
                            onProtocolEvent(msg)
                        }
                    }
                }
            } finally {
                val id = registeredId
                if (id != null) {
                    sessionManager.unregisterPeer(id, this)
                }
            }
        }
    }
}

private suspend inline fun serveHtmlAsset(
    provider: WebAssetProvider,
    respond: (ByteArray) -> Unit
): Unit? {
    val bytes = provider.readAsset("index.html") ?: return null
    respond(bytes)
    return Unit
}
