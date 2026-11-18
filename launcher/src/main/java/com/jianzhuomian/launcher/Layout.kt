package com.jianzhuomian.launcher

import android.content.Context
import android.content.SharedPreferences
import com.jianzhuomian.core.AppEntry
import com.jianzhuomian.core.Peers
import org.json.JSONArray
import org.json.JSONObject

class Group(val id: String, var name: String, val apps: MutableList<String>)

class ScheduleItem(val time: String, val text: String)

/**
 * 桌面自己的布局与外观配置（只存在桌面应用里）：
 * 分组与排序、重命名、隐藏、壁纸、时钟、布局方式、小组件。
 */
object Layout {
    private lateinit var sp: SharedPreferences

    const val OTHER = "other"

    var groups: MutableList<Group> = mutableListOf()
        private set
    private val labels = HashMap<String, String>()
    private val firstSeen = HashMap<String, Long>()
    var hidden: MutableSet<String> = mutableSetOf()
        private set
    var schedule: MutableList<ScheduleItem> = mutableListOf()
        private set

    private var lowEnd = false

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("layout", Context.MODE_PRIVATE)
        lowEnd = com.jianzhuomian.core.Device.isLowEnd(ctx.applicationContext)
        load()
    }

    // ---- 外观
    var layoutMode: String
        get() = sp.getString("layout_mode", "rows")!!
        set(v) = sp.edit().putString("layout_mode", v).apply()
    var clockStyle: String
        get() = sp.getString("clock", "big")!!
        set(v) = sp.edit().putString("clock", v).apply()
    var wallpaper: String
        // 默认用静止的主题渐变：流光在大屏上会显得发雾、光在飘。想要的家长可以在桌面设置里换成流光
        get() = sp.getString("wallpaper", null) ?: "theme"
        set(v) = sp.edit().putString("wallpaper", v).apply()
    var dim: Int
        get() = sp.getInt("dim", 35)
        set(v) = sp.edit().putInt("dim", v).apply()

    // ---- 小组件
    /** 首次设置向导是否已经走完 */
    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(v) = sp.edit().putBoolean("setup_done", v).apply()

    /** 无障碍守护：原厂桌面顶到前台时自动切回简桌面（默认开） */
    var guardHome: Boolean
        get() = sp.getBoolean("guard_home", true)
        set(v) = sp.edit().putBoolean("guard_home", v).apply()

    var showWeather: Boolean
        get() = sp.getBoolean("w_weather", true)
        set(v) = sp.edit().putBoolean("w_weather", v).apply()
    var showStudy: Boolean
        get() = sp.getBoolean("w_study", true)
        set(v) = sp.edit().putBoolean("w_study", v).apply()
    var showSchedule: Boolean
        get() = sp.getBoolean("w_schedule", true)
        set(v) = sp.edit().putBoolean("w_schedule", v).apply()
    // ---- 会员功能到期后实际显示的样子（设置本身不清掉，续费后自动恢复）
    val wallpaperShown: String
        get() = wallpaper.let { if (it in Wallpaper.PRO && !com.jianzhuomian.core.Pro.onOrTrue()) "theme" else it }
    val weatherShown get() = showWeather && com.jianzhuomian.core.Pro.onOrTrue()
    val scheduleShown get() = showSchedule && com.jianzhuomian.core.Pro.onOrTrue()

    var city: String
        get() = sp.getString("city", "北京")!!
        set(v) = sp.edit().putString("city", v).remove("weather_json").remove("weather_at").apply()

    fun cache(key: String): String? = sp.getString(key, null)
    fun cacheLong(key: String) = sp.getLong(key, 0L)
    fun putCache(key: String, v: String, atKey: String) =
        sp.edit().putString(key, v).putLong(atKey, System.currentTimeMillis()).apply()

    // ---- 应用

    fun label(e: AppEntry) = labels[e.pkg] ?: e.label
    fun rename(pkg: String, name: String?) {
        if (name.isNullOrBlank()) labels.remove(pkg) else labels[pkg] = name
        save()
    }

    fun setHidden(pkg: String, h: Boolean) {
        if (h) hidden += pkg else hidden -= pkg
        save()
    }

    /** 首次出现在 3 天内、且是在初次设置之后装的应用，显示"新"标记 */
    fun isNew(pkg: String) = (firstSeen[pkg] ?: 0L).let { it > 0 && System.currentTimeMillis() - it < 3 * 24 * 3600_000L }

    fun groupOf(pkg: String) = groups.firstOrNull { pkg in it.apps }

    fun moveToGroup(pkg: String, gid: String) {
        groups.forEach { it.apps.remove(pkg) }
        (groups.firstOrNull { it.id == gid } ?: groups.last()).apps.add(pkg)
        save()
    }

    fun shift(pkg: String, d: Int) {
        val g = groupOf(pkg) ?: return
        val i = g.apps.indexOf(pkg)
        val j = (i + d).coerceIn(0, g.apps.size - 1)
        if (i != j) {
            g.apps.removeAt(i); g.apps.add(j, pkg); save()
        }
    }

    fun addGroup(name: String) {
        groups.add(groups.size - 1, Group("g" + System.currentTimeMillis(), name, mutableListOf()))
        save()
    }

    fun renameGroup(id: String, name: String) {
        groups.firstOrNull { it.id == id }?.name = name
        save()
    }

    fun deleteGroup(id: String) {
        if (id == OTHER) return
        val g = groups.firstOrNull { it.id == id } ?: return
        groups.remove(g)
        groups.last().apps.addAll(g.apps)
        save()
    }

    fun moveGroup(id: String, d: Int) {
        val i = groups.indexOfFirst { it.id == id }
        val j = i + d
        // "其他"固定在最后
        if (i < 0 || j < 0 || j >= groups.size - 1 || id == OTHER) return
        groups.add(j, groups.removeAt(i))
        save()
    }

    /** 新装的应用自动归类；卸载的应用从分组里移除 */
    fun sync(apps: List<AppEntry>) {
        val installed = apps.map { it.pkg }.toSet()
        var changed = false
        val firstRun = firstSeen.isEmpty()
        for (g in groups) changed = g.apps.retainAll(installed) or changed
        for (a in apps) {
            if (groupOf(a.pkg) == null) {
                (groups.firstOrNull { it.id == guessGroup(a) } ?: groups.last()).apps.add(a.pkg)
                changed = true
            }
            if (a.pkg !in firstSeen) {
                firstSeen[a.pkg] = if (firstRun) 0L else System.currentTimeMillis()
                changed = true
            }
        }
        if (changed) save()
    }

    private fun guessGroup(a: AppEntry): String {
        val s = (a.label + " " + a.pkg).lowercase()
        fun has(vararg k: String) = k.any { it in s }
        return when {
            a.pkg == Peers.QUIZ -> "study"
            a.pkg == Peers.MANAGER -> "tools"
            has("学", "课", "英语", "教育", "少儿", "儿童", "绘本", "learn", "edu", "kids", "school") -> "study"
            a.category == 0 || has("游戏", "game") -> "games"
            a.category in 1..3 || has("视频", "影", "电视", "直播", "音乐", "ktv", "bilibili", "哔哩",
                "爱奇艺", "iqiyi", "优酷", "youku", "芒果", "youtube", "netflix", "video", "music", "player") -> "media"
            a.category in 5..7 || has("市场", "商店", "store", "market", "设置", "settings", "文件", "file",
                "管家", "浏览器", "browser", "天气", "相册", "gallery") -> "tools"
            else -> OTHER
        }
    }

    fun addSchedule(time: String, text: String) {
        schedule.add(ScheduleItem(time, text))
        schedule.sortBy { it.time }
        save()
    }

    fun removeSchedule(i: Int) {
        if (i in schedule.indices) schedule.removeAt(i)
        save()
    }

    /** 今天接下来的一项；都过了就返回 null */
    fun nextSchedule(nowHm: String) = schedule.firstOrNull { it.time >= nowHm }

    // ---- 存取

    private fun load() {
        groups = try {
            val arr = JSONArray(sp.getString("groups", null) ?: throw Exception())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val a = o.getJSONArray("apps")
                Group(o.getString("id"), o.getString("name"), (0 until a.length()).map { a.getString(it) }.toMutableList())
            }.toMutableList()
        } catch (_: Exception) {
            mutableListOf(
                Group("study", "学习", mutableListOf()),
                Group("media", "影音", mutableListOf()),
                Group("games", "游戏", mutableListOf()),
                Group("tools", "工具", mutableListOf()),
                Group(OTHER, "其他", mutableListOf()),
            )
        }
        if (groups.none { it.id == OTHER }) groups.add(Group(OTHER, "其他", mutableListOf()))
        fun obj(k: String) = try { JSONObject(sp.getString(k, "{}")!!) } catch (_: Exception) { JSONObject() }
        obj("labels").let { o -> o.keys().forEach { labels[it] = o.getString(it) } }
        obj("first_seen").let { o -> o.keys().forEach { firstSeen[it] = o.getLong(it) } }
        hidden = (sp.getStringSet("hidden", emptySet()) ?: emptySet()).toMutableSet()
        schedule = try {
            val arr = JSONArray(sp.getString("schedule", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> ScheduleItem(o.getString("t"), o.getString("x")) } }
                .toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun save() {
        val g = JSONArray()
        for (gr in groups) g.put(JSONObject().put("id", gr.id).put("name", gr.name).put("apps", JSONArray(gr.apps)))
        val sc = JSONArray()
        for (s in schedule) sc.put(JSONObject().put("t", s.time).put("x", s.text))
        sp.edit()
            .putString("groups", g.toString())
            .putString("labels", JSONObject(labels as Map<*, *>).toString())
            .putString("first_seen", JSONObject(firstSeen as Map<*, *>).toString())
            .putStringSet("hidden", HashSet(hidden))
            .putString("schedule", sc.toString())
            .apply()
    }
}
