package com.jianzhuomian.quiz

val GRADE_NAMES = arrayOf(
    "一年级", "二年级", "三年级", "四年级", "五年级", "六年级",
    "初一", "初二", "初三", "高一", "高二", "高三"
)

fun gradeName(g: Int) = GRADE_NAMES[(g - 1).coerceIn(0, 11)]
