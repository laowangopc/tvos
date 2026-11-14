package com.jianzhuomian.quiz

/** 年级编号：0 = 学龄前（幼儿园），1–6 小学，7–9 初中，10–12 高中 */
const val GRADE_MIN = 0
const val GRADE_MAX = 12

val GRADE_NAMES = arrayOf(
    "学龄前",
    "一年级", "二年级", "三年级", "四年级", "五年级", "六年级",
    "初一", "初二", "初三", "高一", "高二", "高三"
)

fun gradeName(g: Int) = GRADE_NAMES[g.coerceIn(GRADE_MIN, GRADE_MAX)]
