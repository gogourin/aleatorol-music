package com.example.aleatorolmusic
/*
メインのバッグA・B の置き場(docs/ライブラリモード仕様.txt 第6節)。
設定の保存場所(SharedPreferences「aleatorol_main_bags」)に持つ。DB の外なので、DB のバックアップ・復元の対象ではない。

保存するもの(A と B で同じ形):
  bagA / bagB             式(1行化した文字列。空なら、まだ何も置いていない)
  bagASource / bagBSource コピー元の再生バッグの id。「押し込み」が外れたら -1
  bagALang / bagBLang     式の言語のバージョン(langVersion)

A・B は式のコピー(参照ではない)。元の再生バッグを直したり消したりしても、A・B の式は変わらない。

押し込み(ライブラリの一覧で、[A]ボタンが押し込まれたままに見えること):
  ・[A]で複製したとき、コピー元の id を bagASource に書く(押し込まれる)
  ・次のときに -1 にする(外れる)。一度外れたら、もう判定しない
      - コピー元の再生バッグを、変更ありで保存したとき(onBagSaved)
      - A を手でいじったとき(手で書く欄は N1 で作る。そのときに -1 にすること)
      - 別のバッグで[A]を押したとき(押し込みがそちらへ移る)
  ・念のため、表示のときは「A の式 = そのバッグの式を1行化したもの」も確かめる(isPressed)。
    古いバックアップを戻したなどで、同じ id の別のバッグがあっても、押し込まれに見えないように。

A・B を読んで再生するのは P2(まだ作っていない)。
*/
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val MAIN_BAGS_PREFS_NAME = "aleatorol_main_bags"

/** A か B か */
enum class MainSlot(val key: String, val label: String) { A("bagA", "A"), B("bagB", "B") }

/**
 * バッグA(か B)の中身。
 * @param text     式(1行化したもの)。空ならまだ何も置いていない
 * @param sourceId 押し込まれている再生バッグの id。外れていれば -1
 * @param lang     式の言語のバージョン
 */
data class MainBag(val text: String, val sourceId: Long, val lang: Int)

/** A と B の両方 */
data class MainBags(val a: MainBag, val b: MainBag) {
    fun of(slot: MainSlot): MainBag = if (slot == MainSlot.A) a else b

    /** この再生バッグの[A]か[B]が、押し込まれているか */
    fun isPressed(slot: MainSlot, bag: PlayBag): Boolean {
        val m = of(slot)
        return m.sourceId == bag.id && m.text == bagOneLine(bag.expression)
    }
}

/**
 * A・B の読み書きの窓口。アプリ全体で1つ。
 * 中身は StateFlow で持っているので、画面は state を見ていれば、変わったときに勝手に描き直される。
 */
object MainBagsStore {
    private var flow: MutableStateFlow<MainBags>? = null

    /** 今の A・B(初めて呼んだときに、設定の保存場所から読む) */
    fun state(context: Context): StateFlow<MainBags> = ensure(context).asStateFlow()

    /** 再生バッグの式を1行化して、A(か B)に複製し、押し込む */
    fun copyFrom(context: Context, slot: MainSlot, bag: PlayBag) {
        val f = ensure(context)
        val m = MainBag(bagOneLine(bag.expression), bag.id, bag.langVersion)
        f.value = if (slot == MainSlot.A) f.value.copy(a = m) else f.value.copy(b = m)
        write(context, slot, m)
    }

    /** 再生バッグを変更ありで保存したときに呼ぶ。そのバッグが押し込まれていれば外す */
    fun onBagSaved(context: Context, bagId: Long) {
        val f = ensure(context)
        for (slot in MainSlot.values()) {
            val m = f.value.of(slot)
            if (m.sourceId == bagId) {
                val off = m.copy(sourceId = -1)
                f.value = if (slot == MainSlot.A) f.value.copy(a = off) else f.value.copy(b = off)
                write(context, slot, off)
            }
        }
    }

    @Synchronized
    private fun ensure(context: Context): MutableStateFlow<MainBags> =
        flow ?: MutableStateFlow(read(context)).also { flow = it }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(MAIN_BAGS_PREFS_NAME, Context.MODE_PRIVATE)

    private fun read(context: Context): MainBags {
        val p = prefs(context)
        fun one(slot: MainSlot) = MainBag(
            p.getString(slot.key, "") ?: "",
            p.getLong(slot.key + "Source", -1L),
            p.getInt(slot.key + "Lang", BAG_LANG_VERSION)
        )
        return MainBags(one(MainSlot.A), one(MainSlot.B))
    }

    private fun write(context: Context, slot: MainSlot, m: MainBag) {
        prefs(context).edit()
            .putString(slot.key, m.text)
            .putLong(slot.key + "Source", m.sourceId)
            .putInt(slot.key + "Lang", m.lang)
            .apply()
    }
}
