package blue.catbird

import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import java.io.File
import java.util.zip.ZipFile

/** Only the instrumentation APK carries this library. Use shippingNative=true to test the app JNI directly. */
class ProtocolFixtureTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle) {
        if (arguments.getString("shippingNative") != "true") {
            val library = File(targetContext.codeCacheDir, "libcatbird_android_fixture.so")
            ZipFile(context.applicationInfo.sourceDir).use { apk ->
                val entry = checkNotNull(apk.getEntry("lib/arm64-v8a/libcatbird_android_fixture.so"))
                val staged = File.createTempFile("catbird-fixture-", ".so", targetContext.codeCacheDir)
                apk.getInputStream(entry).use { input -> staged.outputStream().use { input.copyTo(it) } }
                check(staged.setReadOnly())
                check(staged.renameTo(library))
            }
            System.setProperty("uniffi.component.catbird_mls.libraryOverride", library.absolutePath)
            System.setProperty("uniffi.component.catbird_android_fixture.libraryOverride", library.absolutePath)
        }
        super.onCreate(arguments)
    }
}
