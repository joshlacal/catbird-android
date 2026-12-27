package blue.catbird

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.services.moderation.ModerationEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Supply real quote filtering to the offline engagement screen tests. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface EngagementTestEntryPoint {
    fun preferences(): PreferencesRepository

    fun moderation(): ModerationEngine

    fun interactions(): PostInteractionRepository
}
