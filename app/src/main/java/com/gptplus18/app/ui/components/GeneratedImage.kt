package com.gptplus18.app.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.LaunchedEffect
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

sealed interface GeneratedImageState {
    val aspect: Float
    data class Pending(val label: String = "عم أرسم الصورة...", override val aspect: Float = 1f, val startedAt: Long = 0L) : GeneratedImageState
    data class Ready(val url: String, override val aspect: Float = 1f) : GeneratedImageState
    data class Error(val message: String = "ما قدرت أرسم الصورة", override val aspect: Float = 1f) : GeneratedImageState
}

fun aspectOf(width: Int?, height: Int?): Float =
    if (width != null && height != null && width > 0 && height > 0) width.toFloat() / height.toFloat() else 1f

@Composable
fun GeneratedImageCard(
    state: GeneratedImageState,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    onEdit: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showViewer by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)

    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(state.aspect.coerceIn(0.5f, 2f)).clip(shape)) {
            Crossfade(targetState = state, animationSpec = tween(300), label = "genImage") { s ->
                when (s) {
                    is GeneratedImageState.Pending -> ImageLoadingBox(s.startedAt)
                    is GeneratedImageState.Error -> ErrorBox(s.message, onRetry)
                    is GeneratedImageState.Ready -> SubcomposeAsyncImage(
                        model = ImageRequest.Builder(context).data(s.url).crossfade(300).build(),
                        contentDescription = "صورة مولّدة",
                        contentScale = ContentScale.Crop,
                        loading = { val t = remember { System.currentTimeMillis() }; ImageLoadingBox(t) },
                        error = { ErrorBox("تعذّر تحميل الصورة", onRetry) },
                        modifier = Modifier.fillMaxSize().pointerInput(s.url) { detectTapGestures(onTap = { showViewer = true }) },
                    )
                }
            }
        }

        if (state is GeneratedImageState.Ready) {
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ActionIcon(Icons.Filled.Download, "حفظ") {
                    scope.launch {
                        val ok = saveImageToGallery(context, state.url)
                        toast(context, if (ok) "انحفظت بالمعرض ✅" else "ما قدرت أحفظها")
                    }
                }
                ActionIcon(Icons.Filled.Share, "مشاركة") { scope.launch { shareImage(context, state.url) } }
                if (onRegenerate != null) ActionIcon(Icons.Filled.Refresh, "إعادة توليد") { onRegenerate() }
                if (onEdit != null) ActionIcon(Icons.Filled.Edit, "تعديل") { onEdit(state.url) }
            }
        }
    }

    if (showViewer && state is GeneratedImageState.Ready) {
        ImageViewerDialog(
            url = state.url,
            onDismiss = { showViewer = false },
            onSave = {
                scope.launch {
                    val ok = saveImageToGallery(context, state.url)
                    toast(context, if (ok) "انحفظت بالمعرض ✅" else "ما قدرت أحفظها")
                }
            },
            onShare = { scope.launch { shareImage(context, state.url) } },
        )
    }
}

@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, contentDescription = desc, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ImageLoadingBox(startedAt: Long) {
    var progress by remember { mutableStateOf(0) }
    LaunchedEffect(startedAt) {
        while (progress < 99) {
            kotlinx.coroutines.delay(200)
            val elapsed = System.currentTimeMillis() - startedAt
            progress = (elapsed / 150).toInt().coerceIn(1, 99)
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ShimmerBox(Modifier.fillMaxSize())
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val transition = rememberInfiniteTransition(label = "dots")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 0 until 3) {
                    val alpha by transition.animateFloat(
                        initialValue = 0.2f, targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(600, delayMillis = i * 200),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "dotAlpha"
                    )
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha))
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "نرسم ملامحها... $progress%",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ErrorBox(message: String, onRetry: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
        Text(message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        if (onRetry != null) TextButton(onClick = onRetry) { Text("إعادة المحاولة") }
    }
}

@Composable
private fun ShimmerBox(modifier: Modifier = Modifier) {
    val base = MaterialTheme.colorScheme.surfaceVariant
    val highlight = lerp(base, MaterialTheme.colorScheme.onSurface, 0.14f)
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(initialValue = -1f, targetValue = 2f, animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "shimmerProgress")
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(colors = listOf(base, highlight, base), start = Offset(w * progress, 0f), end = Offset(w * progress + w * 0.6f, 0f))))
    }
}

@Composable
fun ImageViewerDialog(url: String, onDismiss: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context).data(url).crossfade(200).build(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                loading = { val t = remember { System.currentTimeMillis() }; ImageLoadingBox(t) },
                modifier = Modifier.fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f }) }
                    .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ -> scale = (scale * zoom).coerceIn(1f, 5f); offset = if (scale <= 1f) Offset.Zero else offset + pan } }
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            )
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                ViewerButton(Icons.Filled.Close, "إغلاق", onDismiss)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ViewerButton(Icons.Filled.Download, "حفظ", onSave)
                    ViewerButton(Icons.Filled.Share, "مشاركة", onShare)
                }
            }
        }
    }
}

@Composable
private fun ViewerButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))) {
        Icon(icon, contentDescription = desc, tint = Color.White)
    }
}

private fun toast(context: Context, msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

private suspend fun downloadBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.connectTimeout = 15_000
    conn.readTimeout = 30_000
    try { conn.inputStream.use { it.readBytes() } } finally { conn.disconnect() }
}

private fun sniff(b: ByteArray): Pair<String, String> = when {
    b.size > 4 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png" to "image/png"
    b.size > 12 && b[0] == 'R'.code.toByte() && b[8] == 'W'.code.toByte() -> "webp" to "image/webp"
    else -> "jpg" to "image/jpeg"
}

suspend fun saveImageToGallery(context: Context, url: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val bytes = downloadBytes(url)
        val (ext, mime) = sniff(bytes)
        val name = "GPT18_${System.currentTimeMillis()}.$ext"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/GPT+18")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert failed")
            resolver.openOutputStream(uri)!!.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "GPT+18").apply { mkdirs() }
            val f = File(dir, name)
            f.writeBytes(bytes)
            MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath), arrayOf(mime), null)
        }
        true
    }.getOrDefault(false)
}

suspend fun shareImage(context: Context, url: String) {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = downloadBytes(url)
            val (ext, _) = sniff(bytes)
            val dir = File(context.cacheDir, "shared_images").apply { mkdirs() }
            val f = File(dir, "image_${System.currentTimeMillis()}.$ext")
            f.writeBytes(bytes)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
        }.getOrNull()
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        if (uri != null) {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
    }
    context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
