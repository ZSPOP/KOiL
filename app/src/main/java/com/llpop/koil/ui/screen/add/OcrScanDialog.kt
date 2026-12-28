package com.llpop.koil.ui.screen.add

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.Surface
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.llpop.koil.R
import com.llpop.koil.data.ocr.OcrBackfillDraft
import com.llpop.koil.data.ocr.OcrReceiptDateKind
import com.llpop.koil.data.ocr.OcrDocumentClassifier
import com.llpop.koil.data.ocr.OdometerCandidate
import com.llpop.koil.data.ocr.OdometerParser
import com.llpop.koil.data.ocr.classifyReceiptDate
import com.llpop.koil.data.ocr.ReceiptAmountCandidate
import com.llpop.koil.data.ocr.ReceiptAmountKind
import com.llpop.koil.data.ocr.ReceiptParser
import com.llpop.koil.ui.component.AdaptiveTopAppBar
import com.llpop.koil.ui.component.BackNavigationIcon
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.LocalAppLocale
import com.llpop.koil.ui.component.LocalOnGlassSurface
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.component.appPageHorizontalInsets
import com.llpop.koil.ui.component.appStringResource
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.screen.EditField
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils
import top.yukonga.miuix.kmp.basic.Checkbox

private const val OCR_TAG = "KOiL-OCR"

/** Long edge cap for bitmaps kept for display and OCR, both from the camera and from the album. */
private const val OCR_MAX_IMAGE_DIMENSION = 2048

private const val PREVIEW_LAYOUT_TIMEOUT_MS = 1500L

private val OcrWideBreakpoint = 600.dp
private val OcrCompactHeightBreakpoint = 520.dp
private val OcrWideContentMaxWidth = 560.dp
private const val OcrGuideAspectRatio = 2.35f

/**
 * Gap between the capture controls and the screen edge: the bottom gap of the portrait bar, reused
 * as the trailing gap of the landscape column so both orientations keep the same visual margin.
 */
private val OcrCaptureEdgeInset = 34.dp

/** Width of the landscape control column: the shutter itself, plus a hair of breathing room. */
private val OcrSideControlColumnWidth = 82.dp

/** Half of the back icon glyph, used to line the torch up with the icon's top edge. */
private val OcrBackIconRadius = 14.dp

/** Share of the available height the landscape guide frame may take, leaving the mode pill room. */
private const val OcrCompactGuideHeightFraction = 0.82f

/** Vertical shift of the landscape frame + pill group; negative nudges the group up. */
private val OcrCompactGuideOffsetY = (-4).dp

/** Breathing room between the landscape guide frame and the mode pill under it. */
private val OcrCompactPillGap = 24.dp

/** Height of the landscape mode pill: 4dp shell padding + 7dp segment padding + 13sp text, both sides. */
private val OcrCompactPillHeight = 40.dp

/**
 * Outside-frame scrim. The capture covers the whole preview, so the dimming is only a backdrop that
 * makes the white frame readable on bright scenes — 20% keeps it from implying "only inside counts".
 */
private val OcrGuideScrimColor = Color(0x33000000)

internal fun prewarmOcrCameraProvider(context: Context) {
    runCatching { ProcessCameraProvider.getInstance(context) }
        .onFailure { Log.w(OCR_TAG, "Camera provider prewarm failed", it) }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private enum class OcrMode { RECEIPT, ODOMETER }

private enum class OcrBusySource { CAMERA, ALBUM }

private const val ALBUM_BUSY_INDICATOR_DELAY_MS = 250L

private enum class OcrErrorKind {
    NO_RESULT,
    MODE_MISMATCH,
    IMAGE_UNREADABLE,
    RECOGNITION_FAILED,
    CAMERA_UNAVAILABLE,
}

private sealed interface OcrPhase {
    data object Camera : OcrPhase
    data class Error(
        val kind: OcrErrorKind,
        val message: String,
        val suggestedMode: OcrMode? = null,
    ) : OcrPhase
    data class DateMismatch(
        val date: String,
        val future: Boolean,
        val receipt: ReceiptConfirm?,
    ) : OcrPhase
    data class ReceiptConfirm(
        val volume: String,
        val amount: String,
        val grade: String?,
        val amountCandidates: List<ReceiptAmountCandidate>,
        val selectedAmount: ReceiptAmountCandidate?,
        val fillGrade: Boolean,
    ) : OcrPhase
    data class OdometerConfirm(
        val mileage: String,
        val candidates: List<OdometerCandidate>,
        val selected: OdometerCandidate?,
    ) : OcrPhase
}

@Composable
fun OcrScanDialog(
    today: String,
    previousMileage: Double?,
    onDismiss: () -> Unit,
    onApplyResult: (volume: String, amount: String, grade: String?, mileage: String) -> Unit,
    onRequestBackfill: (OcrBackfillDraft) -> Unit,
) {
    val context = LocalContext.current
    val appLocale = LocalAppLocale.current
    val stringContext = remember(context, appLocale) {
        if (appLocale == null) {
            context
        } else {
            context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(appLocale) },
            )
        }
    }
    val scope = rememberCoroutineScope()
    val engine = remember { ChineseOcrEngine() }
    val hapticFeedback = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var mode by remember { mutableStateOf(OcrMode.RECEIPT) }
    var phase by remember { mutableStateOf<OcrPhase>(OcrPhase.Camera) }
    var receiptDraft by remember { mutableStateOf<OcrPhase.ReceiptConfirm?>(null) }
    var mileageDraft by remember { mutableStateOf<OcrPhase.OdometerConfirm?>(null) }
    var backfillDate by remember { mutableStateOf<String?>(null) }
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraPermissionDeniedPermanently by remember { mutableStateOf(false) }
    var busySource by remember { mutableStateOf<OcrBusySource?>(null) }
    val capturing = busySource != null
    var showAlbumBusy by remember { mutableStateOf(false) }
    var captureAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cameraStreaming by remember { mutableStateOf(false) }
    var awaitCameraStream by remember { mutableStateOf(false) }
    var cameraControl by remember { mutableStateOf<CameraControl?>(null) }
    var torchAvailable by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    val capturedImageBackdrop = rememberLayerBackdrop()

    LaunchedEffect(phase) {
        if (phase !is OcrPhase.Camera) {
            torchOn = false
            awaitCameraStream = false
        }
    }

    LaunchedEffect(busySource) {
        showAlbumBusy = false
        if (busySource == OcrBusySource.ALBUM) {
            delay(ALBUM_BUSY_INDICATOR_DELAY_MS)
            if (busySource == OcrBusySource.ALBUM) {
                showAlbumBusy = true
            }
        }
    }

    LaunchedEffect(torchOn, cameraControl) {
        val control = cameraControl ?: return@LaunchedEffect
        control.enableTorch(torchOn)
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraControl?.enableTorch(false)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraGranted = granted
        cameraPermissionDeniedPermanently = !granted &&
            context.findActivity()
                ?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
    }

    LaunchedEffect(Unit) {
        if (!cameraGranted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                cameraGranted = granted
                if (granted) cameraPermissionDeniedPermanently = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    suspend fun recognizeBitmap(bitmap: Bitmap, rotationDegrees: Int = 0) {
        previewBitmap = bitmap
        val result = try {
            withContext(Dispatchers.Default) {
                processBitmap(
                    engine = engine,
                    bitmap = bitmap,
                    rotationDegrees = rotationDegrees,
                    mode = mode,
                    today = today,
                    previousMileage = previousMileage,
                    stringContext = stringContext,
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Log.w(OCR_TAG, "OCR recognition failed", error)
            OcrPhase.Error(
                OcrErrorKind.RECOGNITION_FAILED,
                stringContext.getString(R.string.koil_ocr_recognition_error),
            )
        }
        phase = result
        when (result) {
            is OcrPhase.ReceiptConfirm -> {
                receiptDraft = result
                backfillDate = null
            }
            is OcrPhase.DateMismatch -> {
                result.receipt?.let { receiptDraft = it }
                backfillDate = result.date
            }
            is OcrPhase.OdometerConfirm -> mileageDraft = result
            else -> Unit
        }
        busySource = null
    }

    fun decodeError(error: Throwable?): OcrPhase.Error {
        Log.w(OCR_TAG, "OCR image decode failed", error)
        busySource = null
        return OcrPhase.Error(
            OcrErrorKind.IMAGE_UNREADABLE,
            stringContext.getString(R.string.koil_ocr_image_error),
        )
    }

    fun cameraError(error: Throwable?): OcrPhase.Error {
        Log.w(OCR_TAG, "Camera unavailable", error)
        busySource = null
        return OcrPhase.Error(
            OcrErrorKind.CAMERA_UNAVAILABLE,
            stringContext.getString(R.string.koil_ocr_camera_error),
        )
    }

    fun openCameraSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busySource = OcrBusySource.ALBUM
                previewBitmap = null
                val bitmap = try {
                    withContext(Dispatchers.IO) { decodeOcrUri(context, uri) }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    phase = decodeError(error)
                    null
                }
                if (bitmap != null) recognizeBitmap(bitmap)
            }
        }
    }

    fun restartCamera(retainLastFrame: Boolean = false) {
        busySource = null
        cameraStreaming = false
        if (!retainLastFrame) {
            previewBitmap = null
        }
        awaitCameraStream = retainLastFrame && previewBitmap != null
        phase = OcrPhase.Camera
    }

    fun dismissResultToCamera() {
        if (busySource != null || phase is OcrPhase.Camera) return
        restartCamera(retainLastFrame = previewBitmap != null)
    }

    fun continueCapture(targetMode: OcrMode) {
        mode = targetMode
        previewBitmap = null
        restartCamera()
    }

    fun switchModeForCurrentImage(targetMode: OcrMode) {
        if (busySource != null) return
        val bitmap = previewBitmap
        mode = targetMode
        if (bitmap == null) {
            continueCapture(targetMode)
            return
        }
        restartCamera(retainLastFrame = true)
        busySource = OcrBusySource.CAMERA
        scope.launch {
            recognizeBitmap(bitmap)
        }
    }

    fun finishSession(
        receipt: OcrPhase.ReceiptConfirm?,
        mileage: OcrPhase.OdometerConfirm?,
    ) {
        val grade = receipt?.grade?.takeIf { receipt.fillGrade }
        val volume = receipt?.volume?.trim().orEmpty()
        val amount = receipt?.amount?.trim().orEmpty()
        val mileageValue = mileage?.mileage?.trim().orEmpty()
        val historicalDate = backfillDate

        if (historicalDate != null) {
            onRequestBackfill(
                OcrBackfillDraft(
                    date = historicalDate,
                    volume = volume,
                    amount = amount,
                    grade = grade,
                    mileage = mileageValue,
                )
            )
            onDismiss()
            return
        }

        val hasReceiptValue = receipt != null && (
            volume.isNotBlank() || amount.isNotBlank() || grade != null
        )
        if (!hasReceiptValue && mileageValue.isBlank()) return

        onApplyResult(volume, amount, grade, mileageValue)
        onDismiss()
    }

    BackHandler {
        if (phase is OcrPhase.Camera) onDismiss() else dismissResultToCamera()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Black,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = {},
        popupHost = { MiuixPopupUtils.MiuixPopupHost() },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            val wideCameraLayout = maxWidth >= OcrWideBreakpoint
            val compactHeightLayout = maxHeight < OcrCompactHeightBreakpoint
            val launchAlbum = {
                albumLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
            val isCameraPhase = phase is OcrPhase.Camera
            var guideFrameInRoot by remember { mutableStateOf(Rect.Zero) }

            if (isCameraPhase && cameraGranted) {
                CameraPreview(
                    onReady = { action -> captureAction = action },
                    onCameraReady = { camera, hasTorch ->
                        cameraControl = camera.cameraControl
                        torchAvailable = hasTorch
                    },
                    onTorchStateChanged = { enabled -> torchOn = enabled },
                    onStreamStateChanged = { streaming ->
                        cameraStreaming = streaming
                        if (streaming) {
                            awaitCameraStream = false
                        }
                    },
                    onCaptured = { bitmap ->
                        scope.launch {
                            recognizeBitmap(bitmap)
                        }
                    },
                    onImageError = { error ->
                        phase = decodeError(error)
                    },
                    onCameraError = { error ->
                        phase = cameraError(error)
                    },
                )
            } else if (!isCameraPhase) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(capturedImageBackdrop),
                ) {
                    previewBitmap?.let { bitmap ->
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x9908080C)),
                        )
                    }
                }
            }

            if (isCameraPhase && awaitCameraStream && !cameraStreaming) {
                previewBitmap?.let { bitmap ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            if (isCameraPhase && cameraGranted) {
                var scrimOrigin by remember { mutableStateOf(Offset.Zero) }
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { scrimOrigin = it.positionInRoot() },
                ) {
                    val frame = guideFrameInRoot
                    if (frame.width > 0f && frame.height > 0f) {
                        val localFrame = frame.translate(-scrimOrigin.x, -scrimOrigin.y)
                        val maskPath = Path().apply {
                            fillType = PathFillType.EvenOdd
                            addRect(Rect(0f, 0f, size.width, size.height))
                            addRect(localFrame)
                        }
                        drawPath(path = maskPath, color = OcrGuideScrimColor)
                    }
                }
            }

            if (isCameraPhase) {
                val sideControlsLayout = compactHeightLayout && cameraGranted
                val navigationInsets = WindowInsets.navigationBars.asPaddingValues()
                val navigationBarThickness = if (sideControlsLayout) {
                    // Landscape puts the gesture bar along the bottom edge, but the trailing margin has
                    // to read exactly like the portrait bottom margin, so take whichever inset is larger.
                    maxOf(
                        navigationInsets.calculateBottomPadding(),
                        navigationInsets.calculateEndPadding(LocalLayoutDirection.current),
                    )
                } else {
                    0.dp
                }
                val sideEdgeInset = OcrCaptureEdgeInset + navigationBarThickness
                var backIconBounds by remember { mutableStateOf<Rect?>(null) }
                val density = LocalDensity.current
                // Torch sits on the same line as the back icon: its top edge follows the icon's top.
                val torchTopInset = backIconBounds?.let { bounds ->
                    with(density) {
                        (bounds.center.y - OcrBackIconRadius.toPx()).coerceAtLeast(0f).toDp()
                    }
                } ?: OcrCaptureEdgeInset
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (sideControlsLayout) {
                                    Modifier.padding(
                                        end = OcrSideControlColumnWidth + sideEdgeInset,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        OcrTopBar(
                            onClose = onDismiss,
                            onBackIconBounds = { bounds ->
                                if (sideControlsLayout && bounds != backIconBounds) {
                                    backIconBounds = bounds
                                }
                            },
                        )

                        if (sideControlsLayout) {
                            // Landscape keeps the portrait order (hint above the frame, mode pill
                            // below it) and only reserves room for the control column on the end edge.
                            CameraGuide(
                                mode = mode,
                                modifier = Modifier.weight(1f),
                                wideContent = wideCameraLayout,
                                compactHeight = true,
                                highlighted = capturing,
                                onFrameBounds = { guideFrameInRoot = it },
                                compactFooter = {
                                    OcrModeSwitch(
                                        mode = mode,
                                        onModeChange = { selectedMode ->
                                            if (!capturing && selectedMode != mode) {
                                                mode = selectedMode
                                                restartCamera()
                                            }
                                        },
                                        enabled = !capturing,
                                        compactHeight = true,
                                    )
                                },
                                // The control column is mirrored around the shutter, so the album
                                // button's bottom edge sits exactly torchTopInset above the content
                                // bottom - the same value, reused as the pill's bottom margin.
                                compactPillBottomInset = torchTopInset,
                            )
                        } else {
                            if (cameraGranted) {
                                CameraGuide(
                                    mode = mode,
                                    modifier = Modifier.weight(1f),
                                    wideContent = wideCameraLayout,
                                    compactHeight = compactHeightLayout,
                                    highlighted = capturing,
                                    onFrameBounds = { guideFrameInRoot = it },
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }

                        if (!sideControlsLayout) {
                            CameraControls(
                                mode = mode,
                                wideContent = wideCameraLayout,
                                compactHeight = compactHeightLayout,
                                onModeChange = { selectedMode ->
                                    if (!capturing && selectedMode != mode) {
                                        mode = selectedMode
                                        restartCamera()
                                    }
                                },
                                cameraGranted = cameraGranted,
                                cameraPermissionDeniedPermanently = cameraPermissionDeniedPermanently,
                                capturing = capturing,
                                cameraBusy = busySource == OcrBusySource.CAMERA,
                                albumBusy = showAlbumBusy,
                                torchAvailable = torchAvailable,
                                torchOn = torchOn,
                                onRequestPermission = {
                                    if (cameraPermissionDeniedPermanently) {
                                        openCameraSettings()
                                    } else {
                                        permissionLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                onAlbum = {
                                    if (!capturing) {
                                        torchOn = false
                                        launchAlbum()
                                    }
                                },
                                onToggleTorch = { if (!capturing) torchOn = !torchOn },
                                onCapture = {
                                    if (!capturing && captureAction != null) {
                                        busySource = OcrBusySource.CAMERA
                                        torchOn = false
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.LongPress,
                                        )
                                        captureAction?.invoke()
                                    }
                                },
                            )
                        }
                    }

                    if (sideControlsLayout) {
                        CameraSideControls(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight(),
                            cameraGranted = cameraGranted,
                            capturing = capturing,
                            cameraBusy = busySource == OcrBusySource.CAMERA,
                            albumBusy = showAlbumBusy,
                            torchAvailable = torchAvailable,
                            torchOn = torchOn,
                            edgeInset = sideEdgeInset,
                            torchTopInset = torchTopInset,
                            onAlbum = {
                                if (!capturing) {
                                    torchOn = false
                                    launchAlbum()
                                }
                            },
                            onToggleTorch = { if (!capturing) torchOn = !torchOn },
                            onCapture = {
                                if (!capturing && captureAction != null) {
                                    busySource = OcrBusySource.CAMERA
                                    torchOn = false
                                    hapticFeedback.performHapticFeedback(
                                        HapticFeedbackType.LongPress,
                                    )
                                    captureAction?.invoke()
                                }
                            },
                        )
                    }
                }

            }

            CompositionLocalProvider(LocalPageBackdrop provides capturedImageBackdrop) {
                when (val current = phase) {
                OcrPhase.Camera -> Unit

                is OcrPhase.Error -> ErrorPanel(
                    phase = current,
                    mode = mode,
                    onAlbum = launchAlbum,
                    onRetry = { restartCamera(retainLastFrame = true) },
                    onSwitchMode = ::switchModeForCurrentImage,
                    onDismiss = ::dismissResultToCamera,
                )

                is OcrPhase.DateMismatch -> DateMismatchPanel(
                    date = current.date,
                    future = current.future,
                    onRetake = { restartCamera(retainLastFrame = true) },
                    onContinue = {
                        val receipt = current.receipt
                        if (receipt != null) {
                            receiptDraft = receipt
                            phase = receipt
                        } else {
                            finishSession(null, mileageDraft)
                        }
                    },
                )

                is OcrPhase.ReceiptConfirm -> ReceiptPanel(
                    phase = current,
                    dateNotice = backfillDate?.let {
                        appStringResource(R.string.koil_ocr_backfill_notice, it)
                    },
                    sessionSummary = mileageDraft?.let {
                        appStringResource(R.string.koil_ocr_session_mileage_ready, it.mileage)
                    },
                    primaryText = appStringResource(
                        if (mileageDraft == null) {
                            R.string.koil_ocr_continue_mileage
                        } else {
                            R.string.koil_ocr_fill_all
                        }
                    ),
                    secondaryText = appStringResource(
                        if (mileageDraft == null) {
                            R.string.koil_ocr_skip_mileage
                        } else {
                            R.string.koil_ocr_edit_mileage
                        }
                    ),
                    onPhaseChange = { updated ->
                        phase = updated
                        if (updated is OcrPhase.ReceiptConfirm) receiptDraft = updated
                    },
                    onDismissRequest = ::dismissResultToCamera,
                    onRetry = { restartCamera(retainLastFrame = true) },
                    onPrimary = {
                        val hasGrade = current.fillGrade && current.grade != null
                        if (current.volume.isBlank() && current.amount.isBlank() && !hasGrade) {
                            return@ReceiptPanel
                        }
                        receiptDraft = current
                        val storedMileage = mileageDraft
                        if (storedMileage == null) {
                            continueCapture(OcrMode.ODOMETER)
                        } else {
                            finishSession(current, storedMileage)
                        }
                    },
                    onSecondary = {
                        val storedMileage = mileageDraft
                        if (storedMileage == null) {
                            finishSession(current, null)
                        } else {
                            phase = storedMileage
                        }
                    },
                )

                is OcrPhase.OdometerConfirm -> OdometerPanel(
                    phase = current,
                    dateNotice = backfillDate?.let {
                        appStringResource(R.string.koil_ocr_backfill_notice, it)
                    },
                    sessionSummary = receiptDraft?.let {
                        appStringResource(R.string.koil_ocr_session_receipt_ready)
                    },
                    primaryText = appStringResource(
                        if (receiptDraft == null) {
                            R.string.koil_ocr_continue_receipt
                        } else {
                            R.string.koil_ocr_fill_all
                        }
                    ),
                    secondaryText = appStringResource(
                        if (receiptDraft == null) {
                            R.string.koil_ocr_skip_receipt
                        } else {
                            R.string.koil_ocr_edit_receipt
                        }
                    ),
                    onPhaseChange = { updated ->
                        phase = updated
                        if (updated is OcrPhase.OdometerConfirm) mileageDraft = updated
                    },
                    onDismissRequest = ::dismissResultToCamera,
                    onRetry = { restartCamera(retainLastFrame = true) },
                    onPrimary = {
                        if (current.mileage.isBlank()) return@OdometerPanel
                        mileageDraft = current
                        val storedReceipt = receiptDraft
                        if (storedReceipt == null) {
                            continueCapture(OcrMode.RECEIPT)
                        } else {
                            finishSession(storedReceipt, current)
                        }
                    },
                    onSecondary = {
                        val storedReceipt = receiptDraft
                        if (storedReceipt == null) {
                            finishSession(null, current)
                        } else {
                            phase = storedReceipt
                        }
                    },
                )
                }
            }
        }
    }
}

@Composable
private fun OcrTopBar(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onBackIconBounds: ((Rect) -> Unit)? = null,
) {
    AdaptiveTopAppBar(
        title = "",
        modifier = modifier,
        expandable = false,
        navigationIcon = {
            BackNavigationIcon(
                onClick = onClose,
                modifier = if (onBackIconBounds != null) {
                    Modifier.onGloballyPositioned { onBackIconBounds(it.boundsInRoot()) }
                } else {
                    Modifier
                },
            )
        },
    )
}

@Composable
private fun OcrModeSwitch(
    mode: OcrMode,
    onModeChange: (OcrMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compactHeight: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color(0x33000000))
            .border(1.dp, Color(0x24FFFFFF), CircleShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OcrModeSegment(
            text = appStringResource(R.string.koil_ocr_mode_receipt),
            selected = mode == OcrMode.RECEIPT,
            enabled = enabled,
            compactHeight = compactHeight,
            onClick = { onModeChange(OcrMode.RECEIPT) },
        )
        OcrModeSegment(
            text = appStringResource(R.string.koil_ocr_mode_odometer),
            selected = mode == OcrMode.ODOMETER,
            enabled = enabled,
            compactHeight = compactHeight,
            onClick = { onModeChange(OcrMode.ODOMETER) },
        )
    }
}

@Composable
private fun OcrModeSegment(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    compactHeight: Boolean = false,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = if (compactHeight) 16.dp else 22.dp,
                vertical = if (compactHeight) 7.dp else 9.dp,
            ),
    ) {
        Text(
            text = text,
            color = if (selected) Color(0xFF17171C) else Color(0xCCFFFFFF),
            fontSize = KOiLType.Body,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun CameraGuide(
    mode: OcrMode,
    modifier: Modifier = Modifier,
    wideContent: Boolean = false,
    compactHeight: Boolean = false,
    highlighted: Boolean = false,
    onFrameBounds: (Rect) -> Unit = {},
    compactFooter: (@Composable () -> Unit)? = null,
    /**
     * Distance from the bottom of this column to the bottom of the mode pill. When set, the pill is
     * anchored to that line instead of the group being vertically centred — landscape uses it to put
     * the pill's bottom on the album button's bottom edge.
     */
    compactPillBottomInset: Dp? = null,
) {
    val cornerColor = if (highlighted) MiuixTheme.colorScheme.primary else Color.White
    Column(
        modifier = modifier
            .then(
                if (wideContent && !compactHeight) {
                    Modifier.widthIn(max = OcrWideContentMaxWidth)
                } else {
                    Modifier
                },
            )
            .fillMaxWidth()
            .appPageHorizontalInsets()
            .padding(horizontal = if (compactHeight) 24.dp else 38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (compactHeight) {
            // Short screens (landscape): the hint, the frame, and the mode pill form one vertically
            // centred group, so the pill never looks glued to the bottom edge, and the hint keeps the
            // same wording as portrait instead of a shorter variant.
            val pillBottomInset = compactPillBottomInset
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = if (pillBottomInset != null) Alignment.BottomCenter else Alignment.Center,
            ) {
                val footerSpace = if (compactFooter != null) OcrCompactPillGap + OcrCompactPillHeight else 0.dp
                val usable = if (pillBottomInset != null) maxHeight - pillBottomInset else maxHeight
                // With the pill anchored, the frame claims everything between the top app bar and the
                // pill's reserved gap instead of a fixed share of the height.
                val frameRoom = if (pillBottomInset != null) {
                    usable - footerSpace
                } else {
                    (usable - footerSpace) * OcrCompactGuideHeightFraction
                }
                val frameHeight = minOf(
                    maxWidth / OcrGuideAspectRatio,
                    frameRoom,
                ).coerceAtLeast(1.dp)
                Column(
                    modifier = if (pillBottomInset != null) {
                        Modifier.padding(bottom = pillBottomInset)
                    } else {
                        Modifier.offset(y = OcrCompactGuideOffsetY)
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .width(frameHeight * OcrGuideAspectRatio)
                            .height(frameHeight)
                            .onGloballyPositioned { onFrameBounds(it.boundsInRoot()) },
                    ) {
                        GuideFrameOverlay(cornerColor)
                        GuideCaption(
                            title = appStringResource(
                                if (mode == OcrMode.RECEIPT) {
                                    R.string.koil_ocr_guide_receipt_title
                                } else {
                                    R.string.koil_ocr_guide_odometer_title
                                }
                            ),
                            hint = appStringResource(
                                if (mode == OcrMode.RECEIPT) {
                                    R.string.koil_ocr_guide_receipt_hint
                                } else {
                                    R.string.koil_ocr_guide_odometer_hint
                                }
                            ),
                            titleSize = KOiLType.Title,
                            hintSize = KOiLType.BodySmall,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 16.dp),
                        )
                    }
                    if (compactFooter != null) {
                        Spacer(Modifier.height(OcrCompactPillGap))
                        compactFooter()
                    }
                }
            }
        } else {
            Text(
                text = appStringResource(
                    if (mode == OcrMode.RECEIPT) {
                        R.string.koil_ocr_guide_receipt_title
                    } else {
                        R.string.koil_ocr_guide_odometer_title
                    }
                ),
                color = Color.White,
                fontSize = KOiLType.TitleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = appStringResource(
                    if (mode == OcrMode.RECEIPT) {
                        R.string.koil_ocr_guide_receipt_hint
                    } else {
                        R.string.koil_ocr_guide_odometer_hint
                    }
                ),
                color = Color(0xB3FFFFFF),
                fontSize = KOiLType.BodySmall,
            )
            Spacer(Modifier.height(28.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(286.dp)
                    .onGloballyPositioned { onFrameBounds(it.boundsInRoot()) },
            ) {
                GuideFrameOverlay(cornerColor)
            }
        }
    }
}

@Composable
private fun GuideCaption(
    title: String,
    hint: String,
    titleSize: TextUnit,
    hintSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val shadow = Shadow(color = Color(0x66000000), blurRadius = 14f)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            color = Color.White,
            style = TextStyle(
                fontSize = titleSize,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                shadow = shadow,
            ),
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = hint,
            color = Color(0xD9FFFFFF),
            style = TextStyle(
                fontSize = hintSize,
                textAlign = TextAlign.Center,
                shadow = shadow,
            ),
        )
    }
}

@Composable
private fun BoxScope.GuideFrameOverlay(cornerColor: Color) {
    GuideScanLine()
    GuideCorner(Alignment.TopStart, cornerColor, Modifier.align(Alignment.TopStart))
    GuideCorner(Alignment.TopEnd, cornerColor, Modifier.align(Alignment.TopEnd))
    GuideCorner(Alignment.BottomStart, cornerColor, Modifier.align(Alignment.BottomStart))
    GuideCorner(Alignment.BottomEnd, cornerColor, Modifier.align(Alignment.BottomEnd))
}

@Composable
private fun GuideScanLine() {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val travel = maxHeight - 3.dp
        val transition = rememberInfiniteTransition(label = "ocrScanLine")
        val progress by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "ocrScanLineProgress",
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .offset(y = travel * progress)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0x00FFFFFF),
                            Color(0xE6FFFFFF),
                            Color(0x00FFFFFF),
                        )
                    )
                ),
        )
    }
}

@Composable
private fun GuideCorner(
    alignment: Alignment,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.size(30.dp)) {
        Box(
            modifier = Modifier
                .align(alignment)
                .width(30.dp)
                .height(3.dp)
                .background(color, RoundedCornerShape(2.dp)),
        )
        Box(
            modifier = Modifier
                .align(alignment)
                .width(3.dp)
                .height(30.dp)
                .background(color, RoundedCornerShape(2.dp)),
        )
    }
}

@Composable
private fun CameraControls(
    mode: OcrMode,
    onModeChange: (OcrMode) -> Unit,
    cameraGranted: Boolean,
    cameraPermissionDeniedPermanently: Boolean,
    capturing: Boolean,
    cameraBusy: Boolean,
    albumBusy: Boolean,
    torchAvailable: Boolean,
    torchOn: Boolean,
    onRequestPermission: () -> Unit,
    onAlbum: () -> Unit,
    onToggleTorch: () -> Unit,
    onCapture: () -> Unit,
    modifier: Modifier = Modifier,
    wideContent: Boolean = false,
    compactHeight: Boolean = false,
) {
    val shutterSize = if (compactHeight) 64.dp else 78.dp
    val shutterInnerSize = if (compactHeight) 44.dp else 52.dp
    val sideButtonSize = if (compactHeight) 46.dp else 52.dp
    Column(
        modifier = modifier
            .then(
                if (wideContent) Modifier.widthIn(max = OcrWideContentMaxWidth) else Modifier,
            )
            .fillMaxWidth()
            .appPageHorizontalInsets()
            .padding(horizontal = if (compactHeight) 24.dp else 34.dp)
            .padding(
                top = if (compactHeight) 10.dp else 20.dp,
                bottom = if (compactHeight) 12.dp else OcrCaptureEdgeInset,
            )
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OcrModeSwitch(
            mode = mode,
            onModeChange = onModeChange,
            enabled = !capturing,
            compactHeight = compactHeight,
        )

        if (!cameraGranted) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = appStringResource(R.string.koil_ocr_camera_denied),
                color = Color.White,
                fontSize = KOiLType.BodySmall,
            )
            Spacer(Modifier.height(12.dp))
            CircleTextButton(
                text = appStringResource(
                    if (cameraPermissionDeniedPermanently) {
                        R.string.koil_ocr_open_settings
                    } else {
                        R.string.koil_ocr_grant_camera
                    }
                ),
                onClick = onRequestPermission,
            )
        }

        Spacer(Modifier.height(if (compactHeight) 12.dp else 26.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumControl(
                albumBusy = albumBusy,
                capturing = capturing,
                buttonSize = sideButtonSize,
                onAlbum = onAlbum,
            )
            Spacer(Modifier.weight(1f))
            if (cameraGranted) {
                ShutterControl(
                    capturing = capturing,
                    cameraBusy = cameraBusy,
                    shutterSize = shutterSize,
                    shutterInnerSize = shutterInnerSize,
                    ringWidth = if (compactHeight) 4.dp else 5.dp,
                    onCapture = onCapture,
                )
            } else {
                Spacer(Modifier.size(shutterSize))
            }
            Spacer(Modifier.weight(1f))
            TorchControl(
                cameraGranted = cameraGranted,
                torchAvailable = torchAvailable,
                torchOn = torchOn,
                capturing = capturing,
                buttonSize = sideButtonSize,
                onToggleTorch = onToggleTorch,
            )
        }
    }
}

/**
 * Landscape layout for the capture controls: the portrait bottom bar rotated 90 degrees into a
 * vertical column pinned to the trailing edge, which frees the full width for the guide frame.
 */
@Composable
private fun CameraSideControls(
    cameraGranted: Boolean,
    capturing: Boolean,
    cameraBusy: Boolean,
    albumBusy: Boolean,
    torchAvailable: Boolean,
    torchOn: Boolean,
    edgeInset: Dp,
    torchTopInset: Dp,
    onAlbum: () -> Unit,
    onToggleTorch: () -> Unit,
    onCapture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shutterSize = 78.dp
    val shutterInnerSize = 52.dp
    val sideButtonSize = 52.dp
    // Landscape mirrors the portrait bar rotated 90 degrees: the shutter keeps the portrait spot
    // (screen vertical centre), the torch top follows the back icon, the album is mirrored below the
    // shutter at the same distance, and all three share the shutter's centre line.
    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .padding(end = edgeInset)
            .width(shutterSize),
        contentAlignment = Alignment.Center,
    ) {
        val shutterCenterY = maxHeight / 2
        val torchCenterY = torchTopInset + sideButtonSize / 2
        val gap = (shutterCenterY - torchCenterY).coerceAtLeast(0.dp)

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = torchTopInset),
        ) {
            TorchControl(
                cameraGranted = cameraGranted,
                torchAvailable = torchAvailable,
                torchOn = torchOn,
                capturing = capturing,
                buttonSize = sideButtonSize,
                onToggleTorch = onToggleTorch,
            )
        }

        if (cameraGranted) {
            ShutterControl(
                capturing = capturing,
                cameraBusy = cameraBusy,
                shutterSize = shutterSize,
                shutterInnerSize = shutterInnerSize,
                ringWidth = 5.dp,
                onCapture = onCapture,
            )
        } else {
            Spacer(Modifier.size(shutterSize))
        }

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = gap),
        ) {
            AlbumControl(
                albumBusy = albumBusy,
                capturing = capturing,
                buttonSize = sideButtonSize,
                onAlbum = onAlbum,
            )
        }
    }
}

@Composable
private fun AlbumControl(
    albumBusy: Boolean,
    capturing: Boolean,
    buttonSize: Dp,
    onAlbum: () -> Unit,
    iconRotation: Float = 0f,
) {
    if (albumBusy) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                size = 28.dp,
                strokeWidth = 3.dp,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = Color.White,
                    backgroundColor = Color.Transparent,
                ),
            )
        }
    } else {
        OcrCircleIconButton(
            icon = KOiLIcons.Photos,
            contentDescription = appStringResource(R.string.koil_ocr_album),
            onClick = onAlbum,
            enabled = !capturing,
            buttonSize = buttonSize,
            iconRotation = iconRotation,
        )
    }
}

@Composable
private fun ShutterControl(
    capturing: Boolean,
    cameraBusy: Boolean,
    shutterSize: Dp,
    shutterInnerSize: Dp,
    ringWidth: Dp,
    onCapture: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(shutterSize)
            .clip(CircleShape)
            .clickable(enabled = !capturing, onClick = onCapture),
        contentAlignment = Alignment.Center,
    ) {
        if (cameraBusy) {
            CircularProgressIndicator(
                size = shutterSize,
                strokeWidth = 5.dp,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = Color.White,
                    backgroundColor = Color.Transparent,
                ),
            )
        } else {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(ringWidth, Color.White, CircleShape),
            )
        }
        Box(
            modifier = Modifier
                .size(shutterInnerSize)
                .clip(CircleShape)
                .background(if (cameraBusy) Color(0xFFE5E5EA) else Color.White),
        )
    }
}

@Composable
private fun TorchControl(
    cameraGranted: Boolean,
    torchAvailable: Boolean,
    torchOn: Boolean,
    capturing: Boolean,
    buttonSize: Dp,
    onToggleTorch: () -> Unit,
    iconRotation: Float = 0f,
) {
    if (cameraGranted && torchAvailable) {
        OcrCircleIconButton(
            icon = KOiLIcons.Flashlight,
            contentDescription = appStringResource(R.string.koil_ocr_flashlight),
            onClick = onToggleTorch,
            active = torchOn,
            enabled = !capturing,
            buttonSize = buttonSize,
            iconRotation = iconRotation,
        )
    } else {
        Spacer(Modifier.size(buttonSize))
    }
}

@Composable
private fun OcrCircleIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    buttonSize: Dp = 52.dp,
    iconSize: Dp = 24.dp,
    iconRotation: Float = 0f,
) {
    Box(
        modifier = modifier
            .size(buttonSize)
            .clip(CircleShape)
            .background(if (active) Color.White else Color(0x33000000))
            .border(
                width = 1.dp,
                color = if (active) Color.Transparent else Color(0x24FFFFFF),
                shape = CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) Color(0xFF17171C) else Color.White,
            modifier = Modifier
                .size(iconSize)
                .rotate(iconRotation),
        )
    }
}

private val OcrFieldBackground = Color(0x17FFFFFF)
private val OcrControlBorder = Color(0x14FFFFFF)

@Composable
private fun OcrInfoHint(text: String) {
    val onGlass = LocalOnGlassSurface.current
    val background = if (onGlass) {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f)
    } else {
        Color(0x14FFFFFF)
    }
    val textColor = if (onGlass) {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    } else {
        Color(0xFF9AA0A6)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = KOiLType.BodySmall,
            lineHeight = KOiLLineHeight.LineEighteen,
        )
    }
}

@Composable
private fun OcrActions(
    primaryText: String,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
    primaryEnabled: Boolean = true,
) {
    Row(modifier = modifier.fillMaxWidth()) {
        if (secondaryText != null && onSecondary != null) {
            GlassDialogButton(
                onClick = onSecondary,
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Normal,
            ) {
                Text(
                    text = secondaryText,
                    style = MiuixTheme.textStyles.button,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
        }
        GlassDialogButton(
            onClick = onPrimary,
            modifier = Modifier.weight(1f),
            enabled = primaryEnabled,
            role = GlassDialogButtonRole.Primary,
        ) {
            Text(
                text = primaryText,
                style = MiuixTheme.textStyles.button,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OcrRetakeAction(onRetake: () -> Unit) {
    GlassIconButton(
        onClick = onRetake,
        modifier = Modifier.padding(end = 12.dp),
    ) {
        Icon(
            imageVector = KOiLIcons.Scan,
            contentDescription = appStringResource(R.string.koil_ocr_retry),
            tint = MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ErrorPanel(
    phase: OcrPhase.Error,
    mode: OcrMode,
    onAlbum: () -> Unit,
    onRetry: () -> Unit,
    onSwitchMode: (OcrMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (phase.kind) {
        OcrErrorKind.NO_RESULT -> appStringResource(R.string.koil_ocr_no_result_title)
        OcrErrorKind.MODE_MISMATCH -> when (phase.suggestedMode) {
            OcrMode.ODOMETER -> appStringResource(R.string.koil_ocr_mismatch_odometer_title)
            OcrMode.RECEIPT -> appStringResource(R.string.koil_ocr_mismatch_receipt_title)
            null -> appStringResource(R.string.koil_ocr_no_result_title)
        }
        OcrErrorKind.IMAGE_UNREADABLE -> appStringResource(R.string.koil_ocr_image_error_title)
        OcrErrorKind.RECOGNITION_FAILED -> appStringResource(R.string.koil_ocr_recognition_error_title)
        OcrErrorKind.CAMERA_UNAVAILABLE -> appStringResource(R.string.koil_ocr_camera_error_title)
    }
    KOiLGlassDialog(
        show = true,
        onDismissRequest = onDismiss,
        renderInRootScaffold = false,
        title = title,
        summary = phase.message,
    ) {
        if (phase.kind == OcrErrorKind.NO_RESULT ||
            phase.kind == OcrErrorKind.RECOGNITION_FAILED
        ) {
            OcrInfoHint(appStringResource(R.string.koil_ocr_hint_framing_any))
            Spacer(Modifier.height(16.dp))
        }
        val suggestedMode = phase.suggestedMode
        if (phase.kind == OcrErrorKind.MODE_MISMATCH && suggestedMode != null) {
            OcrActions(
                secondaryText = appStringResource(R.string.koil_ocr_retry),
                onSecondary = onRetry,
                primaryText = when (suggestedMode) {
                    OcrMode.ODOMETER -> appStringResource(R.string.koil_ocr_switch_to_odometer)
                    OcrMode.RECEIPT -> appStringResource(R.string.koil_ocr_switch_to_receipt)
                },
                onPrimary = { onSwitchMode(suggestedMode) },
            )
        } else if (phase.kind == OcrErrorKind.NO_RESULT) {
            val targetMode = if (mode == OcrMode.RECEIPT) OcrMode.ODOMETER else OcrMode.RECEIPT
            OcrActions(
                secondaryText = appStringResource(
                    when (targetMode) {
                        OcrMode.ODOMETER -> R.string.koil_ocr_switch_to_odometer
                        OcrMode.RECEIPT -> R.string.koil_ocr_switch_to_receipt
                    }
                ),
                onSecondary = { onSwitchMode(targetMode) },
                primaryText = appStringResource(R.string.koil_ocr_retry),
                onPrimary = onRetry,
            )
        } else {
            OcrActions(
                secondaryText = appStringResource(R.string.koil_ocr_album),
                onSecondary = onAlbum,
                primaryText = appStringResource(R.string.koil_ocr_retry),
                onPrimary = onRetry,
            )
        }
    }
}

@Composable
private fun DateMismatchPanel(
    date: String,
    future: Boolean,
    onRetake: () -> Unit,
    onContinue: () -> Unit,
) {
    KOiLGlassDialog(
        show = true,
        onDismissRequest = onRetake,
        renderInRootScaffold = false,
        title = appStringResource(R.string.koil_ocr_date_title, date),
        summary = appStringResource(
            if (future) R.string.koil_ocr_date_future_hint else R.string.koil_ocr_date_hint
        ),
    ) {
        OcrActions(
            secondaryText = appStringResource(R.string.koil_ocr_retry),
            onSecondary = onRetake,
            primaryText = appStringResource(R.string.koil_ocr_backfill_action),
            onPrimary = onContinue,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiptPanel(
    phase: OcrPhase.ReceiptConfirm,
    dateNotice: String?,
    sessionSummary: String?,
    primaryText: String,
    secondaryText: String,
    onPhaseChange: (OcrPhase) -> Unit,
    onDismissRequest: () -> Unit,
    onRetry: () -> Unit,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
) {
    val canFill = phase.volume.isNotBlank() ||
        phase.amount.isNotBlank() ||
        (phase.fillGrade && phase.grade != null)
    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismissRequest,
        renderInRootScaffold = false,
        title = appStringResource(R.string.koil_ocr_result_title),
        endAction = { OcrRetakeAction(onRetry) },
    ) {
        Column {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                if (dateNotice != null || sessionSummary != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        dateNotice?.let { OcrInfoHint(it) }
                        sessionSummary?.let { OcrInfoHint(it) }
                    }
                    Spacer(Modifier.height(14.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    EditField(
                        label = appStringResource(R.string.koil_ocr_volume),
                        icon = KOiLIcons.WaterDrop,
                        value = phase.volume,
                        onValueChange = { newValue ->
                            if (newValue != phase.volume) {
                                onPhaseChange(phase.copy(volume = newValue))
                            }
                        },
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier.weight(1f),
                    )
                    EditField(
                        label = appStringResource(R.string.koil_ocr_amount),
                        icon = KOiLIcons.IncomeReceipt,
                        value = phase.amount,
                        onValueChange = { newValue ->
                            // Selecting a candidate writes the same text into the field, and the field
                            // echoes it back here; ignoring that echo keeps the candidate highlighted.
                            if (newValue != phase.amount) {
                                onPhaseChange(phase.copy(amount = newValue, selectedAmount = null))
                            }
                        },
                        keyboardType = KeyboardType.Decimal,
                        isLastField = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (phase.amountCandidates.size > 1) {
                    Spacer(Modifier.height(16.dp))
                    CandidateLabel(appStringResource(R.string.koil_ocr_candidates))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        phase.amountCandidates.forEach { candidate ->
                            CandidateChip(
                                text = "${amountKindLabel(candidate.kind)} ${formatAmount(candidate.amount)}",
                                selected = candidate == phase.selectedAmount,
                                onClick = {
                                    onPhaseChange(
                                        phase.copy(
                                            selectedAmount = candidate,
                                            amount = formatAmount(candidate.amount),
                                        )
                                    )
                                },
                            )
                        }
                    }
                }
                if (phase.grade != null) {
                    Spacer(Modifier.height(14.dp))
                    CandidateChip(
                        text = appStringResource(
                            R.string.koil_ocr_use_grade,
                            if (phase.grade == "0") "0#" else "${phase.grade}#"
                        ),
                        selected = phase.fillGrade,
                        withCheckbox = true,
                        onClick = { onPhaseChange(phase.copy(fillGrade = !phase.fillGrade)) },
                    )
                }
                if (phase.selectedAmount?.kind == ReceiptAmountKind.DISCOUNTED_RECEIVABLE) {
                    Spacer(Modifier.height(14.dp))
                    AmountHint(appStringResource(R.string.koil_ocr_amount_hint_discounted))
                }
            }
            Column(Modifier.padding(16.dp)) {
                OcrActions(
                    secondaryText = secondaryText,
                    onSecondary = onSecondary,
                    primaryText = primaryText,
                    onPrimary = onPrimary,
                    primaryEnabled = canFill,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OdometerPanel(
    phase: OcrPhase.OdometerConfirm,
    dateNotice: String?,
    sessionSummary: String?,
    primaryText: String,
    secondaryText: String,
    onPhaseChange: (OcrPhase) -> Unit,
    onDismissRequest: () -> Unit,
    onRetry: () -> Unit,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
) {
    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismissRequest,
        renderInRootScaffold = false,
        title = appStringResource(R.string.koil_ocr_result_title),
        endAction = { OcrRetakeAction(onRetry) },
    ) {
        Column {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                if (dateNotice != null || sessionSummary != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        dateNotice?.let { OcrInfoHint(it) }
                        sessionSummary?.let { OcrInfoHint(it) }
                    }
                    Spacer(Modifier.height(14.dp))
                }
                EditField(
                    label = appStringResource(R.string.koil_ocr_mileage),
                    icon = KOiLIcons.Speed,
                    value = phase.mileage,
                    onValueChange = { newValue ->
                        if (newValue != phase.mileage) {
                            onPhaseChange(phase.copy(mileage = newValue, selected = null))
                        }
                    },
                    keyboardType = KeyboardType.Number,
                    isLastField = true,
                )
                if (phase.candidates.size > 1) {
                    Spacer(Modifier.height(16.dp))
                    CandidateLabel(appStringResource(R.string.koil_ocr_candidates))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        phase.candidates.take(6).forEach { candidate ->
                            CandidateChip(
                                text = formatNumber(candidate.mileage),
                                selected = candidate == phase.selected,
                                onClick = {
                                    onPhaseChange(
                                        phase.copy(
                                            selected = candidate,
                                            mileage = formatNumber(candidate.mileage),
                                        )
                                    )
                                },
                            )
                        }
                    }
                }
            }
            Column(Modifier.padding(16.dp)) {
                OcrActions(
                    secondaryText = secondaryText,
                    onSecondary = onSecondary,
                    primaryText = primaryText,
                    onPrimary = onPrimary,
                    primaryEnabled = phase.mileage.isNotBlank(),
                )
            }
        }
    }
}

@Composable
private fun AmountHint(text: String) {
    val onGlass = LocalOnGlassSurface.current
    val background = if (onGlass) {
        KOiLColors.CautionContainer.copy(alpha = 0.055f)
    } else {
        KOiLColors.CautionContainer
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            color = KOiLColors.Caution,
            fontSize = KOiLType.BodySmall,
            lineHeight = KOiLLineHeight.LineEighteen,
        )
    }
}

@Composable
private fun CandidateLabel(text: String) {
    Text(
        text = text,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        fontSize = KOiLType.BodySmall,
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun CandidateChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    /** Flags a two-state option chip: it carries the library's own checkbox, so both states show a mark. */
    withCheckbox: Boolean = false,
) {
    // Selected chips stay secondary: a tinted capsule with primary content, so they never compete
    // with the solid primary action at the bottom of the panel (Miuix secondary emphasis).
    val contentColor = if (selected) KOiLColors.Primary else Color.White
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (selected) KOiLColors.Primary.copy(alpha = 0.20f) else OcrFieldBackground,
            )
            .border(
                width = 1.dp,
                color = if (selected) KOiLColors.Primary.copy(alpha = 0.45f) else OcrControlBorder,
                shape = CircleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(
                start = if (withCheckbox) 8.dp else 14.dp,
                end = 14.dp,
                top = if (withCheckbox) 5.dp else 10.dp,
                bottom = if (withCheckbox) 5.dp else 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (withCheckbox) 5.dp else 7.dp),
    ) {
        // The option chip delegates both states to the library checkbox (empty ring when off, tick when
        // on), so an unchecked chip never shows a blank leading gutter.
        if (withCheckbox) {
            Checkbox(
                state = if (selected) ToggleableState.On else ToggleableState.Off,
                onClick = onClick,
            )
        }
        Text(
            text = text,
            color = contentColor,
            fontSize = KOiLType.BodySmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun CircleTextButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color(0x66FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(text = text, color = Color.White, fontSize = KOiLType.BodySmall)
    }
}

@Composable
private fun CameraPreview(
    onReady: (() -> Unit) -> Unit,
    onCameraReady: (Camera, Boolean) -> Unit,
    onTorchStateChanged: (Boolean) -> Unit,
    onStreamStateChanged: (Boolean) -> Unit,
    onCaptured: (Bitmap) -> Unit,
    onImageError: (Exception) -> Unit,
    onCameraError: (Exception) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val firstFrameDelivered = remember { AtomicBoolean(false) }
    val cameraProvider = remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setTargetRotation(view.display?.rotation ?: Surface.ROTATION_0)
            .build()
    }

    LaunchedEffect(configuration, imageCapture, view) {
        imageCapture.targetRotation = view.display?.rotation ?: Surface.ROTATION_0
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraProvider.value?.unbindAll()
        }
    }

    LaunchedEffect(imageCapture) {
        onReady {
            imageCapture.takePicture(
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val rotationDegrees = image.imageInfo.rotationDegrees
                        try {
                            onCaptured(image.toUprightBitmap(rotationDegrees))
                        } catch (error: Exception) {
                            onImageError(error)
                        } finally {
                            image.close()
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        onImageError(exception)
                    }
                },
            )
        }
    }

    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

    DisposableEffect(previewView, mainExecutor) {
        previewView.setFrameUpdateListener(mainExecutor) {
            if (firstFrameDelivered.compareAndSet(false, true)) {
                onStreamStateChanged(true)
            }
        }
        onDispose {
            previewView.setFrameUpdateListener(mainExecutor) {}
        }
    }

    LaunchedEffect(previewView, lifecycleOwner) {
        previewView.previewStreamState.observe(lifecycleOwner) { state ->
            val streaming = state == PreviewView.StreamState.STREAMING
            if (!streaming) {
                firstFrameDelivered.set(false)
            }
            onStreamStateChanged(streaming)
        }
    }

    LaunchedEffect(configuration) {
        try {
            val provider = withContext(Dispatchers.IO) {
                ProcessCameraProvider.getInstance(context).get()
            }
            cameraProvider.value = provider
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            provider.unbindAll()
            awaitPreviewLayout(previewView)
            val useCaseGroup = UseCaseGroup.Builder()
                .addUseCase(preview)
                .addUseCase(imageCapture)
                .apply {
                    previewView.viewPort?.let { viewPort -> setViewPort(viewPort) }
                }
                .build()
            val camera = provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                useCaseGroup,
            )
            onCameraReady(camera, camera.cameraInfo.hasFlashUnit())
            camera.cameraInfo.torchState.observe(lifecycleOwner) { state ->
                onTorchStateChanged(state == TorchState.ON)
            }
        } catch (error: Exception) {
            onStreamStateChanged(false)
            onCameraError(error)
        }
    }
}

/**
 * Waits until [view] has a real size, so the view port handed to CameraX matches the visible
 * preview instead of the first measure pass.
 */
private suspend fun awaitPreviewLayout(view: View) {
    withTimeoutOrNull(PREVIEW_LAYOUT_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            val observer = object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    if (view.width <= 0 || view.height <= 0) return
                    if (view.viewTreeObserver.isAlive) {
                        view.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    }
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
            view.viewTreeObserver.addOnGlobalLayoutListener(observer)
            view.requestLayout()
            continuation.invokeOnCancellation {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnGlobalLayoutListener(observer)
                }
            }
        }
    }
}

/**
 * Turns the captured buffer upright and caps its long edge, so the image kept for display and OCR
 * matches what the user saw in the preview.
 */
private fun ImageProxy.toUprightBitmap(rotationDegrees: Int): Bitmap {
    val raw = toBitmap()
    var sample = 1
    while (raw.width / sample > OCR_MAX_IMAGE_DIMENSION ||
        raw.height / sample > OCR_MAX_IMAGE_DIMENSION
    ) {
        sample *= 2
    }
    if (sample == 1 && rotationDegrees == 0) return raw
    val matrix = Matrix().apply {
        if (sample > 1) postScale(1f / sample, 1f / sample)
        if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
    }
    val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    if (upright != raw) raw.recycle()
    return upright
}

private suspend fun processBitmap(
    engine: ChineseOcrEngine,
    bitmap: Bitmap,
    rotationDegrees: Int,
    mode: OcrMode,
    today: String,
    previousMileage: Double?,
    stringContext: Context,
): OcrPhase = withContext(Dispatchers.Default) {
    val raw = engine.recognize(bitmap, rotationDegrees)
    val documentType = OcrDocumentClassifier.classify(raw)
    when (mode) {
        OcrMode.RECEIPT -> {
            val result = ReceiptParser.parse(raw)
            val date = result.receiptDate?.value
            val todayDate = runCatching { LocalDate.parse(today) }.getOrNull() ?: LocalDate.now()
            val dateKind = classifyReceiptDate(date, todayDate)
            val amount = result.bestAmount
            val confirmation = if (result.recognized) {
                OcrPhase.ReceiptConfirm(
                    volume = result.fuelAmount?.value?.let(::formatNumber).orEmpty(),
                    amount = amount?.amount?.let(::formatAmount).orEmpty(),
                    grade = result.grade?.value,
                    amountCandidates = result.amountCandidates,
                    selectedAmount = amount,
                    fillGrade = result.grade?.value != null,
                )
            } else {
                null
            }
            when {
                date != null && (
                    dateKind == OcrReceiptDateKind.PAST ||
                        dateKind == OcrReceiptDateKind.FUTURE
                    ) -> OcrPhase.DateMismatch(
                    date = date,
                    future = dateKind == OcrReceiptDateKind.FUTURE,
                    receipt = confirmation,
                )
                confirmation != null -> confirmation
                documentType == OcrDocumentClassifier.DocumentType.ODOMETER -> OcrPhase.Error(
                    OcrErrorKind.MODE_MISMATCH,
                    stringContext.getString(R.string.koil_ocr_mismatch_odometer_message),
                    OcrMode.ODOMETER,
                )
                else -> OcrPhase.Error(
                    OcrErrorKind.NO_RESULT,
                    stringContext.getString(R.string.koil_ocr_no_result_receipt_mode),
                )
            }
        }

        OcrMode.ODOMETER -> {
            val result = OdometerParser.parse(raw, previousMileage)
            val best = result.best
            when {
                documentType == OcrDocumentClassifier.DocumentType.RECEIPT -> OcrPhase.Error(
                    OcrErrorKind.MODE_MISMATCH,
                    stringContext.getString(R.string.koil_ocr_mismatch_receipt_message),
                    OcrMode.RECEIPT,
                )
                best == null -> OcrPhase.Error(
                    OcrErrorKind.NO_RESULT,
                    stringContext.getString(R.string.koil_ocr_no_result_odometer_mode),
                )
                else -> {
                    OcrPhase.OdometerConfirm(
                        mileage = formatNumber(best.mileage),
                        candidates = result.candidates,
                        selected = best,
                    )
                }
            }
        }
    }
}

@Composable
private fun amountKindLabel(kind: ReceiptAmountKind): String = when (kind) {
    ReceiptAmountKind.FINAL_PAID -> appStringResource(R.string.koil_ocr_kind_final)
    ReceiptAmountKind.DISCOUNTED_RECEIVABLE -> appStringResource(R.string.koil_ocr_kind_discounted)
    ReceiptAmountKind.GROSS_ORDER -> appStringResource(R.string.koil_ocr_kind_gross)
    ReceiptAmountKind.UNKNOWN -> appStringResource(R.string.koil_ocr_kind_unknown)
}

private fun formatAmount(value: Double): String = String.format(Locale.ROOT, "%.2f", value)

private fun formatNumber(value: Double): String =
    String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')

private class ChineseOcrEngine {
    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    /**
     * Runs a second pass on a shadow-lifted copy when the first pass barely returns any characters.
     * A dark instrument cluster is the main case: the needle digits are there, but the raw frame is
     * too underexposed for the recognizer to pick them up, which then makes every later rule look
     * like it failed on its own.
     */
    suspend fun recognize(bitmap: Bitmap, rotationDegrees: Int): String {
        val first = recognizeOnce(bitmap, rotationDegrees)
        if (first.textWeight() >= RICH_TEXT_THRESHOLD) return first

        val lifted = bitmap.liftShadows() ?: return first
        val second = try {
            recognizeOnce(lifted, rotationDegrees)
        } finally {
            if (!lifted.isRecycled) lifted.recycle()
        }
        return if (second.textWeight() > first.textWeight()) second else first
    }

    private suspend fun recognizeOnce(bitmap: Bitmap, rotationDegrees: Int): String =
        suspendCancellableCoroutine { continuation ->
            recognizer.process(InputImage.fromBitmap(bitmap, rotationDegrees))
            .addOnSuccessListener { result ->
                if (continuation.isActive) continuation.resume(result.text)
            }
            .addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
    }

    private fun String.textWeight(): Int = count { it.isLetterOrDigit() }

    private fun Bitmap.liftShadows(): Bitmap? = runCatching {
        val lifted = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(lifted)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val matrix = shadowLiftMatrix()
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(this, 0f, 0f, paint)
        lifted
    }.getOrNull()

    private companion object {
        const val RICH_TEXT_THRESHOLD = 24
        const val SHADOW_LIFT_SCALE = 2.1f
        const val SHADOW_LIFT_OFFSET = 38f

        /** Scales every channel and raises the black point, so near-black dial faces stop being pure black. */
        fun shadowLiftMatrix(): ColorMatrix {
            val scale = SHADOW_LIFT_SCALE
            val offset = SHADOW_LIFT_OFFSET
            return ColorMatrix(
                floatArrayOf(
                    scale, 0f, 0f, 0f, offset,
                    0f, scale, 0f, 0f, offset,
                    0f, 0f, scale, 0f, offset,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        }
    }
}

private fun decodeOcrUri(context: Context, uri: Uri): Bitmap? {
    val orientation = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

    return decodeOcrBitmap(
        orientation = orientation,
        openBounds = { context.contentResolver.openInputStream(uri) },
        openPixels = { context.contentResolver.openInputStream(uri) },
    )
}

private fun decodeOcrBitmap(
    orientation: Int,
    openBounds: () -> InputStream?,
    openPixels: () -> InputStream?,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openBounds()?.use { BitmapFactory.decodeStream(it, null, bounds) }

    var sample = 1
    val maxDimension = OCR_MAX_IMAGE_DIMENSION
    while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
        sample *= 2
    }

    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = openPixels()?.use {
        BitmapFactory.decodeStream(it, null, options)
    } ?: return null

    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (degrees == 0f) return decoded

    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        .also { if (it != decoded) decoded.recycle() }
}
