package com.darcooper.kite.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** What the releases repo says is the newest build. */
@Serializable
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String = "",
    /** File name of the APK, next to version.json. */
    val apk: String = "kite.apk",
    val sha256: String = "",
    val sizeBytes: Long = 0,
    val notes: String = "",
)

/**
 * Updates from a public GitHub repo that holds only the built app. The app can download and
 * hand over a new build, but Android always shows its own "Update?" prompt: an app installed
 * outside the Play Store cannot update itself silently.
 */
object Updater {
    const val BASE = "https://raw.githubusercontent.com/darcooper20/kitesurfing/releases/"
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): UpdateInfo = json.decodeFromString(UpdateInfo.serializer(), body)

    fun isNewer(info: UpdateInfo, installedCode: Long): Boolean = info.versionCode > installedCode

    fun installedCode(ctx: Context): Long =
        androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))

    /** The newest build there is. GitHub can hand out a copy up to five minutes old, whatever is added to the address. */
    suspend fun check(base: String = BASE): UpdateInfo = withContext(Dispatchers.IO) { parse(httpGet(base + "version.json", 15_000)) }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Downloads the newest build there is. [known] can be from days ago, and a newer build replaces the file it was about. */
    suspend fun fetchNewest(ctx: Context, known: UpdateInfo, base: String = BASE, onProgress: (Int) -> Unit): Pair<UpdateInfo, File> =
        // The one just read first: a build published again under the same number has another checksum. It can also be an old copy, so the higher number counts.
        listOfNotNull(runCatching { check(base) }.getOrNull(), known).maxBy { it.versionCode }.let { it to download(ctx, it, base, onProgress) }

    /** Throws away what was downloaded, once it is installed. */
    fun clear(ctx: Context) { File(ctx.cacheDir, "updates").deleteRecursively() }

    /** Downloads the build, checks it against the published checksum and returns the file. One that is here already is used again. */
    suspend fun download(ctx: Context, info: UpdateInfo, base: String = BASE, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "kite-${info.versionCode}.apk")
        fun fits() = sha256(out).equals(info.sha256, ignoreCase = true)
        // Android does not show its prompt when the app was left during the download, and may first ask to allow installs.
        if (out.exists() && fits()) return@withContext out
        dir.listFiles()?.forEach { it.delete() }
        Net.check(URL(base + info.apk).host)
        val c = URL(base + info.apk).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "KiteApp/0.1 (Android)")
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode} downloading the update")
            val total = if (info.sizeBytes > 0) info.sizeBytes else c.contentLengthLong
            c.inputStream.use { ins ->
                out.outputStream().use { os ->
                    val buf = ByteArray(1 shl 16); var done = 0L; var last = -1
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        os.write(buf, 0, n); done += n
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                        if (pct != last) { last = pct; onProgress(pct) }
                    }
                }
            }
        } finally { c.disconnect() }
        if (info.sha256.isNotBlank() && !fits()) {
            out.delete()
            error("The download did not match its checksum, so it was discarded. That happens when a version has only just come out: try again in five minutes.")
        }
        out
    }

    /** Hands the file to Android's installer, which asks the user to confirm. */
    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
