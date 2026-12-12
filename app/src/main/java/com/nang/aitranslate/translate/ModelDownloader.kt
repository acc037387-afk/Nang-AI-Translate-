package com.nang.aitranslate.translate

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the optional on-device LLM (Gemma 3 270M, q8, MediaPipe `.task` bundle).
 *
 * This is the only network operation in the whole app, it is user-initiated, and it
 * happens exactly once. Afterwards the model lives in the app's private storage and
 * the app never touches the network again.
 *
 * Supports HTTP range resume so a dropped connection on mobile data does not restart
 * a ~270 MB download.
 */
object ModelDownloader {

    const val GEMMA_270M_URL =
        "https://huggingface.co/litert-community/gemma-3-270m-it/resolve/main/gemma3-270m-it-q8.task"

    const val GEMMA_270M_NAME = "gemma3-270m-it-q8.task"

    fun modelDir(ctx: Context): File =
        File(ctx.filesDir, "models").apply { if (!exists()) mkdirs() }

    fun modelFile(ctx: Context): File = File(modelDir(ctx), GEMMA_270M_NAME)

    fun isModelPresent(ctx: Context): Boolean {
        val f = modelFile(ctx)
        return f.exists() && f.length() > 50L * 1024 * 1024
    }

    fun modelSizeBytes(ctx: Context): Long = modelFile(ctx).let { if (it.exists()) it.length() else 0L }

    /**
     * @param onProgress fraction 0f..1f, or -1f when the server does not report a size.
     */
    suspend fun download(
        ctx: Context,
        url: String = GEMMA_270M_URL,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val target = File(modelDir(ctx), GEMMA_270M_NAME)
        val part = File(modelDir(ctx), "$GEMMA_270M_NAME.part")
        if (target.exists() && target.length() > 50L * 1024 * 1024) return@withContext target

        var existing = if (part.exists()) part.length() else 0L
        var attempt = 0
        while (attempt < 4) {
            attempt++
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "NangAITranslate/1.0")
                    if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
                }
                conn.connect()
                val code = conn.responseCode
                if (code !in 200..299) {
                    if (code == 416) { // already complete
                        conn.disconnect()
                        break
                    }
                    conn.disconnect()
                    if (code == 403 || code == 401) throw IllegalStateException("Máy chủ từ chối tải (HTTP $code)")
                    continue
                }
                val total = conn.contentLengthLong.let { if (it > 0) it + existing else -1L }
                val raf = RandomAccessFile(part, "rw")
                raf.seek(existing)
                conn.inputStream.use { input ->
                    val buf = ByteArray(256 * 1024)
                    var read: Int
                    var written = existing
                    while (input.read(buf).also { read = it } > 0) {
                        raf.write(buf, 0, read)
                        written += read
                        if (total > 0) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                        else onProgress(-1f)
                    }
                }
                raf.close()
                conn.disconnect()
                existing = part.length()
                break
            } catch (t: Throwable) {
                if (attempt >= 4) throw t
                existing = if (part.exists()) part.length() else 0L
                Thread.sleep(1200L * attempt)
            }
        }

        if (part.exists() && part.length() > 50L * 1024 * 1024) {
            if (target.exists()) target.delete()
            part.renameTo(target)
            onProgress(1f)
            target
        } else {
            throw IllegalStateException("Tải mô hình thất bại")
        }
    }

    fun deleteModel(ctx: Context) {
        runCatching { modelFile(ctx).delete() }
        runCatching { File(modelDir(ctx), "$GEMMA_270M_NAME.part").delete() }
    }
}
