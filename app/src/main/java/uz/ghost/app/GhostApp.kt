package uz.ghost.app

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

/** Qulashlarni faylga yozadi, shunda ilovada ko'rsatish mumkin. */
class GhostApp : Application() {

    companion object {
        val startedAt: Long = System.currentTimeMillis()
        fun crashFile(ctx: Context): File = File(ctx.filesDir, "last_crash.txt")
    }

    override fun onCreate() {
        super.onCreate()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                crashFile(this).writeText(Date().toString() + "\nthread=" + t.name + "\n" + sw.toString().take(3000))
            } catch (_: Throwable) {
            }
            old?.uncaughtException(t, e)
        }
    }
}
