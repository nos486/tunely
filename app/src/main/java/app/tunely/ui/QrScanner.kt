package app.tunely.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

/** Shows what the camera sees, and gives the text of each QR code in it, or why there is no picture. Tests put their own here. */
internal var qrCamera: @Composable (onText: (String) -> Unit, onProblem: (String) -> Unit) -> Unit = { onText, onProblem -> CameraView(onText, onProblem) }

private fun mayUseCamera(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * Reads a QR code with the camera, over the whole screen. [onCode] takes the text and returns null, which
 * closes this, or says what is wrong with it, and then the camera goes on looking for another code.
 */
@Composable
fun QrScanner(hint: String, onDismiss: () -> Unit, onCode: (String) -> String?) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    var allowed by remember { mutableStateOf(mayUseCamera(ctx)) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        asked = true
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    // Back from Android's settings, where it may have been allowed.
    LifecycleResumeEffect(Unit) {
        allowed = mayUseCamera(ctx)
        onPauseOrDispose {}
    }

    var problem by remember { mutableStateOf<String?>(null) }
    var noCamera by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }

    fun take(text: String) {
        // The camera sees the same code many times a second.
        if (done || text == refused) return
        val wrong = onCode(text)
        if (wrong == null) {
            done = true
            onDismiss()
        } else {
            refused = text
            problem = wrong
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = { DsTopBar(title = "Scan a QR code", onClose = onDismiss) },
        ) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).padding(horizontal = Ds.screen, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val stop = noCamera
                if (allowed && stop == null) {
                    Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(Ds.radiusM)), contentAlignment = Alignment.Center) {
                        qrCamera({ take(it) }, { noCamera = it })
                        Box(Modifier.fillMaxWidth(0.7f).widthIn(max = 320.dp).aspectRatio(1f).border(3.dp, Color.White, RoundedCornerShape(20.dp)))
                    }
                    problem?.let { Note(it, Tone.Bad) } ?: Muted(hint)
                } else Column(
                    Modifier.weight(1f).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                ) {
                    Icon(TnIcons.Qr, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(if (stop == null) "Tunely needs the camera to scan" else "No picture from the camera", fontWeight = FontWeight.SemiBold, fontSize = Ds.textTitle)
                    Muted(stop ?: "It is used only while this page is open, and no picture is kept.")
                    if (stop == null) PrimaryButton(onClick = {
                        // After it was refused twice Android no longer asks, and only its settings are left.
                        if (asked && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false)
                            SystemChecks.tryStart(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
                        else ask.launch(Manifest.permission.CAMERA)
                    }, modifier = Modifier.padding(top = 8.dp)) { Text("Allow the camera") }
                }
            }
        }
    }
}

@Composable
private fun CameraView(onText: (String) -> Unit, onProblem: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val text by rememberUpdatedState(onText)
    val fail by rememberUpdatedState(onProblem)
    // A SurfaceView, the other mode, is drawn behind the window of a dialog.
    val view = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    AndroidView({ view }, Modifier.fillMaxSize())

    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(ctx)
        val worker = Executors.newSingleThreadExecutor()
        var gone = false
        var stop = {}
        val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            // Links with keys in them make dense codes, too fine for the usual 640 by 480.
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build(),
            )
            .build()
        val code = QrCode()
        analysis.setAnalyzer(worker) { image ->
            val found = image.use { read(code, it) }
            if (found != null) main.execute { if (!gone) text(found) }
        }
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            if (gone) return@addListener
            try {
                val cameras = future.get()
                val which = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA).firstOrNull { cameras.hasCamera(it) }
                if (which == null) fail("This device has no camera.")
                else {
                    cameras.bindToLifecycle(owner, which, preview, analysis)
                    stop = { cameras.unbind(preview, analysis) }
                }
            } catch (_: Exception) {
                fail("The camera could not be opened. Another app may be using it.")
            }
        }, main)
        onDispose {
            gone = true
            stop()
            analysis.clearAnalyzer()
            worker.shutdown()
        }
    }
}

private fun read(code: QrCode, image: ImageProxy): String? {
    val plane = image.planes[0]
    // The last row can end where the picture does, short of the stride.
    val luma = ByteArray(plane.rowStride * image.height)
    plane.buffer.run { get(luma, 0, minOf(remaining(), luma.size)) }
    return code.read(luma, plane.rowStride, image.width, image.height)
}
