package com.tvos.quizlauncher

/**
 * 一道选择题。answer 是正确选项文本，wrongs 是干扰项；显示时会打乱顺序。
 */
data class Question(
    val id: String,
    val subject: String,
    val grade: Int,
    val text: String,
    val answer: String,
    val wrongs: List<String>,
    val explain: String = ""
)
