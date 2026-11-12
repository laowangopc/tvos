package com.jianzhuomian.launcher

import org.json.JSONObject

/** 天气小组件：使用免费的 Open-Meteo 接口（不需要注册和密钥），城市坐标内置。 */
object Weather {
    val CITIES: List<Triple<String, Double, Double>> = listOf(
        Triple("北京", 39.90, 116.41), Triple("上海", 31.23, 121.47), Triple("广州", 23.13, 113.26),
        Triple("深圳", 22.54, 114.06), Triple("天津", 39.13, 117.20), Triple("重庆", 29.56, 106.55),
        Triple("杭州", 30.27, 120.16), Triple("南京", 32.06, 118.80), Triple("苏州", 31.30, 120.59),
        Triple("成都", 30.57, 104.07), Triple("武汉", 30.59, 114.31), Triple("西安", 34.34, 108.94),
        Triple("长沙", 28.23, 112.94), Triple("郑州", 34.75, 113.63), Triple("青岛", 36.07, 120.38),
        Triple("济南", 36.65, 117.12), Triple("沈阳", 41.81, 123.43), Triple("大连", 38.91, 121.61),
        Triple("哈尔滨", 45.80, 126.53), Triple("长春", 43.82, 125.32), Triple("石家庄", 38.04, 114.51),
        Triple("太原", 37.87, 112.55), Triple("合肥", 31.82, 117.23), Triple("福州", 26.07, 119.30),
        Triple("厦门", 24.48, 118.09), Triple("南昌", 28.68, 115.86), Triple("南宁", 22.82, 108.37),
        Triple("昆明", 25.04, 102.71), Triple("贵阳", 26.65, 106.63), Triple("海口", 20.04, 110.20),
        Triple("兰州", 36.06, 103.83), Triple("西宁", 36.62, 101.78), Triple("银川", 38.49, 106.23),
        Triple("乌鲁木齐", 43.83, 87.62), Triple("拉萨", 29.65, 91.14), Triple("呼和浩特", 40.84, 111.75),
        Triple("宁波", 29.87, 121.55), Triple("无锡", 31.49, 120.31), Triple("东莞", 23.02, 113.75),
        Triple("佛山", 23.02, 113.12), Triple("香港", 22.32, 114.17), Triple("澳门", 22.20, 113.55),
        Triple("台北", 25.03, 121.57),
    )

    class Now(val temp: Int, val text: String, val hi: Int, val lo: Int, val code: Int)

    fun describe(code: Int) = when (code) {
        0 -> "晴"
        1 -> "晴间多云"
        2 -> "多云"
        3 -> "阴"
        45, 48 -> "雾"
        51, 53, 55, 56, 57 -> "毛毛雨"
        61, 63 -> "小雨"
        65 -> "大雨"
        66, 67 -> "冻雨"
        71, 73 -> "小雪"
        75, 77 -> "大雪"
        80, 81, 82 -> "阵雨"
        85, 86 -> "阵雪"
        95, 96, 99 -> "雷雨"
        else -> "—"
    }

    fun needsUpdate() = System.currentTimeMillis() - Layout.cacheLong("weather_at") > 30 * 60_000L

    /** 后台线程调用 */
    fun fetch(): Boolean = try {
        val c = CITIES.firstOrNull { it.first == Layout.city } ?: CITIES[0]
        val json = Wallpaper.http(
            "https://api.open-meteo.com/v1/forecast?latitude=${c.second}&longitude=${c.third}" +
                "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min" +
                "&timezone=auto&forecast_days=1"
        )
        JSONObject(json) // 校验
        Layout.putCache("weather_json", json, "weather_at")
        true
    } catch (_: Exception) {
        false
    }

    fun cached(): Now? = try {
        val o = JSONObject(Layout.cache("weather_json") ?: return null)
        val cur = o.getJSONObject("current")
        val d = o.getJSONObject("daily")
        Now(
            Math.round(cur.getDouble("temperature_2m")).toInt(),
            describe(cur.getInt("weather_code")),
            Math.round(d.getJSONArray("temperature_2m_max").getDouble(0)).toInt(),
            Math.round(d.getJSONArray("temperature_2m_min").getDouble(0)).toInt(),
            cur.getInt("weather_code")
        )
    } catch (_: Exception) {
        null
    }
}
