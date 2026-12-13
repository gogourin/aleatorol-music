package com.example.aleatorolmusic
/*
アツさ(DB の列名は affinity)の計算だけを置くファイル。docs/アツさ仕様.txt
Android の部品を使わないので、PC の自動テスト(AffinityRuleTest.kt)で確かめられる。

アツさ = 「最近は飽きていないっぽい度」。-2.0〜2.0、初期値 0。
考え方(開発者の案):
  1回の再生の点数を「再生開始ボーナス 0.1 + スキップ具合 0.8 + 完走ボーナス 0.1」の合計1点とし、
  真ん中を 0 にずらしてから、全体を半分に小さくしたもの(= 下の b)。

記号:
  t = 曲の秒数、c = スキップしたときの経過秒数(全部聞いたときは t)、a = いまのアツさ
  m = min(1, t/30)、w = m²   (短い曲はスキップしづらいので、効き目を小さくする)
  b(1回の点数):
    完走                     1/4
    スキップ                 (min(c,180) / min(t,180))² × 0.4 − 0.2
    行方不明・シャッフル以外  0.04738192640581736(再生開始ボーナスだけ)
  b が正なら   a ← 2 − (2−a) / (1 + b·w·(2−a))   (2 に近いほど上がりにくい)
  b が 0 以下なら a ← a + b·m
  最後に -2〜2 に収める(2 を超えることは式の上では無いが、念のため)。
安全策:
  t が 0 以下・不明(NaN)なら、アツさは変えない(スキップの式が 0 で割る形になるため)。
  c は 0〜t に収める。
*/
import kotlin.math.min

/** 完走したときの b */
const val HOT_B_COMPLETE = 0.25

/** 行方不明のときの b。キリが悪いのは開発者の決定(2026-12-10)。
 *  以前はシャッフル以外の再生(開始ボーナスだけ)にも使っていたが、2026-12-11 からは使わない(下の HOT_B_OTHER_COMPLETE) */
const val HOT_B_START_ONLY = 0.04738192640581736

/** シャッフル以外の再生(検索からの単曲再生など)を、最後まで再生したときの b(開発者の決定 2026-12-11)。
 *  シャッフル以外の再生は、始めた・途中でやめた・行方不明ではアツさを変えない */
const val HOT_B_OTHER_COMPLETE = 0.24918273645192837

/** スキップの式で、これより長い部分は同じに扱う(秒) */
private const val SKIP_CAP_SEC = 180.0

/** 効き目が最大になる曲の長さ(秒)。これより短い曲は、m = t/30 で効き目が小さくなる */
private const val FULL_WEIGHT_SEC = 30.0

/** スキップしたときの b。c = スキップしたときの経過秒数、t = 曲の秒数(t > 0 のときだけ呼ぶ) */
fun hotBOfSkip(c: Double, t: Double): Double {
    val cc = c.coerceIn(0.0, t)   // 安全策: c は 0〜t に収める
    val r = min(cc, SKIP_CAP_SEC) / min(t, SKIP_CAP_SEC)
    return r * r * 0.4 - 0.2
}

/**
 * 1回分の点数 b を、いまのアツさ a に当てた結果を返す。
 * @param t 曲の秒数。0 以下・NaN なら a をそのまま返す(安全策)
 */
fun nextHot(a: Double, b: Double, t: Double): Double {
    if (t.isNaN() || t <= 0.0) return a
    val m = min(1.0, t / FULL_WEIGHT_SEC)
    val w = m * m
    val next = if (b > 0.0) {
        AFFINITY_MAX - (AFFINITY_MAX - a) / (1.0 + b * w * (AFFINITY_MAX - a))
    } else {
        a + b * m
    }
    return next.coerceIn(AFFINITY_MIN, AFFINITY_MAX)
}
