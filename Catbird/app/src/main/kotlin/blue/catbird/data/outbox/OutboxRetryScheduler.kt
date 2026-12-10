package blue.catbird.data.outbox

import android.content.Context
import androidx.work.WorkManager
import blue.catbird.workers.OutboxDrainWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Wakes the outbox drain after a delay, surviving backgrounding and process death. */
fun interface OutboxRetryScheduler {
    fun scheduleDrain(delayMs: Long)

    companion object {
        val None = OutboxRetryScheduler { }
    }
}

@Singleton
class WorkManagerOutboxRetryScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : OutboxRetryScheduler {
        override fun scheduleDrain(delayMs: Long) {
            OutboxDrainWorker.enqueue(WorkManager.getInstance(context), delayMs)
        }
    }
