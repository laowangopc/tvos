package com.jianzhuomian.enlighten

import kotlin.random.Random

/**
 * 思维小游戏：记忆翻牌、找不一样、走迷宫、拼图、找不同。每个游戏 3 关，越往后越难。
 * 星星存在学习进度里（编号 game-<游戏>-<关>），算进奖章和心愿卡；第 1 关免费，后面是会员关。
 */
object Games {
    class Game(val id: String, val name: String, val desc: String, val icon: String, val say: String)

    val ALL = listOf(
        Game("memory", "记忆翻牌", "翻开两张一样的牌", "🃏", "翻开两张一样的牌，把它们都找出来！"),
        Game("odd", "找不一样", "哪个和别的不一样", "🔍", "找一找，哪个和别的不一样？"),
        Game("maze", "走迷宫", "帮小兔子找到星星", "🐰", "用遥控器帮小兔子走到星星那里！"),
        Game("puzzle", "拼图", "把图片拼完整", "🧩", "选两块交换位置，把图片拼完整！"),
        Game("diff", "找不同", "右边哪里变了", "👀", "看看左右两张图，找出右边不一样的地方！"),
    )
    const val LEVELS = 3

    fun byId(id: String) = ALL.first { it.id == id }
    fun progressId(game: String, level: Int) = "game-$game-${level + 1}"
    fun free(level: Int) = level == 0

    /** 会说的话（打包录音） */
    fun phrases(): List<String> = ALL.map { it.say }

    // ---------------------------------------------------------------- 各游戏的难度

    /** 记忆翻牌：几对牌、几列 */
    fun memoryPairs(level: Int) = intArrayOf(3, 6, 8)[level]
    fun memoryCols(level: Int) = intArrayOf(3, 4, 4)[level]

    /** 翻牌用了几步（翻开两张算一步）换几颗星 */
    fun memoryStars(pairs: Int, moves: Int) = when {
        moves <= pairs + 2 -> 3
        moves <= pairs * 2 -> 2
        else -> 1
    }

    /** 找不一样：每关几题 */
    const val ODD_ROUNDS = 6

    /** 迷宫边长 */
    fun mazeSize(level: Int) = intArrayOf(5, 7, 9)[level]

    /** 拼图边长 */
    fun puzzleSize(level: Int) = intArrayOf(2, 3, 4)[level]

    /** 找不同：格子行列、几处不同 */
    fun diffRows(level: Int) = intArrayOf(3, 3, 4)[level]
    fun diffCols(level: Int) = intArrayOf(3, 4, 4)[level]
    fun diffCount(level: Int) = intArrayOf(2, 3, 4)[level]

    /** 错几次换几颗星（找不一样、找不同） */
    fun mistakeStars(mistakes: Int) = when {
        mistakes == 0 -> 3
        mistakes <= 2 -> 2
        else -> 1
    }

    // ---------------------------------------------------------------- 迷宫：随机生成（深度优先），保证从左上能走到右下

    /** walls[r][c] 的四位：1 上 2 右 4 下 8 左，有墙就是 1 */
    class Maze(val n: Int, val walls: Array<IntArray>) {
        fun open(r: Int, c: Int, dir: Int) = walls[r][c] and dir == 0

        /** 从 (0,0) 到 (n-1,n-1) 最少走几步 */
        fun shortest(): Int {
            val dist = Array(n) { IntArray(n) { -1 } }
            val q = ArrayDeque<Pair<Int, Int>>()
            dist[0][0] = 0; q.add(0 to 0)
            while (q.isNotEmpty()) {
                val (r, c) = q.removeFirst()
                for ((d, dr, dc) in DIRS) {
                    val nr = r + dr; val nc = c + dc
                    if (nr in 0 until n && nc in 0 until n && open(r, c, d) && dist[nr][nc] < 0) {
                        dist[nr][nc] = dist[r][c] + 1; q.add(nr to nc)
                    }
                }
            }
            return dist[n - 1][n - 1]
        }
    }

    val DIRS = listOf(Triple(1, -1, 0), Triple(2, 0, 1), Triple(4, 1, 0), Triple(8, 0, -1))
    private fun opposite(d: Int) = when (d) { 1 -> 4; 2 -> 8; 4 -> 1; else -> 2 }

    fun maze(n: Int, r: Random): Maze {
        val walls = Array(n) { IntArray(n) { 15 } }
        val seen = Array(n) { BooleanArray(n) }
        val stack = ArrayDeque<Pair<Int, Int>>()
        seen[0][0] = true; stack.add(0 to 0)
        while (stack.isNotEmpty()) {
            val (cr, cc) = stack.last()
            val next = DIRS.shuffled(r).firstOrNull { (_, dr, dc) ->
                val nr = cr + dr; val nc = cc + dc
                nr in 0 until n && nc in 0 until n && !seen[nr][nc]
            }
            if (next == null) { stack.removeLast(); continue }
            val (d, dr, dc) = next
            val nr = cr + dr; val nc = cc + dc
            walls[cr][cc] = walls[cr][cc] and d.inv()
            walls[nr][nc] = walls[nr][nc] and opposite(d).inv()
            seen[nr][nc] = true
            stack.add(nr to nc)
        }
        return Maze(n, walls)
    }

    fun mazeStars(shortest: Int, steps: Int) = when {
        steps <= shortest + 2 -> 3
        steps <= shortest * 2 -> 2
        else -> 1
    }

    // ---------------------------------------------------------------- 拼图：打乱（保证不是拼好的样子），最少要换几次

    fun shuffled(n: Int, r: Random): IntArray {
        while (true) {
            val a = (0 until n * n).shuffled(r).toIntArray()
            if (a.withIndex().count { (i, v) -> i == v } <= n * n / 4) return a
        }
    }

    /** 交换任意两块：最少要换几次 = 块数 - 环数 */
    fun minSwaps(a: IntArray): Int {
        val seen = BooleanArray(a.size)
        var cycles = 0
        for (i in a.indices) {
            if (seen[i]) continue
            cycles++
            var j = i
            while (!seen[j]) { seen[j] = true; j = a[j] }
        }
        return a.size - cycles
    }

    fun puzzleStars(min: Int, swaps: Int) = when {
        swaps <= min + 1 -> 3
        swaps <= min * 2 -> 2
        else -> 1
    }
}
