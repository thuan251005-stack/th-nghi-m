package com.doubaohsk.overlay

data class TranscriptItem(
    val id: Long,
    val hanzi: String,
    val pinyin: String,
    val vietnamese: String = "",
    val isTranslating: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)
