package com.jianzhuomian.launcher

import com.jianzhuomian.core.Net
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import com.jianzhuomian.core.AuroraDrawable
import com.jianzhuomian.core.Palette
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 壁纸：跟随主题的渐变 / 极光 / 纯色 / 必应每日一图 / 自定义图片 */
object Wallpaper {

    /** 应用里自带的插画壁纸 → 图片资源 */
    private val ART = linkedMapOf(
        "art_night" to R.drawable.wall_night,
        "art_aurora" to R.drawable.wall_aurora,
        "art_ocean" to R.drawable.wall_ocean,
        "art_forest" to R.drawable.wall_forest,
    )
    val CHOICES = listOf("flow", "art_night", "art_aurora", "art_ocean", "art_forest", "aurora", "theme", "solid", "bing", "custom")
    /** 会员壁纸：自定义图片，以及星空以外的插画壁纸 */
    val PRO = setOf("custom", "art_aurora", "art_ocean", "art_forest")
    fun name(id: String) = when (id) {
        "flow" -> "流光（动态渐变）"
        "art_night" -> "星空山丘"
        "art_aurora" -> "雪山极光"
        "art_ocean" -> "海边灯塔"
        "art_forest" -> "森林萤火"
        "theme" -> "主题渐变"
        "aurora" -> "极光（静态）"
        "solid" -> "纯色"
        "bing" -> "必应每日一图（需联网）"
        "custom" -> "自定义图片"
        else -> id
    }

    fun isImage(id: String) = id == "bing" || id == "custom" || id in ART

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
        ART[id]?.let { res ->
            return BitmapFactory.decodeResource(ctx.resources, res, BitmapFactory.Options().apply { inScaled = false })
        }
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
        Net.open(URL(url)).apply {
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
        Net.open(URL(url)).run {
            connectTimeout = 8000
            readTimeout = 10000
            inputStream.bufferedReader().use { it.readText() }
        }
}
