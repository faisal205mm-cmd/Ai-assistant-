package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NovaCyan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_ICON_PX = 144

private object AppIconMemoryCache {
    private val cache = LruCache<String, ImageBitmap>(180)

    fun get(packageName: String): ImageBitmap? = cache.get(packageName)

    fun put(packageName: String, bitmap: ImageBitmap) {
        cache.put(packageName, bitmap)
    }
}

private fun drawableToBitmap(drawable: Drawable, targetPx: Int): Bitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null &&
        drawable.bitmap.width in 1..targetPx && drawable.bitmap.height in 1..targetPx
    ) {
        return drawable.bitmap
    }
    val w = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(targetPx) ?: targetPx
    val h = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(targetPx) ?: targetPx
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
}

private suspend fun loadAppIcon(context: Context, packageName: String): ImageBitmap? =
    withContext(Dispatchers.IO) {
        AppIconMemoryCache.get(packageName)?.let { return@withContext it }
        try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val imageBitmap = drawableToBitmap(drawable, MAX_ICON_PX).asImageBitmap()
            AppIconMemoryCache.put(packageName, imageBitmap)
            imageBitmap
        } catch (_: Exception) {
            null
        }
    }

/**
 * Loads and caches the real launcher icon of any installed Android app asynchronously.
 * Falls back cleanly to a letter badge if an icon cannot be loaded.
 */
@Composable
fun AppIconImage(
    packageName: String,
    appName: String,
    size: Dp = 40.dp,
    cornerRadius: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var iconBitmap by remember(packageName) { mutableStateOf(AppIconMemoryCache.get(packageName)) }

    LaunchedEffect(packageName) {
        if (iconBitmap == null) {
            iconBitmap = loadAppIcon(context.applicationContext, packageName)
        }
    }

    val shape = RoundedCornerShape(cornerRadius)
    val loaded = iconBitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = "$appName icon",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(ElectricViolet.copy(alpha = 0.25f))
        ) {
            Text(
                text = appName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = NovaCyan
            )
        }
    }
}
