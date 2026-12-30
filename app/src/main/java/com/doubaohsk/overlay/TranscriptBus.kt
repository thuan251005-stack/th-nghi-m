package com.doubaohsk.overlay

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object TranscriptBus {
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val events = _events.asSharedFlow()

    fun emitChineseText(text: String) {
        _events.tryEmit(text)
    }
}
