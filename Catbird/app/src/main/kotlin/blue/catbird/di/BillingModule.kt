package blue.catbird.di

import android.content.Context
import blue.catbird.data.lifecycle.AppForegroundState
import blue.catbird.services.billing.PlayBillingSupportTipClient
import blue.catbird.services.billing.SupportTipClient
import blue.catbird.services.billing.SupportTipStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object BillingModule {
    @Provides
    @Singleton
    fun provideSupportTipClient(
        @ApplicationContext context: Context,
        @MainDispatcher mainDispatcher: CoroutineDispatcher,
    ): SupportTipClient = PlayBillingSupportTipClient(context, mainDispatcher)

    @Provides
    @Singleton
    fun provideSupportTipStore(
        client: SupportTipClient,
        appForegroundState: AppForegroundState,
        @ApplicationScope applicationScope: CoroutineScope,
    ): SupportTipStore = SupportTipStore(client, appForegroundState, applicationScope)
}
