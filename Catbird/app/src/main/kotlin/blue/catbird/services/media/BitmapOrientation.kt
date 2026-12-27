package blue.catbird.services.media

import android.graphics.Bitmap
import java.io.InputStream

/** Apply EXIF orientation before display or re-encoding; consumes the stream and the original bitmap. */
internal fun Bitmap.orientFrom(stream: InputStream?): Bitmap = ImageOrientationNormalizer.normalize(this, stream)
