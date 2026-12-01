package blue.catbird.petrel

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.petrel.jetstream.JetstreamClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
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

/** Live smoke: Petrel's Jetstream client (Ktor OkHttp-engine TLS (injected websocketClient)) on Android against the public default endpoint. */
@RunWith(AndroidJUnit4::class)
class PetrelJetstreamOkHttpDeviceTest {
    @Test
    fun receivesPostEventsFromDefaultEndpoint(): Unit = runBlocking {
        val client = JetstreamClient(
            JetstreamConfig(filter = JetstreamFilter(wantedCollections = listOf("app.bsky.feed.post"))),
            websocketClient = HttpClient(OkHttp) { install(WebSockets) },
        )
        val subscription = client.subscribe()
        val states = launch(Dispatchers.Default) {
            subscription.connectionState.collect { Log.i("PetrelJetstreamOkHttp", "connectionState=$it") }
        }
        val events = try {
            withTimeout(60_000) { subscription.events.take(5).toList() }
        } finally {
            Log.i("PetrelJetstreamOkHttp", "final connectionState=${subscription.connectionState.value}")
            states.cancel()
        }
        assertEquals(5, events.size)
        Log.i("PetrelJetstreamOkHttp", "received ${events.size}: ${events.first()}")
    }
}
