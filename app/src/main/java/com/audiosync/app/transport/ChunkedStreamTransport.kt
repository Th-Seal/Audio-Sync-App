package com.audiosync.app.transport

import com.audiosync.app.protocol.TrackMeta
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * AudioTransport implementation for live chunked Opus streaming (TransportKind.CHUNKED_STREAM).
 * Coexists with PrebufferedFileTransport without altering local file playback.
 */
class ChunkedStreamTransport : AudioTransport {
    override val kind: TransportKind = TransportKind.CHUNKED_STREAM

    private val _state = MutableStateFlow<TransportState>(TransportState.Idle)
    override val state: StateFlow<TransportState> = _state.asStateFlow()

    override suspend fun prepare(
        track: TrackMeta,
        downloadUrl: String
    ): Result<TransportState.Ready> {
        _state.value = TransportState.Preparing(track.trackId, 1f)
        val ready = TransportState.Ready(track = track, cachedFile = null)
        _state.value = ready
        return Result.success(ready)
    }

    override suspend fun release() {
        _state.value = TransportState.Idle
    }
}
