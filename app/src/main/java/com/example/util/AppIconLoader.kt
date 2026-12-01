package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

class AppIconLoader(private val context: Context) {

    private val memoryCache = LruCache<String, ImageBitmap>(150)
    private val cacheDir: File by lazy {
        File(context.cacheDir, "app_icons").apply {
            if (!exists()) mkdirs()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(4)

    private fun cacheKey(packageName: String, lastUpdateTime: Long): String {
        return "${packageName}_$lastUpdateTime"
    }

    fun getFromMemory(packageName: String, lastUpdateTime: Long): ImageBitmap? {
        return memoryCache.get(cacheKey(packageName, lastUpdateTime))
    }

    suspend fun loadIcon(packageName: String, lastUpdateTime: Long): ImageBitmap? {
        val key = cacheKey(packageName, lastUpdateTime)
        memoryCache.get(key)?.let { return it }

        return withContext(iconDispatcher) {
            memoryCache.get(key)?.let { return@withContext it }

            val safeName = packageName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val iconFile = File(cacheDir, "${safeName}_$lastUpdateTime.png")

            // 1. Try disk cache first
            if (iconFile.exists() && iconFile.length() > 0L) {
                val decoded = runCatching {
                    BitmapFactory.decodeFile(iconFile.absolutePath)?.asImageBitmap()
                }.getOrNull()
                if (decoded != null) {
                    memoryCache.put(key, decoded)
                    return@withContext decoded
                }
            }

            // 2. Fallback to PackageManager and persist to disk cache
            val bitmap = runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                drawable.toBitmap(width = 96, height = 96, config = Bitmap.Config.ARGB_8888)
            }.getOrNull() ?: return@withContext null

            runCatching {
                FileOutputStream(iconFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
                }
            }

            val imageBitmap = bitmap.asImageBitmap()
            memoryCache.put(key, imageBitmap)
            imageBitmap
        }
    }
}
