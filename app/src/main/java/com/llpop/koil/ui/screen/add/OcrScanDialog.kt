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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Paint as ComposePaint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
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
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.llpop.koil.R
import com.llpop.koil.data.ocr.OcrBackfillDraft
import com.llpop.koil.data.ocr.OcrReceiptDateKind
import com.llpop.koil.data.ocr.OcrDocumentClassifier
import com.llpop.koil.data.ocr.OcrLineBox
import com.llpop.koil.data.ocr.OcrRetryPolicy
import com.llpop.koil.data.ocr.OcrTextLayout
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
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import com.llpop.koil.ui.component.LocalAppLocale
import com.llpop.koil.ui.component.LocalOnGlassSurface
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.component.LocalWallpaperBackdrop
import com.llpop.koil.ui.component.LocalTopAppBarBackdrop
import com.llpop.koil.ui.component.appPageHorizontalInsets
import com.llpop.koil.ui.component.appStringResource
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.screen.EditField
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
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
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils
import top.yukonga.miuix.kmp.basic.Checkbox

private const val OCR_TAG = "KOiL-OCR"

/**
 * Long edge cap for the bitmap handed to the recognizer, both from the camera and from the album.
 *
 * The preview now covers exactly the captured window, so every pixel in the still is part of what the
 * user framed; rescaling it down throws away text height the recognizer would otherwise get for free.
 * The cap is therefore only a guard against absurd captures rather than a working resolution: a 12 MP
 * still lands at its native size, and only a far larger source is touched.
 */
private const val OCR_MAX_IMAGE_DIMENSION = 4096

/**
 * Long edge of the copy kept for the confirm sheet and for the glass sampling layer.
 *
 * The recognizer bitmap is no longer shrunk for recognition, and keeping the full size for display as
 * well would hold a 48 MB texture on screen. The sheet is a few hundred dp wide, so the small copy is
 * indistinguishable there and keeps the sampling layer cheap.
 */
private const val OCR_DISPLAY_MAX_DIMENSION = 1600

private const val PREVIEW_LAYOUT_TIMEOUT_MS = 1500L

/**
 * CameraX only requests a focus pass; the camera HAL decides how fast it converges. The request is
 * therefore self-expiring: once it lapses, the camera falls back to its own continuous autofocus
 * instead of staying parked on a stale point when the user moves the phone.
 */
private const val FOCUS_AUTO_CANCEL_SECONDS = 3L

/**
 * A weak read is offered as choices instead of being written into the field: prefilling a wrong
 * mileage is worse than leaving the field empty, because a wrong default is easy to accept unseen.
 */
private const val ODOMETER_PREFILL_CONFIDENCE = 0.75f

private val OcrWideBreakpoint = 600.dp
private val OcrCompactHeightBreakpoint = 520.dp
private val OcrWideContentMaxWidth = 560.dp

/**
 * Aspect ratio (width / height) of the camera stream, and therefore of the guide window and of the
 * still that reaches the recogniser. Locked on both streams, never cropped, so the preview can be
 * trusted as a preview of the photo.
 */
private const val OcrCaptureAspectRatio = 4f / 3f


/**
 * Start gap of the guide window in the landscape side layout: the portrait top gap rotated 90 degrees
 * (474px on the reference device), so the window sits exactly where the portrait one does.
 */
private val OcrGuideSideStartInset = 135.4.dp

/**
 * Bottom gap of the portrait capture bar, measured against the system camera on the same device: it
 * leaves 58dp under the shutter row (plus the gesture inset), which puts both the mode row and the
 * shutter row on the lines the camera app uses. The landscape column reuses it as its trailing
 * margin, where the reference is the same 34dp the bar used to carry.
 */
private val OcrCaptureBottomInset = 62.dp

/** Gap between the mode row and the shutter row, on the camera app's line. */
private val OcrModeRowGap = 16.1.dp

/** Width of the landscape control column: the shutter itself, plus a hair of breathing room. */
private val OcrSideControlColumnWidth = 82.dp

/** Icon size inside the two round capsules; padding plus this decides their diameter. */
private val OcrCircleButtonIconSize = 28.dp

/** Padding inside the two round capsules: 28dp icon + 10dp a side = 48dp, the size the bar is measured for. */
private val OcrCircleButtonPadding = 10.dp

/**
 * Stroke of the shutter's outer ring, shared by the portrait row and the landscape column so the
 * shutter looks the same in both orientations.
 */
private val OcrShutterRingWidth = 3.1.dp

/** Breathing room between the landscape guide frame and the mode pill under it. */
private val OcrCompactPillGap = 24.dp

/**
 * How far below the middle of the free area the guide window sits in portrait. Measured against the
 * system camera on the same device: it anchors its 3:4 window about 13dp lower, and the eye reads our
 * centred window as sitting high. Landscape keeps its own geometry, so the bias applies to portrait only.
 */
private val OcrGuideVerticalBias = 14.1.dp

/** Horizontal inset of the sweep band: deliberately inside the frame, so it never reads as a frame edge. */
private val OcrScanBandInset = 48.dp

/** Inset of the corner marks: the same in every orientation, so the frame reads identical portrait and landscape. */
private val OcrGuideCornerInset = 28.dp


/** Travel time of one scan-line pass: slow enough to read as a sweep, fast enough to not look stalled. */
private const val OCR_SCAN_LINE_PERIOD_MS = 2400

/**
 * How long the framing caption stays fully legible before it fades out, and how long that fade takes.
 *
 * The caption is centred on the guide window - the same spot where a receipt's amount column or a
 * cluster's mileage digits sit - so it would otherwise cover the very thing being photographed.
 * Long enough to read the two lines once, short enough that the shot is unobstructed by the time the
 * user has framed it. Shared by both orientations, since portrait and landscape draw one caption.
 */
private const val OCR_GUIDE_CAPTION_HOLD_MS = 2500L
private const val OCR_GUIDE_CAPTION_FADE_MS = 400

/**
 * Thickness of the sweep's bright core: a hairline, so it reads as a scanner beam and not a band.
 */
private val OcrScanCoreThickness = 1.dp

/** Soft halo around the core: light spilling off the beam, so the hairline is not a ruled edge. */
private val OcrScanGlowThickness = 7.dp

/** Length of the fading tail that trails behind the beam. */
private val OcrScanTrailHeight = 44.dp

/** Opacity of the core line where it is brightest; both ends fade out horizontally. */
private const val OCR_SCAN_CORE_ALPHA = 0.55f

/** Opacity of the halo where it is brightest. */
private const val OCR_SCAN_GLOW_ALPHA = 0.14f

/** Opacity of the tail where it meets the core; it fades away from there. */
private const val OCR_SCAN_TRAIL_ALPHA = 0.22f

/** Fraction of the beam's length spent fading in at either end, so it never starts or stops on a hard cut. */
private const val OCR_SCAN_END_FADE = 0.22f

/**
 * Side inset of the bottom control row. Measured against the system camera on the same device: the
 * album button sits 138.4dp left of the shutter, so the row needs 43dp to land on the same spot.
 */
private val OcrControlsSideInset = 43.dp

/**
 * Width cap of the mode pill in portrait. The shared row is laid out full width on the records page,
 * where it sits in a page-level column; here it is narrower than the shutter row by request, so the cap
 * lives on this screen instead of changing the shared component.
 */
private val OcrModePillWidth = 250.dp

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
        /**
         * The arithmetic the ticket proved, shown under the fields so the prefilled numbers can be
         * checked at a glance instead of trusted. Null when the figures did not close.
         */
        val evidence: String? = null,
        /**
         * An amount is prefilled that the ticket never proved. Shown instead of [evidence], so an
         * unproven figure can never look like a checked one.
         */
        val amountUnverified: Boolean = false,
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
    // LocalConfiguration, not context.resources: the activity handles rotation and size changes in
    // place, so the resource copy can be a stale snapshot of a configuration the window no longer has.
    val configuration = LocalConfiguration.current
    val stringContext = remember(context, configuration, appLocale) {
        if (appLocale == null) {
            context
        } else {
            context.createConfigurationContext(
                Configuration(configuration).apply { setLocale(appLocale) },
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
    /**
     * The bitmap the recognizer saw, kept so switching the mode re-reads the same frame.
     *
     * It is separate from [previewBitmap] because that one is only the display copy: re-recognising a
     * downscaled sheet copy would hand the second mode the resolution the first mode had already paid
     * to avoid.
     */
    var recognitionBitmap by remember { mutableStateOf<Bitmap?>(null) }
    /**
     * The display copy of the last frame the camera itself captured.
     *
     * The window shows this placeholder while the camera rebinds, and only this: an image picked from
     * the album is not what the camera is about to show, so holding it there flashed the last picked
     * picture in the finder every time the sheet was dismissed.
     */
    var retainedCameraFrame by remember { mutableStateOf<Bitmap?>(null) }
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

    suspend fun recognizeBitmap(bitmap: Bitmap, rotationDegrees: Int = 0, fromCamera: Boolean = false) {
        // Display keeps a small copy; the recognizer gets the full one. Holding the capture itself as
        // the sheet image would leave a 48 MB texture on screen for a preview a few hundred dp wide.
        val display = bitmap.displayCopy(OCR_DISPLAY_MAX_DIMENSION)
        previewBitmap = display
        // Only a camera frame may stand in for the finder while the camera rebinds: an album pick is
        // not what the camera is about to show.
        retainedCameraFrame = if (fromCamera) display else null
        recognitionBitmap = bitmap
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
                recognitionBitmap = null
                retainedCameraFrame = null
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
        // The full-resolution frame is only needed while a mode switch may re-read it. Once the sheet
        // is dismissed nothing can ask for it again, and a 12 MP ARGB bitmap is 48 MB held for nothing.
        recognitionBitmap = null
        // The finder is only held with a camera frame, never with an album pick.
        awaitCameraStream = retainLastFrame && retainedCameraFrame != null
        phase = OcrPhase.Camera
    }

    fun dismissResultToCamera() {
        if (busySource != null || phase is OcrPhase.Camera) return
        restartCamera(retainLastFrame = retainedCameraFrame != null)
    }

    fun continueCapture(targetMode: OcrMode) {
        mode = targetMode
        previewBitmap = null
        recognitionBitmap = null
        retainedCameraFrame = null
        restartCamera()
    }

    fun switchModeForCurrentImage(targetMode: OcrMode) {
        if (busySource != null) return
        // The mode switch re-reads the frame the recognizer already saw, not the display copy.
        val bitmap = recognitionBitmap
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

    // The camera field follows the page background of the rest of the app in both themes. Painting it black
    // regardless of the theme broke the theme's own semantics, and every control that takes its colour from
    // the theme (the back chevron, the mode pill, the two round capsules) then had to fight that black.
    val fieldColor = MiuixTheme.colorScheme.surface
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = fieldColor,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = {},
        popupHost = { MiuixPopupUtils.MiuixPopupHost() },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(fieldColor),
        ) {
            val wideCameraLayout = maxWidth >= OcrWideBreakpoint
            val compactHeightLayout = maxHeight < OcrCompactHeightBreakpoint
            val launchAlbum = {
                albumLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
            val isCameraPhase = phase is OcrPhase.Camera

            // The camera surface lives inside the guide band, not behind the whole screen: the
            // PreviewView then has the same 4:3 geometry as the still, so what is framed is what
            // is captured - no magnification, no cropped-away digits.
            val cameraArea: @Composable BoxScope.() -> Unit = {
                if (cameraGranted) {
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
                                recognizeBitmap(bitmap, fromCamera = true)
                            }
                        },
                        onImageError = { error ->
                            phase = decodeError(error)
                        },
                        onCameraError = { error ->
                            phase = cameraError(error)
                        },
                    )
                    if (awaitCameraStream && !cameraStreaming) {
                        retainedCameraFrame?.let { bitmap ->
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }

            if (!isCameraPhase) {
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

            if (isCameraPhase) {
                // The controls on this page are the app's own glass controls, so they keep the app's own
                // sampling base: the wallpaper layer the rest of the app passes them. The camera frame is
                // deliberately not used as a base - it is mostly black, and sampling it turns every one of
                // these controls into an invisible black blob instead of the glass they are elsewhere.
                // Same sampling base as the confirmed glass call sites (records range row, month detail
                // actions): the wallpaper layer only. Never the page recording layer, which on this page is
                // the camera surface itself and would sample as flat black.
                val glassBackdrop: Backdrop? = LocalWallpaperBackdrop.current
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
                // The portrait bottom margin, reused as the trailing margin of the landscape column.
                val sideTrailingInset = OcrCaptureBottomInset + navigationBarThickness
                // The portrait side inset, reused as the gap above the torch: the column is the portrait
                // row rotated, so the album's 43dp side margin becomes the same margin top and bottom.
                val torchTopInset = OcrControlsSideInset
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    if (sideControlsLayout) {
                        // The pill is one control floating over the window, so it is centred on the
                        // window the same way the portrait pill is centred under the portrait window,
                        // instead of being pinned to the screen edge and straddling the frame.
                        val guideWindowWidth = maxHeight * OcrCaptureAspectRatio
                        val pillStart = OcrGuideSideStartInset +
                            ((guideWindowWidth - OcrModePillWidth) / 2).coerceAtLeast(0.dp)
                        // Landscape is the portrait column rotated ninety degrees: the guide keeps the
                        // captured 4:3 window, takes the whole height of the screen, and starts the
                        // portrait top gap in from the left edge. The top bar and the mode pill float
                        // over the window instead of taking height away from it, which is what keeps
                        // the window identical to the captured frame in both orientations.
                        CameraGuide(
                            mode = mode,
                            modifier = Modifier.fillMaxSize(),
                            compactHeight = true,
                            highlighted = capturing,
                            preview = cameraArea,
                            sideStartInset = OcrGuideSideStartInset,
                        )
                        OcrTopBar(
                            onClose = onDismiss,
                            modifier = Modifier.align(Alignment.TopStart),
                            backdrop = glassBackdrop,
                        )
                        // The pill keeps the portrait bottom margin and the portrait width ceiling.
                        OcrModeSwitch(
                            mode = mode,
                            onModeChange = { selectedMode ->
                                if (!capturing && selectedMode != mode) {
                                    mode = selectedMode
                                    restartCamera()
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = pillStart, bottom = torchTopInset),
                            backdrop = glassBackdrop,
                            enabled = !capturing,
                            // Same width ceiling as portrait: the pill is one control, so it must not
                            // stretch to the control column just because there is room for it.
                            compactHeight = false,
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            OcrTopBar(
                                onClose = onDismiss,
                                backdrop = glassBackdrop,
                            )

                            if (cameraGranted) {
                                CameraGuide(
                                    mode = mode,
                                    modifier = Modifier.weight(1f),
                                    compactHeight = compactHeightLayout,
                                    highlighted = capturing,
                                    preview = cameraArea,
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }

                            CameraControls(
                                mode = mode,
                                wideContent = wideCameraLayout,
                                compactHeight = compactHeightLayout,
                                glassBackdrop = glassBackdrop,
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
                            glassBackdrop = glassBackdrop,
                            cameraGranted = cameraGranted,
                            capturing = capturing,
                            cameraBusy = busySource == OcrBusySource.CAMERA,
                            albumBusy = showAlbumBusy,
                            torchAvailable = torchAvailable,
                            torchOn = torchOn,
                            edgeInset = sideTrailingInset,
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
                        // The confirmation panel is always the next step, even when nothing was
                        // recognised: skipping it dropped the user straight into the backfill form
                        // with empty fields and no chance to see what the shot had produced.
                        val receipt = current.receipt ?: OcrPhase.ReceiptConfirm(
                            volume = "",
                            amount = "",
                            grade = null,
                            amountCandidates = emptyList(),
                            selectedAmount = null,
                            fillGrade = false,
                        )
                        receiptDraft = receipt
                        phase = receipt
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
    backdrop: Backdrop? = null,
    onBackIconBounds: ((Rect) -> Unit)? = null,
) {
    // The camera page has no page-level backdrop to publish, so the bar is handed the camera surface
    // explicitly: without it the round back button degrades to a bare arrow.
    CompositionLocalProvider(LocalTopAppBarBackdrop provides backdrop) {
        AdaptiveTopAppBar(
            title = "",
            modifier = modifier,
            expandable = false,
            navigationIcon = {
                // The secondary pages' own back button (same GlassIconButton spec as the top bar's actions),
                // not a camera-page variant.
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
}

@Composable
private fun OcrModeSwitch(
    mode: OcrMode,
    onModeChange: (OcrMode) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = null,
    enabled: Boolean = true,
    compactHeight: Boolean = false,
) {
    // The same control as the records page, called with the same arguments: no material tier, no height.
    // The only thing this page decides is how wide the pill is allowed to grow, because it sits on a black
    // camera field instead of a page column and a full-width track there reads wider than a control needs.
    val tabs = listOf(
        appStringResource(R.string.koil_ocr_mode_receipt),
        appStringResource(R.string.koil_ocr_mode_odometer),
    )
    KOiLSegmentedTabRow(
        tabs = tabs,
        selectedIndex = if (mode == OcrMode.RECEIPT) 0 else 1,
        onSelect = { index ->
            if (enabled) {
                val selected = if (index == 0) OcrMode.RECEIPT else OcrMode.ODOMETER
                if (selected != mode) onModeChange(selected)
            }
        },
        modifier = modifier
            .then(if (compactHeight) Modifier else Modifier.widthIn(max = OcrModePillWidth))
            .fillMaxWidth(),
        backdrop = LocalWallpaperBackdrop.current,
    )
}

@Composable
private fun CameraGuide(
    mode: OcrMode,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false,
    highlighted: Boolean = false,
    /** The camera surface. It fills the guide window, so the preview is exactly the captured frame. */
    preview: (@Composable BoxScope.() -> Unit)? = null,
    /**
     * When set, the guide switches to the landscape side layout: the window fills the height and starts
     * this far from the start edge, which is the portrait top gap rotated 90 degrees.
     */
    sideStartInset: Dp? = null,
) {
    val cornerColor = if (highlighted) MiuixTheme.colorScheme.primary else Color.White
    // One rule for every orientation: the guide window is the same rectangle the camera captures,
    // so nothing is ever cropped and the preview cannot flatter the framing. Portrait turns the 4:3
    // stream on its side; both cases get black around the part of the area they cannot use.
    val windowAspectRatio = if (compactHeight) OcrCaptureAspectRatio else 1f / OcrCaptureAspectRatio
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            // The side layout places the window by its start gap alone, so it must not be centred
            // first - the gap is measured from the screen edge, not from a centred position.
            contentAlignment = if (sideStartInset != null) Alignment.TopStart else Alignment.TopCenter,
        ) {
            // Landscape side layout is the portrait column rotated 90 degrees: the window keeps the
            // captured 4:3 shape, takes the full height, and its start gap is the portrait top gap.
            val sideLayout = sideStartInset != null
            val windowHeight = if (sideLayout) {
                maxHeight
            } else {
                minOf(maxWidth, maxHeight * windowAspectRatio) / windowAspectRatio
            }
            val windowWidth = if (sideLayout) {
                (windowHeight * windowAspectRatio).coerceAtMost(maxWidth - sideStartInset)
            } else {
                windowHeight * windowAspectRatio
            }
            // Centred, then pushed down by the measured bias, never past the bottom of the free area.
            val slack = (maxHeight - windowHeight).coerceAtLeast(0.dp)
            val topGap = if (sideLayout) {
                0.dp
            } else {
                (slack / 2 + if (compactHeight) 0.dp else OcrGuideVerticalBias).coerceAtMost(slack)
            }
            Box(
                modifier = Modifier
                    .offset(x = sideStartInset ?: 0.dp, y = topGap)
                    .width(windowWidth)
                    .height(windowHeight)
                    // The window paints its own black: a PreviewView that has not drawn a frame yet
                    // is transparent, and without this the page behind the overlay showed through the
                    // finder for a moment every time the camera rebound.
                    .background(Color.Black),
            ) {
                preview?.invoke(this)
                // The sweep spans exactly the space between the corner marks' vertical arms, so it reads as
                // an aid drawn on the picture instead of a line ruled from edge to edge of the window.
                // Both decorations keep the portrait inset in landscape: the frame is the portrait one
                // rotated, so shrinking them for the landscape column would move the marks off the
                // portrait geometry the user signed off on.
                GuideScanLine(
                    color = MiuixTheme.colorScheme.primary,
                    inset = OcrScanBandInset,
                )
                GuideCornerOverlay(
                    cornerColor = cornerColor,
                    inset = OcrGuideCornerInset,
                )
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
                        .padding(horizontal = 20.dp),
                )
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
    // The caption is centred on the guide window, which is exactly where the amount column or the
    // mileage digits sit, so it covers the target while the user is trying to frame it. It steps
    // aside once it has been read. Keyed on the title, so switching between receipt and odometer
    // inside one dialog brings the new instruction back instead of leaving it unexplained.
    var captionVisible by remember(title) { mutableStateOf(true) }
    LaunchedEffect(title) {
        delay(OCR_GUIDE_CAPTION_HOLD_MS)
        captionVisible = false
    }
    val captionAlpha by animateFloatAsState(
        targetValue = if (captionVisible) 1f else 0f,
        animationSpec = tween(OCR_GUIDE_CAPTION_FADE_MS),
        label = "ocrGuideCaption",
    )
    val shadow = Shadow(color = Color(0x66000000), blurRadius = 14f)
    Column(
        modifier = modifier.alpha(captionAlpha),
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

/**
 * The sweeping line that lives inside the guide window: a bare aiming aid that says "the camera is
 * looking here", never the boundary of what gets recognised. Faded at both ends so it reads as light
 * travelling across the picture rather than as another frame edge.
 */
@Composable
private fun GuideScanLine(color: Color, inset: Dp) {
    val transition = rememberInfiniteTransition(label = "ocrScanLine")
    // One value runs the whole round trip (0..1 travelling down, 1..2 travelling back up) instead of a
    // reversing animation, so the travel direction is a plain comparison. That is what lets the wake sit
    // behind the beam: above it on the way down, below it on the way back.
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = OCR_SCAN_LINE_PERIOD_MS * 2, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ocrScanLinePhase",
    )
    Canvas(modifier = Modifier.fillMaxSize()) {
        val goingDown = phase <= 1f
        val progress = (if (goingDown) phase else 2f - phase).coerceIn(0f, 1f)
        val insetPx = inset.toPx()
        val corePx = OcrScanCoreThickness.toPx()
        val glowPx = OcrScanGlowThickness.toPx()
        val trailPx = OcrScanTrailHeight.toPx()
        val margin = size.height * 0.06f
        // The wake flips side with the direction, so it needs clearance at both ends of the travel.
        val travel = (size.height - margin * 2f - trailPx * 2f - corePx).coerceAtLeast(0f)
        val coreY = margin + trailPx + travel * progress
        val left = insetPx
        val right = (size.width - insetPx).coerceAtLeast(left)
        val span = (right - left).coerceAtLeast(0f)

        // Both ends fade over a fifth of the beam instead of stopping on a cut.
        fun beamBrush(alpha: Float) = Brush.horizontalGradient(
            colorStops = arrayOf(
                0f to color.copy(alpha = 0f),
                OCR_SCAN_END_FADE to color.copy(alpha = alpha),
                1f - OCR_SCAN_END_FADE to color.copy(alpha = alpha),
                1f to color.copy(alpha = 0f),
            ),
            startX = left,
            endX = right,
        )

        val trailTop = if (goingDown) coreY - trailPx else coreY
        val trailBottom = trailTop + trailPx
        val trailColors = if (goingDown) {
            listOf(
                color.copy(alpha = 0f),
                color.copy(alpha = OCR_SCAN_TRAIL_ALPHA * 0.4f),
                color.copy(alpha = OCR_SCAN_TRAIL_ALPHA),
            )
        } else {
            listOf(
                color.copy(alpha = OCR_SCAN_TRAIL_ALPHA),
                color.copy(alpha = OCR_SCAN_TRAIL_ALPHA * 0.4f),
                color.copy(alpha = 0f),
            )
        }
        // Feathered with a destination-out pass so the wake's own left and right ends dissolve too.
        val feather = (span * 0.2f).coerceIn(1f, 220f)
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(left, trailTop, right, trailBottom), ComposePaint())
            drawRect(
                brush = Brush.verticalGradient(colors = trailColors, startY = trailTop, endY = trailBottom),
                topLeft = Offset(left, trailTop),
                size = Size(span, trailPx),
            )
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Black, Color.Transparent),
                    startX = left,
                    endX = left + feather,
                ),
                topLeft = Offset(left, trailTop),
                size = Size(feather, trailPx),
                blendMode = BlendMode.DstOut,
            )
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color.Black),
                    startX = right - feather,
                    endX = right,
                ),
                topLeft = Offset(right - feather, trailTop),
                size = Size(feather, trailPx),
                blendMode = BlendMode.DstOut,
            )
            canvas.restore()
        }

        // Halo first, then the hairline: light spilling off the beam keeps the core from reading as a ruled line.
        drawLine(
            brush = beamBrush(OCR_SCAN_GLOW_ALPHA),
            start = Offset(left, coreY),
            end = Offset(right, coreY),
            strokeWidth = glowPx,
            cap = StrokeCap.Round,
        )
        drawLine(
            brush = beamBrush(OCR_SCAN_CORE_ALPHA),
            start = Offset(left, coreY),
            end = Offset(right, coreY),
            strokeWidth = corePx,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * Four corner marks, drawn on a canvas rather than as aligned children: the geometry is then a plain
 * arithmetic function of the window size, which keeps a wide window from ever collapsing the marks
 * into a single bar. [inset] is how far the marks sit inside the window, so the picture visibly
 * continues outside them - they read as an aiming aid, never as the edge of what gets recognised.
 */
@Composable
private fun GuideCornerOverlay(
    cornerColor: Color,
    inset: Dp,
    armLength: Dp = 26.dp,
    strokeWidth: Dp = 3.dp,
    cornerRadius: Dp = 14.dp,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val gap = inset.toPx()
        val arm = armLength.toPx()
        val radius = cornerRadius.toPx().coerceAtMost(arm)
        val stroke = strokeWidth.toPx()
        val left = gap
        val top = gap
        val right = size.width - gap
        val bottom = size.height - gap
        // Rounded brackets instead of square elbows: each corner is one stroke - arm, quarter arc, arm -
        // so the join is a curve rather than a cut, and the arm ends read as round caps.
        fun bracket(
            armEndX: Float,
            armEndY: Float,
            cornerX: Float,
            cornerY: Float,
            arcCenterX: Float,
            arcCenterY: Float,
            startAngle: Float,
            sweepAngle: Float,
            otherArmEndX: Float,
            otherArmEndY: Float,
        ) {
            val path = Path().apply {
                moveTo(armEndX, armEndY)
                lineTo(cornerX, cornerY)
                arcTo(
                    rect = Rect(
                        left = arcCenterX - radius,
                        top = arcCenterY - radius,
                        right = arcCenterX + radius,
                        bottom = arcCenterY + radius,
                    ),
                    startAngleDegrees = startAngle,
                    sweepAngleDegrees = sweepAngle,
                    forceMoveTo = false,
                )
                lineTo(otherArmEndX, otherArmEndY)
            }
            drawPath(
                path = path,
                color = cornerColor,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        // top-left
        bracket(left + arm, top, left + radius, top, left + radius, top + radius, 270f, -90f, left, top + arm)
        // top-right
        bracket(right - arm, top, right - radius, top, right - radius, top + radius, 270f, 90f, right, top + arm)
        // bottom-left
        bracket(left + arm, bottom, left + radius, bottom, left + radius, bottom - radius, 90f, 90f, left, bottom - arm)
        // bottom-right
        bracket(right - arm, bottom, right - radius, bottom, right - radius, bottom - radius, 90f, -90f, right, bottom - arm)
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
    glassBackdrop: Backdrop? = null,
    wideContent: Boolean = false,
    compactHeight: Boolean = false,
) {
    val shutterSize = if (compactHeight) 60.dp else 72.3.dp
    val shutterInnerSize = if (compactHeight) 50.dp else 60.9.dp
    val sideButtonSize = if (compactHeight) 46.dp else 48.dp
    Column(
        modifier = modifier
            .then(
                if (wideContent) Modifier.widthIn(max = OcrWideContentMaxWidth) else Modifier,
            )
            .fillMaxWidth()
            .appPageHorizontalInsets()
            .padding(horizontal = if (compactHeight) 24.dp else OcrControlsSideInset)
            .padding(
                top = if (compactHeight) 10.dp else 10.dp,
                bottom = if (compactHeight) 12.dp else OcrCaptureBottomInset,
            )
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OcrModeSwitch(
            mode = mode,
            onModeChange = onModeChange,
            backdrop = glassBackdrop,
            enabled = !capturing,
            compactHeight = compactHeight,
        )

        if (!cameraGranted) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = appStringResource(R.string.koil_ocr_camera_denied),
                color = MiuixTheme.colorScheme.onSurface,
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

        Spacer(Modifier.height(if (compactHeight) 12.dp else OcrModeRowGap))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumControl(
                albumBusy = albumBusy,
                capturing = capturing,
                buttonSize = sideButtonSize,
                backdrop = glassBackdrop,
                onAlbum = onAlbum,
            )
            Spacer(Modifier.weight(1f))
            if (cameraGranted) {
                ShutterControl(
                    capturing = capturing,
                    cameraBusy = cameraBusy,
                    shutterSize = shutterSize,
                    shutterInnerSize = shutterInnerSize,
                    ringWidth = OcrShutterRingWidth,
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
                // The system camera keeps its shutter centred and pulls the torch in by about 15dp;
                // an offset rather than padding, so the shutter keeps sitting on the exact centre line.
                backdrop = glassBackdrop,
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
    glassBackdrop: Backdrop? = null,
) {
    // Same sizes as the portrait row, because this column is that row rotated 90 degrees.
    val shutterSize = 72.3.dp
    val shutterInnerSize = 60.9.dp
    val sideButtonSize = 48.dp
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
                backdrop = glassBackdrop,
                onToggleTorch = onToggleTorch,
            )
        }

        if (cameraGranted) {
            ShutterControl(
                capturing = capturing,
                cameraBusy = cameraBusy,
                shutterSize = shutterSize,
                shutterInnerSize = shutterInnerSize,
                ringWidth = OcrShutterRingWidth,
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
                backdrop = glassBackdrop,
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
    backdrop: Backdrop? = null,
) {
    if (albumBusy) {
        Box(
            modifier = Modifier.size(buttonSize),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                size = 28.dp,
                strokeWidth = 3.dp,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = if (LocalKOiLDarkTheme.current) {
                        Color.White
                    } else {
                        MiuixTheme.colorScheme.onSurface
                    },
                    backgroundColor = Color.Transparent,
                ),
            )
        }
    } else {
        // The data page's glass capsule ("view details"), only round: same component, same material, same
        // edge and press feedback, with the corner radius set to half the height.
        KOiLGlassCapsule(
            contentPadding = PaddingValues(OcrCircleButtonPadding),
            cornerRadius = buttonSize / 2,
            onClick = { if (!capturing) onAlbum() },
        ) {
            Icon(
                imageVector = KOiLIcons.Photos,
                contentDescription = appStringResource(R.string.koil_ocr_album),
                tint = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.size(OcrCircleButtonIconSize),
            )
        }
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
    // Dark keeps the classic white disc on a white ring. Light tints both from onSurface instead, so the
    // shutter sits in the same tonal family as the album and torch buttons and nothing reads as a bright
    // white hole punched into the page: 8% disc (lands on #E6E6E6 over the light surface) with a 15% ring.
    val isDark = LocalKOiLDarkTheme.current
    val shutterRingColor = if (isDark) {
        Color.White
    } else {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.15f)
    }
    // The spinner replaces the ring, so it cannot share the ring's 15%: an arc that faint is unreadable.
    val shutterSpinnerColor = if (isDark) Color.White else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.45f)
    // The busy disc has to stay a step darker than the idle disc, otherwise the tinted idle disc swallows the
    // dimming cue and the shutter looks unchanged while the camera is working.
    val shutterDiscColor = if (isDark) {
        Color.White
    } else {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    }
    val shutterBusyDiscColor = if (isDark) {
        Color(0xFFE5E5EA)
    } else {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    }
    Box(
        modifier = Modifier.size(shutterSize),
        contentAlignment = Alignment.Center,
    ) {
        if (cameraBusy) {
            // The spinner's ring must be the same weight as the shutter's own ring, otherwise the
            // control visibly changes thickness while the camera is working.
            CircularProgressIndicator(
                size = shutterSize,
                strokeWidth = OcrShutterRingWidth,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = shutterSpinnerColor,
                    backgroundColor = Color.Transparent,
                ),
            )
        } else {
            // Drawn rather than bordered/clipped: a clipped layer and a stroked round-rect both land on
            // half pixels at this size and come out with a visibly stepped edge on black.
            Canvas(modifier = Modifier.matchParentSize()) {
                val ringPx = ringWidth.toPx()
                drawCircle(
                    color = shutterRingColor,
                    radius = size.minDimension / 2f - ringPx / 2f,
                    style = Stroke(width = ringPx),
                )
            }
        }
        Canvas(modifier = Modifier.size(shutterInnerSize)) {
            drawCircle(color = if (cameraBusy) shutterBusyDiscColor else shutterDiscColor)
        }
        // The clip lives on this transparent layer only: clipping the drawing itself cut the ring's
        // anti-aliased edge square, which is what read as stair-stepping on a black surround.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .clickable(enabled = !capturing, onClick = onCapture),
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
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = null,
) {
    if (cameraGranted && torchAvailable) {
        // The same round capsule as the album button; only the tint follows the torch state.
        KOiLGlassCapsule(
            modifier = modifier,
            contentPadding = PaddingValues(OcrCircleButtonPadding),
            cornerRadius = buttonSize / 2,
            onClick = { if (!capturing) onToggleTorch() },
        ) {
            Icon(
                imageVector = KOiLIcons.Flashlight,
                contentDescription = appStringResource(R.string.koil_ocr_flashlight),
                tint = if (torchOn) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.size(OcrCircleButtonIconSize),
            )
        }
    } else {
        Spacer(Modifier.size(buttonSize))
    }
}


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
    // The one line that says where the numbers came from: the ticket's own multiplication when it
    // closed, otherwise a plain warning that the amount was never proved. Neither is optional — an
    // unproven figure the user cannot tell apart from a proven one is the failure this path removes.
    val proofLine = phase.evidence
        ?: appStringResource(R.string.koil_ocr_unverified_amount).takeIf { phase.amountUnverified }
    // Which printed row a chip came from, shown only while the user holds that chip. A wrong pairing
    // is otherwise impossible to explain: two chips can carry the same wording and differ by cents.
    var revealedSource by remember { mutableStateOf<String?>(null) }
    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismissRequest,
        renderInRootScaffold = false,
        title = appStringResource(R.string.koil_ocr_result_title),
        endAction = { OcrRetakeAction(onRetry) },
    ) {
        Column {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                if (dateNotice != null || sessionSummary != null || proofLine != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        dateNotice?.let { OcrInfoHint(it) }
                        proofLine?.let { OcrInfoHint(it) }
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
                if (phase.amountCandidates.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    CandidateLabel(appStringResource(R.string.koil_ocr_candidates))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        phase.amountCandidates.forEach { candidate ->
                            // The chip repeats the wording printed on the receipt, so a wrong
                            // pairing ("discounted receivable 299.00") stays visible instead of
                            // being relabelled into a plausible sounding category.
                            val categoryLabel = amountKindLabel(candidate.kind)
                            val printedLabel = candidate.label?.takeIf { it.isNotBlank() } ?: categoryLabel
                            CandidateChip(
                                text = "$printedLabel ${formatAmount(candidate.amount)}",
                                selected = candidate == phase.selectedAmount,
                                onClick = {
                                    revealedSource = null
                                    onPhaseChange(
                                        phase.copy(
                                            selectedAmount = candidate,
                                            amount = formatAmount(candidate.amount),
                                        )
                                    )
                                },
                                onLongClick = { revealedSource = candidate.sourceLine },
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
                } else {
                    // The option exists either way; hiding it entirely left the user with no way to
                    // learn that a grade can be filled together with the sheet.
                    Spacer(Modifier.height(14.dp))
                    CandidateChip(
                        text = appStringResource(R.string.koil_ocr_use_grade_unread),
                        selected = false,
                        withCheckbox = true,
                        enabled = false,
                        onClick = {},
                    )
                    Spacer(Modifier.height(10.dp))
                    AmountHint(appStringResource(R.string.koil_ocr_grade_missing_hint))
                }
                revealedSource?.let { source ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = appStringResource(R.string.koil_ocr_source_line, source),
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        fontSize = KOiLType.BodySmall,
                        lineHeight = KOiLLineHeight.LineEighteen,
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
                if (phase.candidates.isNotEmpty()) {
                    // Nothing prefilled plus a list of numbers is a dead end without a reason: say why
                    // the field is empty and point at the candidates.
                    if (phase.mileage.isBlank()) {
                        Spacer(Modifier.height(14.dp))
                        AmountHint(appStringResource(R.string.koil_ocr_odometer_low_confidence))
                    }
                    Spacer(Modifier.height(16.dp))
                    CandidateLabel(appStringResource(R.string.koil_ocr_candidates))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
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
    /** Reveals where the value came from; the confirm sheet uses it to explain a surprising pairing. */
    onLongClick: (() -> Unit)? = null,
    /** A disabled chip stays on screen so the option is discoverable, but cannot be toggled. */
    enabled: Boolean = true,
) {
    // The chips sit on the sheet, so their text and hairlines follow the theme: white on the light sheet is
    // what made an unselected candidate read as an empty capsule.
    val onSurface = MiuixTheme.colorScheme.onSurface
    // Selected chips stay secondary: a tinted capsule with primary content, so they never compete
    // with the solid primary action at the bottom of the panel (Miuix secondary emphasis).
    val contentColor = when {
        !enabled -> onSurface.copy(alpha = 0.38f)
        selected -> KOiLColors.Primary
        else -> onSurface
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (selected) KOiLColors.Primary.copy(alpha = 0.20f) else onSurface.copy(alpha = 0.09f),
            )
            .border(
                width = 1.dp,
                color = if (selected) KOiLColors.Primary.copy(alpha = 0.45f) else onSurface.copy(alpha = 0.08f),
                shape = CircleShape,
            )
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onLongClick = onLongClick,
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
                checked = selected,
                onCheckedChange = { onClick() },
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
    val onSurface = MiuixTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(onSurface.copy(alpha = if (LocalKOiLDarkTheme.current) 0.40f else 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(text = text, color = onSurface, fontSize = KOiLType.BodySmall)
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
    val cameraProvider = remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val boundCamera = remember { mutableStateOf<Camera?>(null) }
    // One selector for both streams: preview and still must share the aspect ratio of the camera
    // area, otherwise PreviewView scales one of them up and the user ends up framing a magnified
    // image that the recogniser never sees.
    val resolutionSelector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolutionSelector)
            .setTargetRotation(view.display?.rotation ?: Surface.ROTATION_0)
            .build()
    }

    LaunchedEffect(configuration, imageCapture, view) {
        imageCapture.targetRotation = view.display?.rotation ?: Surface.ROTATION_0
    }

    DisposableEffect(Unit) {
        onDispose {
            boundCamera.value = null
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
                            // The still reaches the recognizer exactly as the sensor produced it.
                            // It used to be centre-cropped to the preview window first, on the
                            // assumption that the two shared an aspect ratio; they do not - a 4:3
                            // still against a tall preview meant roughly two fifths of every
                            // capture was thrown away, and the crop fired on every single shot.
                            val upright = image.toUprightBitmap(rotationDegrees)
                            onCaptured(upright)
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

    AndroidView(
        factory = { previewView },
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(previewView) {
                // Tap where the text is: on a receipt the amount column is rarely dead centre, and
                // one tap is far cheaper than a retake. Buttons live in a sibling layer, so this
                // gesture only covers the preview itself.
                detectTapGestures { offset ->
                    val camera = boundCamera.value ?: return@detectTapGestures
                    requestFocus(camera, previewView, offset.x, offset.y)
                }
            },
    )

    // previewStreamState is the public first-frame signal: PreviewView reports STREAMING once a frame
    // is actually drawn and falls back to IDLE when the session is unbound, so a frame listener (a
    // library-internal API) is not needed on top of it.
    LaunchedEffect(previewView, lifecycleOwner) {
        previewView.previewStreamState.observe(lifecycleOwner) { state ->
            onStreamStateChanged(state == PreviewView.StreamState.STREAMING)
        }
    }

    LaunchedEffect(configuration) {
        try {
            val provider = withContext(Dispatchers.IO) {
                ProcessCameraProvider.getInstance(context).get()
            }
            cameraProvider.value = provider
            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
            provider.unbindAll()
            awaitPreviewLayout(previewView)
            // No view port: the still is cropped to the preview window afterwards instead. A view port
            // is read once at bind time, so any later layout change silently desynchronises the still
            // from what the user sees.
            val useCaseGroup = UseCaseGroup.Builder()
                .addUseCase(preview)
                .addUseCase(imageCapture)
                .build()
            val camera = provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                useCaseGroup,
            )
            onCameraReady(camera, camera.cameraInfo.hasFlashUnit())
            boundCamera.value = camera
            // Ask for one focus pass as soon as the preview is up, on the centre of the scan area.
            // The camera would otherwise only start hunting when the user is already lining up the
            // receipt, which is exactly when a slow lens costs a retake.
            requestFocus(
                camera,
                previewView,
                previewView.width / 2f,
                previewView.height / 2f,
            )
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
 * Runs one autofocus pass around [x],[y] in preview coordinates.
 *
 * Exposure is metered at the same point because a receipt shot close to the lens is usually brighter
 * than the rest of the frame; focusing alone would leave the text in the wrong exposure. The request
 * expires on its own so the camera returns to continuous autofocus afterwards.
 */
private fun requestFocus(camera: Camera, previewView: PreviewView, x: Float, y: Float) {
    if (previewView.width <= 0 || previewView.height <= 0) return
    if (x !in 0f..previewView.width.toFloat()) return
    if (y !in 0f..previewView.height.toFloat()) return
    val point = previewView.meteringPointFactory.createPoint(x, y)
    val action = FocusMeteringAction.Builder(
        point,
        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
    )
        .setAutoCancelDuration(FOCUS_AUTO_CANCEL_SECONDS, TimeUnit.SECONDS)
        .build()
    try {
        camera.cameraControl.startFocusAndMetering(action)
    } catch (error: Exception) {
        // A lost focus request must never break the scan page: the camera keeps its own
        // continuous autofocus and the shot is still taken.
        Log.w(OCR_TAG, "focus request failed", error)
    }
}

/**
 * Turns the captured buffer upright, so the bitmap kept for display and OCR matches what the user
 * saw in the preview.
 */
private fun ImageProxy.toUprightBitmap(rotationDegrees: Int): Bitmap {
    // Kept at the size the sensor produced: the preview covers exactly the captured window, so the
    // still holds nothing but what the user framed and shrinking it would cost text height for no
    // gain. [OCR_MAX_IMAGE_DIMENSION] only clips captures far above the 12 MP this app ever asks for.
    return toBitmap()
        .scaledToLongEdge(OCR_MAX_IMAGE_DIMENSION)
        .rotateTo(rotationDegrees.toFloat())
}

/**
 * Turns a bitmap upright by [degrees], the one geometry step both the camera and the album path take.
 *
 * Shared on purpose: the two paths used to build their own rotation matrices, so a fix to one could
 * leave the other feeding the recognizer a sideways frame.
 */
private fun Bitmap.rotateTo(degrees: Float): Bitmap {
    if (degrees == 0f) return this
    val matrix = Matrix().apply { postRotate(degrees) }
    val upright = Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    if (upright != this) recycle()
    return upright
}

/**
 * A small copy of this bitmap for the confirm sheet, or this bitmap itself when it is already small.
 *
 * The recognizer now works on the native capture, so display must not borrow that object: a 12 MP
 * ARGB texture is 48 MB on screen for a preview a few hundred dp wide, and the glass layer that
 * samples it would pay the same cost.
 */
private fun Bitmap.displayCopy(maxDimension: Int): Bitmap {
    val longest = maxOf(width, height)
    if (longest <= maxDimension) return this
    val scale = maxDimension.toFloat() / longest
    return Bitmap.createScaledBitmap(
        this,
        (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1),
        true,
    )
}

/**
 * Rescales so the long edge lands exactly on [maxDimension], keeping the aspect ratio.
 *
 * Dropping whole halves instead would round a 4000 px capture down to 2000 px no matter whether the
 * cap says 2048 or 4096, which makes the cap look ineffective on the phones that need it most.
 */
private fun Bitmap.scaledToLongEdge(maxDimension: Int): Bitmap {
    val longest = maxOf(width, height)
    if (longest <= maxDimension) return this
    val scale = maxDimension.toFloat() / longest
    val scaled = Bitmap.createScaledBitmap(
        this,
        (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1),
        true,
    )
    if (scaled != this) recycle()
    return scaled
}

/**
 * What one recognition pass produced, plus what a later pass would have to beat.
 *
 * Both values come from [OcrRetryPolicy] so the dialog never decides on its own whether a sheet that
 * came back empty is worth another pass.
 */
private class OcrPass(
    val phase: OcrPhase,
    val needsRetry: Boolean,
    val score: Int,
)

private suspend fun processBitmap(
    engine: ChineseOcrEngine,
    bitmap: Bitmap,
    rotationDegrees: Int,
    mode: OcrMode,
    today: String,
    previousMileage: Double?,
    stringContext: Context,
): OcrPhase = withContext(Dispatchers.Default) {
    val firstText = engine.recognize(bitmap, rotationDegrees)
    val first = parseOcrPass(firstText, mode, today, previousMileage, stringContext)
    Log.d(OCR_TAG, "pass 1: chars=${firstText.length} score=${first.score} retry=${first.needsRetry}")
    if (!first.needsRetry) return@withContext first.phase

    // Thin, low-contrast thermal print - and the glare a folded ticket throws across its amount
    // column - can leave the sheet empty while the characters are still on the frame. One more pass
    // on a contrast-normalised copy costs half a second and only when the first pass came back short;
    // it replaces the first result only by scoring higher, so it can never make a good read worse.
    val enhancedText = engine.recognizeEnhanced(bitmap, rotationDegrees)
    if (enhancedText == null) return@withContext first.phase
    val second = parseOcrPass(enhancedText, mode, today, previousMileage, stringContext)
    Log.d(OCR_TAG, "pass 2: chars=${enhancedText.length} score=${second.score}")
    if (second.score > first.score) second.phase else first.phase
}

private fun parseOcrPass(
    raw: String,
    mode: OcrMode,
    today: String,
    previousMileage: Double?,
    stringContext: Context,
): OcrPass {
    val documentType = OcrDocumentClassifier.classify(raw)
    return when (mode) {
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
                    evidence = result.verified?.evidence(),
                    amountUnverified = result.amountUnverified,
                )
            } else {
                null
            }
            val phase = when {
                // A cluster frame must never be confirmed as a receipt, even when the receipt parser
                // found something it likes: the consumption figure "7.2 L/100KM" was accepted as a
                // fuelling volume and the sheet opened with 7.2 litres filled in. The mode prompt
                // therefore outranks the confirmation instead of following it.
                documentType == OcrDocumentClassifier.DocumentType.ODOMETER -> OcrPhase.Error(
                    OcrErrorKind.MODE_MISMATCH,
                    stringContext.getString(R.string.koil_ocr_mismatch_odometer_message),
                    OcrMode.ODOMETER,
                )
                date != null && (
                    dateKind == OcrReceiptDateKind.PAST ||
                        dateKind == OcrReceiptDateKind.FUTURE
                    ) -> OcrPhase.DateMismatch(
                    date = date,
                    future = dateKind == OcrReceiptDateKind.FUTURE,
                    receipt = confirmation,
                )
                confirmation != null -> confirmation
                else -> OcrPhase.Error(
                    OcrErrorKind.NO_RESULT,
                    stringContext.getString(R.string.koil_ocr_no_result_receipt_mode),
                )
            }
            OcrPass(
                phase = phase,
                needsRetry = OcrRetryPolicy.receiptNeedsRetry(result),
                score = OcrRetryPolicy.receiptScore(result),
            )
        }

        OcrMode.ODOMETER -> {
            val result = OdometerParser.parse(raw, previousMileage)
            val best = result.best
            val phase = when {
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
                    val confident = best.confidence >= ODOMETER_PREFILL_CONFIDENCE
                    OcrPhase.OdometerConfirm(
                        mileage = if (confident) formatNumber(best.mileage) else "",
                        candidates = result.candidates,
                        selected = best.takeIf { confident },
                    )
                }
            }
            OcrPass(
                phase = phase,
                needsRetry = OcrRetryPolicy.odometerNeedsRetry(result),
                score = OcrRetryPolicy.odometerScore(result),
            )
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
     * One pass over the frame as shot.
     *
     * The only retry lives one level up in [processBitmap], driven by [OcrRetryPolicy]: a frame whose
     * fields came back missing is re-read once on a contrast-normalised copy. Keeping a second,
     * brightness-only retry here as well meant a dark instrument cluster could cost three passes.
     */
    suspend fun recognize(bitmap: Bitmap, rotationDegrees: Int): String =
        recognizeOnce(bitmap, rotationDegrees)

    /**
     * One pass over a copy whose contrast has been stretched to the frame's own luminance range, then
     * reduced to [ENHANCED_MAX_DIMENSION].
     *
     * A thermal receipt is thin grey print on grey paper, and a folded one throws a bright band right
     * across its amount column: both leave the raw frame readable to the eye and nearly invisible to
     * the recognizer. Stretching the range the frame actually uses costs a histogram over a 256 px
     * copy, turns the paper white and the print black, and adds no invented detail - the mapping is
     * linear and monotone, so a digit that was there is still in the same place afterwards.
     *
     * The reduction is what answers a photographed screen: the panel's pixel grid beats against the
     * sensor and prints a rippled texture over every glyph, and averaging it away is the only thing
     * that helps at the pixel level. A 2048 px long edge still leaves a printed line several times
     * taller than the recognizer needs, so nothing readable is lost with the grid.
     *
     * @return null when the copy cannot be built, so the caller keeps the first pass.
     */
    suspend fun recognizeEnhanced(bitmap: Bitmap, rotationDegrees: Int): String? {
        val normalised = bitmap.enhancedCopy() ?: return null
        return try {
            recognizeOnce(normalised, rotationDegrees)
        } finally {
            if (!normalised.isRecycled) normalised.recycle()
        }
    }

    private suspend fun recognizeOnce(bitmap: Bitmap, rotationDegrees: Int): String =
        suspendCancellableCoroutine { continuation ->
            recognizer.process(InputImage.fromBitmap(bitmap, rotationDegrees))
            .addOnSuccessListener { result ->
                if (continuation.isActive) continuation.resume(result.layoutText())
            }
            .addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
    }

    /**
     * ML Kit reports every line with its position. Returning the flat text throws that away and
     * splits a printed row into a label line and an amount line, so the same photo can pair them
     * differently on two runs. Rebuilding the rows first makes the pairing depend on the layout,
     * not on the recognizer's emission order.
     */
    private fun Text.layoutText(): String {
        val boxes = textBlocks.flatMap { block ->
            block.lines.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                OcrLineBox(line.text, box.left, box.top, box.right, box.bottom)
            }
        }
        return if (boxes.isEmpty()) text else OcrTextLayout.rowsText(boxes)
    }

    /** The enhanced retry image: greyscale stretched from the frame's 2nd to its 98th luminance
     * percentile, then reduced to [ENHANCED_MAX_DIMENSION].
     *
     * Percentiles instead of min and max so a single blown highlight or a black corner cannot flatten
     * the whole ticket; the floor on the range keeps a nearly uniform frame from being amplified into
     * noise. The reduction doubles as the anti-moiré step: a photographed screen prints its pixel grid
     * over every glyph, and averaging the frame down is what removes it.
     *
     * The cap therefore stays above the height of the smallest digit that has to survive, not below
     * it. At 2048 a 4000 px cluster frame lost half its text height, so a dark instrument panel - the
     * one place where the lettering is already tiny - was retried on an image with the digits cut to
     * half. 3072 keeps a real downscale for the moiré while leaving the text its height.
     */
    private fun Bitmap.enhancedCopy(): Bitmap? = runCatching {
        val (low, high) = luminancePercentiles() ?: return@runCatching null
        val range = (high - low).coerceAtLeast(MIN_LUMA_RANGE)
        val scale = 255f / range
        val offset = -low * scale
        val matrix = ColorMatrix(
            floatArrayOf(
                LUMA_R * scale, LUMA_G * scale, LUMA_B * scale, 0f, offset,
                LUMA_R * scale, LUMA_G * scale, LUMA_B * scale, 0f, offset,
                LUMA_R * scale, LUMA_G * scale, LUMA_B * scale, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        Canvas(out).drawBitmap(this, 0f, 0f, paint)
        // [scaledToLongEdge] recycles its receiver when it builds a new bitmap, and [out] is ours.
        out.scaledToLongEdge(ENHANCED_MAX_DIMENSION)
    }.getOrNull()

    /** The 2nd and 98th luminance percentile, read from a small copy so the pass stays cheap. */
    private fun Bitmap.luminancePercentiles(): Pair<Float, Float>? {
        val longest = maxOf(width, height)
        if (longest <= 0) return null
        val sample = if (longest <= HISTOGRAM_EDGE) {
            this
        } else {
            val scale = HISTOGRAM_EDGE.toFloat() / longest
            Bitmap.createScaledBitmap(
                this,
                (width * scale).roundToInt().coerceAtLeast(1),
                (height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        }
        val pixels = IntArray(sample.width * sample.height)
        sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)
        if (sample !== this) sample.recycle()
        if (pixels.isEmpty()) return null

        val histogram = IntArray(HISTOGRAM_BINS)
        pixels.forEach { pixel ->
            val luma = (LUMA_R * ((pixel shr 16) and 0xFF) +
                LUMA_G * ((pixel shr 8) and 0xFF) +
                LUMA_B * (pixel and 0xFF)).toInt().coerceIn(0, 255)
            histogram[luma]++
        }
        val total = pixels.size
        val lowTarget = (total * 0.02f).toInt()
        val highTarget = (total * 0.98f).toInt()
        var running = 0
        var low = 0
        var high = 255
        var lowFound = false
        for (bin in histogram.indices) {
            running += histogram[bin]
            if (!lowFound && running >= lowTarget) {
                low = bin
                lowFound = true
            }
            if (running >= highTarget) {
                high = bin
                break
            }
        }
        return low.toFloat() to high.toFloat()
    }

    private companion object {
        const val ENHANCED_MAX_DIMENSION = 3072
        const val HISTOGRAM_EDGE = 256
        const val HISTOGRAM_BINS = 256
        const val MIN_LUMA_RANGE = 32f
        const val LUMA_R = 0.299f
        const val LUMA_G = 0.587f
        const val LUMA_B = 0.114f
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

    // Halve only as far as the source stays above the cap, so the decode never lands far below it;
    // the exact rescale afterwards puts the long edge on the cap instead of on a power of two.
    var sample = 1
    val maxDimension = OCR_MAX_IMAGE_DIMENSION
    while (
        maxOf(bounds.outWidth / (sample * 2), bounds.outHeight / (sample * 2)) >= maxDimension &&
        bounds.outWidth > 0 &&
        bounds.outHeight > 0
    ) {
        sample *= 2
    }

    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = openPixels()?.use {
        BitmapFactory.decodeStream(it, null, options)
    } ?: return null
    val bounded = decoded.scaledToLongEdge(maxDimension)

    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    return bounded.rotateTo(degrees)
}
