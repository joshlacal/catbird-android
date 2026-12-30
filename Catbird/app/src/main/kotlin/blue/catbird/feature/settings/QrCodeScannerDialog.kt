package blue.catbird.feature.settings

import android.Manifest
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import blue.catbird.R
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Material 3 Expressive QR code scanner dialog for device pairing and QR-assisted login.
 *
 * Supports:
 * 1. Live CameraX + ML Kit QR scanning (when camera permission is granted)
 * 2. Gallery photo QR decoding via ZXing (when no camera or screenshot used)
 * 3. Direct URI / JSON paste fallback (when camera is unavailable)
 */
@Composable
fun QrCodeScannerDialog(
    title: String = "Scan New Device QR Code",
    subtitle: String = "Point your camera at the QR code shown on your new device, or paste the pairing link.",
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var manualInput by rememberSaveable { mutableStateOf("") }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasCameraPermission = granted
            if (!granted) {
                cameraError = "Camera permission not granted. You can scan from a photo or paste the link below."
            }
        }

    val photoPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch {
                    val decoded = withContext(Dispatchers.IO) { decodeQrFromPhoto(context.contentResolver, uri) }
                    if (!decoded.isNullOrBlank()) {
                        onScanned(decoded)
                    } else {
                        cameraError = "No QR code found in the selected image."
                    }
                }
            }
        }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.safeDrawingPadding(),
            contentAlignment = Alignment.Center,
        ) {
            val fontScale = LocalDensity.current.fontScale
            val compactVertical = maxHeight < 420.dp || (maxHeight < 520.dp && fontScale > 1.3f)
            val minPinnedFooterHeight = if (fontScale > 1.3f) 220.dp else 180.dp
            val unpinFooterForHeight = maxHeight < minPinnedFooterHeight
            val inlineFooterWithInput = unpinFooterForHeight && maxWidth >= 460.dp
            val cameraPreviewHeight = (maxHeight * 0.25f).coerceIn(120.dp, 240.dp)

            QrScannerDialogContent(
                title = title,
                subtitle = subtitle,
                hasCameraPermission = hasCameraPermission,
                cameraError = cameraError,
                manualInput = manualInput,
                compactVertical = compactVertical,
                unpinFooterForHeight = unpinFooterForHeight,
                inlineFooterWithInput = inlineFooterWithInput,
                cameraPreviewHeight = cameraPreviewHeight,
                onManualInputChange = { manualInput = it },
                onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onCameraFailure = { msg -> cameraError = msg },
                onPickPhoto = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                onScanned = onScanned,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun QrScannerDialogContent(
    title: String,
    subtitle: String,
    hasCameraPermission: Boolean,
    cameraError: String?,
    manualInput: String,
    compactVertical: Boolean,
    unpinFooterForHeight: Boolean,
    inlineFooterWithInput: Boolean,
    cameraPreviewHeight: Dp,
    onManualInputChange: (String) -> Unit,
    onRequestPermission: () -> Unit,
    onCameraFailure: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val outerVerticalPadding = if (unpinFooterForHeight) 4.dp else 8.dp
    val contentTopPadding =
        when {
            unpinFooterForHeight -> 4.dp
            compactVertical -> 8.dp
            else -> 12.dp
        }
    val contentBottomPadding =
        when {
            unpinFooterForHeight -> 4.dp
            compactVertical -> 8.dp
            else -> 16.dp
        }

    Surface(
        modifier =
            Modifier
                .padding(horizontal = 12.dp, vertical = outerVerticalPadding)
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .testTag("qr_scanner_dialog"),
        shape = RoundedCornerShape(if (unpinFooterForHeight) 20.dp else 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = if (compactVertical) 16.dp else 20.dp)
                        .padding(top = contentTopPadding, bottom = contentBottomPadding),
                verticalArrangement = Arrangement.spacedBy(if (compactVertical) 8.dp else 12.dp),
            ) {
                QrScannerDialogHeader(title = title, compact = compactVertical, onDismiss = onDismiss)

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (hasCameraPermission) {
                    CameraQrPreviewBox(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(cameraPreviewHeight)
                                .heightIn(min = 120.dp, max = 240.dp)
                                .clip(RoundedCornerShape(20.dp)),
                        onQrDetected = onScanned,
                        onCameraFailure = onCameraFailure,
                    )
                } else {
                    QrScannerPermissionCard(onRequestPermission = onRequestPermission)
                }

                cameraError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                OutlinedButton(
                    onClick = onPickPhoto,
                    shape = CircleShape,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("qr_scanner_pick_photo_button"),
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_detail_scan_qr_from_photo))
                }

                QrScannerManualInputSection(
                    manualInput = manualInput,
                    inlineFooterWithInput = inlineFooterWithInput,
                    unpinFooterForHeight = unpinFooterForHeight,
                    onManualInputChange = onManualInputChange,
                    onSubmit = { onScanned(manualInput.trim()) },
                    onDismiss = onDismiss,
                )
            }

            if (!unpinFooterForHeight) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                QrScannerDialogFooter(
                    continueEnabled = manualInput.isNotBlank(),
                    compact = compactVertical,
                    onDismiss = onDismiss,
                    onContinue = { onScanned(manualInput.trim()) },
                )
            }
        }
    }
}

@Composable
private fun QrScannerManualInputSection(
    manualInput: String,
    inlineFooterWithInput: Boolean,
    unpinFooterForHeight: Boolean,
    onManualInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (inlineFooterWithInput) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QrScannerManualInputField(
                manualInput = manualInput,
                onManualInputChange = onManualInputChange,
                onSubmit = onSubmit,
                modifier = Modifier.weight(1f),
            )
            QrScannerDialogActionButtons(
                continueEnabled = manualInput.isNotBlank(),
                compact = true,
                onDismiss = onDismiss,
                onContinue = onSubmit,
            )
        }
    } else {
        QrScannerManualInputField(
            manualInput = manualInput,
            onManualInputChange = onManualInputChange,
            onSubmit = onSubmit,
            modifier = Modifier.fillMaxWidth(),
        )
        if (unpinFooterForHeight) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            QrScannerDialogFooter(
                continueEnabled = manualInput.isNotBlank(),
                compact = true,
                onDismiss = onDismiss,
                onContinue = onSubmit,
            )
        }
    }
}

@Composable
private fun QrScannerDialogHeader(
    title: String,
    compact: Boolean,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = Icons.Default.QrCodeScanner,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = title,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.settings_detail_close_scanner),
            )
        }
    }
}

@Composable
private fun QrScannerPermissionCard(onRequestPermission: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.settings_detail_allow_camera_access_to_scan_a),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onRequestPermission,
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.settings_detail_enable_camera))
            }
        }
    }
}

@Composable
private fun QrScannerManualInputField(
    manualInput: String,
    onManualInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = manualInput,
        onValueChange = onManualInputChange,
        label = { Text(stringResource(R.string.settings_detail_or_paste_pairing_link)) },
        placeholder = { Text(stringResource(R.string.settings_detail_pairing_link_placeholder)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions =
            KeyboardActions(
                onDone = {
                    if (manualInput.isNotBlank()) {
                        onSubmit()
                    }
                },
            ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.testTag("qr_scanner_manual_input"),
    )
}

@Composable
private fun QrScannerDialogFooter(
    continueEnabled: Boolean,
    compact: Boolean,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 16.dp else 20.dp, vertical = if (compact) 6.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QrScannerDialogActionButtons(
            continueEnabled = continueEnabled,
            compact = compact,
            onDismiss = onDismiss,
            onContinue = onContinue,
        )
    }
}

@Composable
private fun QrScannerDialogActionButtons(
    continueEnabled: Boolean,
    compact: Boolean,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    val buttonContentPadding =
        if (compact) {
            PaddingValues(horizontal = 12.dp, vertical = 4.dp)
        } else {
            PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        }
    TextButton(
        onClick = onDismiss,
        shape = CircleShape,
        contentPadding = buttonContentPadding,
        modifier =
            Modifier
                .heightIn(min = 48.dp)
                .testTag("qr_scanner_cancel_button"),
    ) {
        Text(
            text = stringResource(R.string.common_cancel),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Button(
        onClick = onContinue,
        enabled = continueEnabled,
        shape = CircleShape,
        contentPadding = buttonContentPadding,
        modifier =
            Modifier
                .heightIn(min = 48.dp)
                .testTag("qr_scanner_submit_manual_button"),
    ) {
        Text(
            text = stringResource(R.string.onboarding_continue),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun CameraQrPreviewBox(
    modifier: Modifier,
    onQrDetected: (String) -> Unit,
    onCameraFailure: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val delivered = remember { AtomicBoolean(false) }
    val scanner =
        remember {
            val options =
                BarcodeScannerOptions
                    .Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build()
            BarcodeScanning.getClient(options)
        }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { scanner.close() }
            runCatching { analysisExecutor.shutdown() }
        }
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView =
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener(
                    {
                        runCatching {
                            val cameraProvider = cameraProviderFuture.get()
                            val preview =
                                Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                            val analysis =
                                ImageAnalysis
                                    .Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                            analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                val mediaImage = imageProxy.image
                                if (mediaImage == null || delivered.get()) {
                                    imageProxy.close()
                                    return@setAnalyzer
                                }
                                val inputImage =
                                    InputImage.fromMediaImage(
                                        mediaImage,
                                        imageProxy.imageInfo.rotationDegrees,
                                    )
                                scanner
                                    .process(inputImage)
                                    .addOnSuccessListener { barcodes ->
                                        val value =
                                            barcodes
                                                .firstOrNull { !it.rawValue.isNullOrBlank() }
                                                ?.rawValue
                                                ?.trim()
                                        if (!value.isNullOrEmpty() && delivered.compareAndSet(false, true)) {
                                            ContextCompat.getMainExecutor(ctx).execute {
                                                onQrDetected(value)
                                            }
                                        }
                                    }.addOnCompleteListener {
                                        imageProxy.close()
                                    }
                            }
                            cameraProvider.unbindAll()
                            cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis,
                            )
                        }.onFailure { e ->
                            if (e is Error) throw e
                            Timber.w("CameraX QR scanner unavailable: %s", e.javaClass.simpleName)
                            onCameraFailure("Camera unavailable on this device. Scan from a photo or paste the link below.")
                        }
                    },
                    ContextCompat.getMainExecutor(context),
                )
                previewView
            },
        )
    }
}

internal fun decodeQrFromBitmap(bitmap: Bitmap): String? {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))
    val hints =
        mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
        )
    return try {
        MultiFormatReader()
            .decode(image, hints)
            .text
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    } catch (_: ReaderException) {
        null
    }
}

internal fun decodeQrFromPhoto(
    resolver: ContentResolver,
    uri: Uri,
): String? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 2048) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }?.let { bitmap ->
        try {
            decodeQrFromBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}
