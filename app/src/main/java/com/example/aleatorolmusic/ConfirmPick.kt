package com.example.aleatorolmusic
/*
確認機能の「計算だけ」の部分。画面もDBも触らない。
・confirmDayKey : 「その日」の名前(日付の文字列)を返す。区切りは毎日 2:30
    GeoGebra で言うと「日付番号 = floor(今の時刻 − 2時間30分)」の日付部分
・pickPage      : 1ページ分(10回)の抽選をして、曲IDのリストを返す
*/
import java.util.Calendar
import java.util.Locale
import kotlin.random.Random

// 1ページの抽選回数。うち 9回は「乱数3回の最小値」、1回は「乱数1回」
const val CONFIRM_PAGE_SIZE = 10

// 日付が変わる時刻(毎日この時刻に、今日の分が新しくなる)
const val CONFIRM_DAY_START_HOUR = 2
const val CONFIRM_DAY_START_MINUTE = 30
private const val DAY_START_OFFSET_MILLIS =
    (CONFIRM_DAY_START_HOUR * 60L + CONFIRM_DAY_START_MINUTE) * 60_000L

// 「その日」の名前。例: 12/6 02:13 なら、2:30 前なので "20261205" になる
// (java.time は minSdk 23 では使えないので Calendar を使う。端末のタイムゾーンで計算する)
fun confirmDayKey(nowMillis: Long): String {
    val cal = Calendar.getInstance()
    cal.timeInMillis = nowMillis - DAY_START_OFFSET_MILLIS
    return String.format(
        Locale.ROOT, "%04d%02d%02d",
        cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)
    )
}

// 1ページ分の抽選。
// sortedIds: 最終確認日が小さい順(0=未確認が先頭)に並んだ曲IDのリスト
// 9回: r = min(乱数3回) を作り、並びの floor(r×曲数) 番目を取る(古い側に偏る)
// 1回: r = 乱数1回 で同じことをする(全体から一様に取る)
// 同じ曲が複数回当たってもよい(重複可)。曲が無ければ空のリスト
fun pickPage(sortedIds: List<Long>, random: Random = Random.Default): List<Long> {
    val n = sortedIds.size
    if (n == 0) return emptyList()
    fun at(r: Double): Long = sortedIds[(r * n).toInt().coerceIn(0, n - 1)]
    val result = ArrayList<Long>()
    repeat(CONFIRM_PAGE_SIZE - 1) {
        result += at(minOf(random.nextDouble(), random.nextDouble(), random.nextDouble()))
    }
    result += at(random.nextDouble())
    return result
}