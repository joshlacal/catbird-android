package blue.catbird.fixture

import android.content.Context
import blue.catbird.mls.DeviceRecordHttpTransport
import io.ktor.client.HttpClient
import okhttp3.OkHttpClient

/** Release has no fixture configuration parser or custom trust implementation. */
object RequestFixtureTransport {
    fun onApplicationCreate(context: Context) {}
    fun origin(context: Context, fallback: String): String = fallback
    fun okHttpClient(context: Context): OkHttpClient? = null
    fun httpClient(context: Context): HttpClient? = null
    fun deviceRecords(context: Context, fallback: DeviceRecordHttpTransport): DeviceRecordHttpTransport = fallback
}
