// AiFusionEntryPoint.kt

package com.mochyy.mochymusic.di

import com.mochyy.mochymusic.ai.AiFusionClient
import com.mochyy.mochymusic.ai.AiFusionService
import com.mochyy.mochymusic.ai.AiHistoryStore
import com.mochyy.mochymusic.ai.AiSpeechEngine
import com.mochyy.mochymusic.ai.MusicMemoryEngine
import com.mochyy.mochymusic.stems.EduStemEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** the AI screens aren't view-model driven, they ask for the pieces they use directly */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AiFusionEntryPoint {
    fun aiFusionService(): AiFusionService
    fun aiFusionClient(): AiFusionClient
    fun aiHistoryStore(): AiHistoryStore
    fun aiSpeechEngine(): AiSpeechEngine
    fun eduStemEngine(): EduStemEngine
    fun musicMemoryEngine(): MusicMemoryEngine
}
