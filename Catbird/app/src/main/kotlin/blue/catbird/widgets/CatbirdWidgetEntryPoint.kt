package blue.catbird.widgets

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.AppDatabase
import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface CatbirdWidgetEntryPoint {
    fun accountManager(): AccountManager

    fun appDatabase(): AppDatabase

    fun unreadNotificationsManager(): UnreadNotificationsManager

    fun notificationRepository(): NotificationRepository
}
