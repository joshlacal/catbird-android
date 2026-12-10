package blue.catbird.di

import blue.catbird.data.lifecycle.AppForegroundState
import blue.catbird.data.lifecycle.ProcessAppForegroundState
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class LifecycleModule {
    @Binds
    abstract fun bindAppForegroundState(impl: ProcessAppForegroundState): AppForegroundState
}
