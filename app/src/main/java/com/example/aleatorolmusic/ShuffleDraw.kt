package com.example.aleatorolmusic
/*
シャッフル再生の抽選の、計算だけの部分(docs/通常モード仕様.txt 第5節)。
DB もファイルも触らないので、自動テストで確かめられる(ShuffleDrawTest.kt)。
DB・ファイル・通知をつなぐのは NextSongPicker.kt。

抽選のしかた(DrawPlan)は、再生開始の時点で1回だけ決める(あとで A・B を書き換えても、再生破棄するまで変わらない):
  A・B の出やすさが両方 0           → All(全曲から)
  片方だけ 0 でない                 → One(その側の曲だけ。出やすさは見ない)
  両方 0 でない                     → Two(毎回「1〜(Aの出やすさ+Bの出やすさ)の整数乱数」が Aの出やすさ以下なら A、そうでなければ B。
                                       選んだ側の曲から1曲)
  (中身が {} の側は、出やすさ 0 として扱う。構文エラーの側・出やすさ 0 の側は、中身を {} として扱う。ここは NextSongPicker で)
同じ曲が続かないように: 選んだ曲が「いま流れている曲」と同じなら、1回だけ抽選をやり直す(Two なら、A か B を決めるところから)。
  2回目も同じなら、そのまま同じ曲にする(開発者の決定 2026-12-13。前の「同じ曲が続いても気にしない」から変更)。

出やすさのオーバーフローの対策:
  出やすさは Int(0〜2147483647)で持つ。足し算と乱数は Long でする(最大でも 4294967294 で、Long の上限 約9.2×10^18 に遠く届かない)。
*/
import kotlin.random.Random

/** 選ばれた1曲。from = どこから選んだか(デバッグの通知用。「A」「B」「全曲」など) */
data class Drawn(val id: Long, val from: String)

/** 抽選のしかた(再生開始の時点で決める) */
sealed class DrawPlan {
    /** 全曲(All())から。全曲は DB から直接1曲引く(全部の ID を覚えておかなくてよいように) */
    object All : DrawPlan()

    /** 1つの曲の集まりから(片方だけのバッグ・ファイルがある曲だけ)。ids は空でないこと */
    class One(val ids: List<Long>, val from: String) : DrawPlan()

    /** A と B から、出やすさの割合で。a・b は空でなく、weightA・weightB は 1 以上 */
    class Two(val a: List<Long>, val weightA: Int, val b: List<Long>, val weightB: Int) : DrawPlan()

    /** 説明(デバッグの通知用) */
    fun describe(): String = when (this) {
        is All -> "全曲(All())から"
        is One -> "$from の ${ids.size} 曲から"
        is Two -> "A ${a.size} 曲(出やすさ $weightA)と B ${b.size} 曲(出やすさ $weightB)から"
    }
}

/**
 * 再生開始の時点の材料から、抽選のしかたを決める。
 * @param a A の中身(流せる曲の ID)。{} として扱うなら空
 * @param weightA A の出やすさ(負なら 0 とみなす)
 */
fun decideDrawPlan(a: List<Long>, weightA: Int, b: List<Long>, weightB: Int): DrawPlan {
    // 中身が {} なら、出やすさを 0 として扱う
    val wa = if (a.isEmpty()) 0 else weightA.coerceAtLeast(0)
    val wb = if (b.isEmpty()) 0 else weightB.coerceAtLeast(0)
    return when {
        wa == 0 && wb == 0 -> DrawPlan.All
        wb == 0 -> DrawPlan.One(a, "A")
        wa == 0 -> DrawPlan.One(b, "B")
        else -> DrawPlan.Two(a, wa, b, wb)
    }
}

/**
 * 1回だけ抽選する(同じ曲のやり直しはしない)。
 * @param pickAll 全曲から1曲の ID を引く(DB)。流せる曲が無ければ null
 * @return 選んだ曲。All で流せる曲が無ければ null
 */
suspend fun drawOnce(plan: DrawPlan, random: Random, pickAll: suspend () -> Long?): Drawn? = when (plan) {
    is DrawPlan.All -> pickAll()?.let { Drawn(it, "全曲") }
    is DrawPlan.One -> Drawn(plan.ids[random.nextInt(plan.ids.size)], plan.from)
    is DrawPlan.Two -> {
        // 1〜(Aの出やすさ+Bの出やすさ)の整数乱数。Long で足すので溢れない
        val total = plan.weightA.toLong() + plan.weightB.toLong()
        val r = random.nextLong(1L, total + 1L)
        if (r <= plan.weightA) Drawn(plan.a[random.nextInt(plan.a.size)], "A")
        else Drawn(plan.b[random.nextInt(plan.b.size)], "B")
    }
}

/**
 * 抽選する。いま流れている曲(current)と同じ曲が出たら、1回だけやり直す。2回目も同じなら、そのまま。
 * @param current いま流れている曲の ID(無ければ null。再生開始のとき)
 */
suspend fun drawAvoidingRepeat(
    plan: DrawPlan,
    current: Long?,
    random: Random,
    pickAll: suspend () -> Long?
): Drawn? {
    val first = drawOnce(plan, random, pickAll) ?: return null
    if (current == null || first.id != current) return first
    return drawOnce(plan, random, pickAll) ?: first
}
