package uz.ghost.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

data class UpdateInfo(val build: Int, val url: String)

/** GitHub Releases orqali o'zini yangilash. Release tegi: build-<raqam>. */
object Updater {
    private const val API = "https://api.github.com/repos/muslihiddinlive/ghost-android/releases/latest"

    suspend fun latest(): UpdateInfo? {
        val txt = Http.get(API, mapOf("Accept" to "application/vnd.github+json"))
        val j = JSONObject(txt)
        val build = j.getString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
        val assets = j.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) {
                return UpdateInfo(build, a.getString("browser_download_url"))
            }
        }
        return null
    }

    fun currentBuild(ctx: Context): Int {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
    }

    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun unknownSourcesIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    suspend fun download(ctx: Context, u: UpdateInfo): File {
        val f = File(ctx.cacheDir, "updates/ghost.apk")
        if (f.exists()) f.delete()
        Http.download(u.url, f)
        return f
    }

    /** Tizim o'rnatish oynasini ochadi (foydalanuvchi "Yangilash"ni bosadi). */
    fun install(ctx: Context, f: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }
}
