package blue.catbird.petrel

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.petrel.jetstream.JetstreamClient
import blue.catbird.petrel.jetstream.JetstreamConfig
import blue.catbird.petrel.jetstream.JetstreamFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Live smoke: Petrel's Jetstream client (in-SDK RFC 6455 socket over the platform TLS stack + vetted DNS) on Android against the public default endpoint. */
@RunWith(AndroidJUnit4::class)
class PetrelJetstreamDeviceTest {
    @Test
    fun receivesPostEventsFromDefaultEndpoint(): Unit = runBlocking {
        val client = JetstreamClient(JetstreamConfig(filter = JetstreamFilter(wantedCollections = listOf("app.bsky.feed.post"))))
        val subscription = client.subscribe()
        val states = launch(Dispatchers.Default) {
            subscription.connectionState.collect { Log.i("PetrelJetstreamDeviceTest", "connectionState=$it") }
        }
        val events = try {
            withTimeout(60_000) { subscription.events.take(5).toList() }
        } finally {
            Log.i("PetrelJetstreamDeviceTest", "final connectionState=${subscription.connectionState.value}")
            states.cancel()
        }
        assertEquals(5, events.size)
        Log.i("PetrelJetstreamDeviceTest", "received ${events.size}: ${events.first()}")
    }
}
