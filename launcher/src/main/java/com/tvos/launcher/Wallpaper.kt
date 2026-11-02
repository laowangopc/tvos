package com.tvos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import com.tvos.core.Palette
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 壁纸：跟随主题的渐变 / 极光 / 纯色 / 必应每日一图 / 自定义图片 */
object Wallpaper {

    val CHOICES = listOf("theme", "aurora", "solid", "bing", "custom")
    fun name(id: String) = when (id) {
        "theme" -> "主题渐变"
        "aurora" -> "极光"
        "solid" -> "纯色"
        "bing" -> "必应每日一图（需联网）"
        "custom" -> "自定义图片"
        else -> id
    }

    fun isImage(id: String) = id == "bing" || id == "custom"

    fun bingFile(ctx: Context) = File(ctx.filesDir, "bing.jpg")
    fun customFile(ctx: Context) = File(ctx.filesDir, "custom.jpg")

    /** 主题类壁纸直接返回 Drawable；图片类返回 null（用 [loadImage]） */
    fun drawable(id: String, p: Palette): Drawable? = when (id) {
        "theme" -> GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(p.bg1, p.bg2))
        "aurora" -> AuroraDrawable(p)
        "solid" -> ColorDrawable(p.bg2)
        else -> null
    }

    fun loadImage(ctx: Context, id: String): Bitmap? {
        val f = if (id == "bing") bingFile(ctx) else customFile(ctx)
        if (!f.exists()) return null
        return decode(f, ctx.resources.displayMetrics.widthPixels.coerceAtLeast(1280))
    }

    private fun decode(f: File, targetW: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= targetW) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (_: Throwable) {
        null
    }

    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    fun bingNeedsUpdate() = Layout.cache("bing_day") != today()

    /** 下载必应今日壁纸（后台线程调用）。成功返回 true。 */
    fun fetchBing(ctx: Context): Boolean = try {
        val json = http("https://cn.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=zh-CN")
        val img = JSONObject(json).getJSONArray("images").getJSONObject(0)
        val url = "https://cn.bing.com" + img.getString("url")
        val tmp = File(ctx.filesDir, "bing.tmp")
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 15000
        }.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        tmp.renameTo(bingFile(ctx))
        Layout.putCache("bing_day", today(), "bing_at")
        Layout.putCache("bing_title", img.optString("copyright", ""), "bing_title_at")
        true
    } catch (_: Exception) {
        false
    }

    fun saveCustom(ctx: Context, uri: Uri): Boolean = try {
        ctx.contentResolver.openInputStream(uri)!!.use { input ->
            customFile(ctx).outputStream().use { input.copyTo(it) }
        }
        true
    } catch (_: Exception) {
        false
    }

    fun saveCustom(ctx: Context, file: File): Boolean = try {
        file.copyTo(customFile(ctx), overwrite = true); true
    } catch (_: Exception) {
        false
    }

    fun http(url: String): String =
        (URL(url).openConnection() as HttpURLConnection).run {
            connectTimeout = 8000
            readTimeout = 10000
            inputStream.bufferedReader().use { it.readText() }
        }
}

/** 程序绘制的"极光"壁纸：主题底色上叠几团柔和的光晕，不需要任何图片资源。 */
class AuroraDrawable(private val p: Palette) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        paint.shader = LinearGradient(0f, 0f, w, h, p.bg1, p.bg2, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        val strong = if (p.light) 0x55 else 0x3A
        blob(c, w * 0.12f, h * 0.05f, w * 0.55f, p.accent, strong)
        blob(c, w * 0.95f, h * 0.95f, w * 0.65f, p.cardFocus, if (p.light) 0x99 else 0xB0)
        blob(c, w * 0.78f, h * 0.10f, w * 0.30f, p.accent, strong / 2)
    }

    private fun blob(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Int) {
        val center = (color and 0x00FFFFFF) or (alpha shl 24)
        paint.shader = RadialGradient(x, y, r, center, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
