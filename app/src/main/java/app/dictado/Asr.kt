package app.dictado

import android.content.Context
import java.io.File
import java.util.concurrent.Executors

/** tinyasr wrapper. Every native call runs on [thread], the one thread pinned to the big cores. */
object Asr {
    const val LANG = "es"
    // Stored as .gz in src/main/assets; the Android build un-gzips them into the APK.
    private const val ASR_ASSET = "en-es-it-pt.tzf"
    private const val VAD_ASSET = "silero_vad.onnx"

    val thread = Executors.newSingleThreadExecutor { Thread(it, "tinyasr").apply { priority = Thread.MAX_PRIORITY } }

    @Volatile var models = 0L; private set
    @Volatile var chunkMs = 0; private set

    init { System.loadLibrary("dictado") }

    /** Unpacks the models on first run and loads them. Call on [thread]. */
    fun ensureLoaded(ctx: Context) {
        if (models != 0L) return
        val asr = unpack(ctx, ASR_ASSET)
        val vad = unpack(ctx, VAD_ASSET)
        val t0 = System.nanoTime()
        models = nativeLoad(asr.path, vad.path)
        android.util.Log.i("Dictado", "model loaded in ${(System.nanoTime() - t0) / 1_000_000} ms")
        chunkMs = nativeChunkMs(models)
    }

    private fun unpack(ctx: Context, asset: String): File {
        val out = File(ctx.noBackupFilesDir, asset)
        if (out.exists()) return out
        val tmp = File(out.path + ".tmp")
        ctx.assets.open(asset).use { input ->
            tmp.outputStream().use { input.copyTo(it, 1 shl 16) }
        }
        tmp.renameTo(out)
        return out
    }

    @JvmStatic external fun nativeLoad(asrPath: String, vadPath: String): Long
    @JvmStatic external fun nativeChunkMs(models: Long): Int
    @JvmStatic external fun nativeSessionNew(models: Long, lang: String): Long
    @JvmStatic external fun nativePush(session: Long, pcm: FloatArray, n: Int): String?
    @JvmStatic external fun nativeFinish(session: Long): String?
    @JvmStatic external fun nativeSessionFree(session: Long)
}
