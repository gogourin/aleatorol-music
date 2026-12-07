package com.example.aleatorolmusic
/*
再生バッグ語の「型検査」(docs/検索言語仕様.txt 第2節、第8節、第10.8節)。
構文木(BagAst)に型を付けて、置けない場所に置かれたものを見つける。
通れば、評価の設計図(BagPlan の BagSet)を返す。

入口は bagCheck(式の文字列)。字句解析 → 構文解析 → 型検査 をまとめて行い、
最初に見つかったエラー1件か、設計図を返す。

型の決まり方(仕様書 第2.3節の原則):
  型は「書かれた形」だけで決まる。評価の結果(集合が空かどうか、RAND で何が選ばれるか)は使わない。
  だから、ここで通った式は、評価のときに型エラーを起こさない。

型の一覧(仕様書 第2.1節) … 下の Typed の種類と対応する
  集合 / 範囲集合 / パターン集合 / 数値 / 割合 / 範囲 / パターン (+ 項目名)
*/
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate
import java.util.regex.PatternSyntaxException

/** 検査の結果。plan と error のどちらか一方だけが入る */
class BagCheckResult(
    /** 評価の設計図。エラーなら null */
    val plan: BagSet?,
    /** 最初のエラー。通ったら null */
    val error: BagError?,
    /** 式が使っている項目(X2 で、必要なデータだけを読むのに使う) */
    val usedFields: Set<BagField>
) {
    val ok: Boolean get() = error == null
}

/** 式の文字列を検査する(字句解析 → 構文解析 → 型検査) */
fun bagCheck(source: String): BagCheckResult {
    return try {
        val tokens = BagLexer(source).tokenize()
        val tree = BagParser(source, tokens).parseAll()
        val checker = BagChecker(source)
        val plan = checker.checkTop(tree)
        BagCheckResult(plan, null, checker.usedFields)
    } catch (e: BagException) {
        BagCheckResult(null, e.error, emptySet())
    }
}

class BagChecker(private val source: String) {
    private val posTable = BagPosTable(source)

    /** 式が使っている項目 */
    val usedFields = mutableSetOf<BagField>()

    // ---------- 型の付いた値 ----------

    private sealed class Typed {
        class TSet(val v: BagSet) : Typed()
        class TRangeSet(val v: BagRangeSet, val hasDate: Boolean) : Typed()
        class TPatSet(val v: BagPatternSet) : Typed()
        class TNum(val v: BagNum) : Typed()
        class TPercent(val v: BagNum) : Typed()
        class TRange(val v: BagRange, val hasDate: Boolean) : Typed()
        class TPat(val v: BagPattern) : Typed()
        class TField(val f: BagField) : Typed()
    }

    /** 型の日本語名(メッセージ用) */
    private fun typeName(t: Typed): String = when (t) {
        is Typed.TSet -> "集合"
        is Typed.TRangeSet -> "範囲集合"
        is Typed.TPatSet -> "パターン集合"
        is Typed.TNum -> "数値"
        is Typed.TPercent -> "割合"
        is Typed.TRange -> "範囲"
        is Typed.TPat -> "パターン"
        is Typed.TField -> "項目名"
    }

    // ---------- 小道具 ----------

    private fun fail(code: BagErrorCode, node: BagNode, message: String): Nothing =
        bagFail(code, posTable.at(node.start), message)

    /** 元の文字列での、その部品の書き方(メッセージに引用する) */
    private fun snip(node: BagNode): String = posTable.snippet(node.start, node.end)

    /** 「(5↑ は範囲です)」の形 */
    private fun isA(node: BagNode, t: Typed): String = "${snip(node)} は${typeName(t)}です"

    /** 書き方を比べるための形(空白を除いて、NFKC+小文字) */
    private fun keyOf(node: BagNode): String =
        bagNameKey(source.substring(node.start, node.end)).filterNot { it.isWhitespace() }

    // ============================================================
    // 入口: 最上位
    // ============================================================

    fun checkTop(root: BagNode): BagSet {
        val t = typeOf(root)
        if (t is Typed.TSet) return t.v
        bagFail(
            BagErrorCode.T3, null,
            "式の最上位は、曲の集合でなければなりません(${isA(root, t)})。"
        )
    }

    // ============================================================
    // 部品ごとの型付け
    // ============================================================

    private fun typeOf(node: BagNode): Typed = when (node) {
        is BagNode.NumLit -> Typed.TNum(BagNum.Lit(numberOf(node.text)))
        is BagNode.DateLit -> {
            val d = dateOf(node)
            Typed.TRange(BagRange(BagRangeOp.Eq, BagEnd.Day(d), null, false, "${BagRangeOp.Eq}:$d"), hasDate = true)
        }
        is BagNode.StrLit -> Typed.TPat(patternOf(BagMatch.Has, node))
        is BagNode.RegexLit -> Typed.TPat(regexOf(node))
        is BagNode.NameRef -> Typed.TField(node.field)
        is BagNode.Brace -> typeBrace(node)
        is BagNode.Range -> typeRange(node)
        is BagNode.Percent -> {
            val inner = typeOf(node.inner)
            if (inner !is Typed.TNum) {
                fail(BagErrorCode.T2, node, "% は数値に付けます(${isA(node.inner, inner)})。")
            }
            Typed.TPercent(inner.v)
        }
        is BagNode.Empty -> fail(BagErrorCode.T1, node, "引数が空です。")
        is BagNode.Call -> typeCall(node)
    }

    /** 数値リテラルの値。-0 は 0 にそろえる */
    private fun numberOf(text: String): Double {
        val d = text.toDouble()
        return if (d == 0.0) 0.0 else d
    }

    /** 日付リテラルの値。無い日付なら V2 */
    private fun dateOf(node: BagNode.DateLit): LocalDate {
        val (y, m, d) = node.parts
        try {
            return LocalDate.of(y.toInt(), m.toInt(), d.toInt())
        } catch (e: NumberFormatException) {
        } catch (e: DateTimeException) {
        }
        fail(BagErrorCode.V2, node, "${snip(node)} という日付はありません。")
    }

    /** 文字列のパターン。'...' なら探す語を正規化しておく */
    private fun patternOf(match: BagMatch, s: BagNode.StrLit): BagPattern {
        val text = if (s.quote == BagQuote.Single) normalizeName(s.text) else s.text
        val q = if (s.quote == BagQuote.Single) "'" else "\""
        return BagPattern(match, text, s.quote, null, "$match:$q$text")
    }

    /** 正規表現のパターン。コンパイルできなければ V1 */
    private fun regexOf(node: BagNode.RegexLit): BagPattern {
        val re = try {
            Regex(node.text)
        } catch (e: PatternSyntaxException) {
            fail(BagErrorCode.V1, node, "正規表現が正しくありません(${regexReason(e)})。")
        } catch (e: IllegalArgumentException) {
            fail(BagErrorCode.V1, node, "正規表現が正しくありません(${e.message})。")
        }
        return BagPattern(BagMatch.Regex, node.text, null, re, "Regex:${node.text}")
    }

    /** 正規表現のエラーを、よくあるものだけ日本語にする */
    private fun regexReason(e: PatternSyntaxException): String {
        val d = e.description ?: ""
        return when {
            d.startsWith("Unclosed character class") -> "[ が閉じていません"
            d.startsWith("Unclosed group") -> "( が閉じていません"
            d.startsWith("Unmatched closing ')'") -> ") に対応する ( がありません"
            d.startsWith("Dangling meta character") -> "繰り返しの記号 ${e.pattern.getOrNull(e.index) ?: ""} の前に、繰り返す文字がありません"
            d.startsWith("Illegal repetition") -> "{ の使い方が正しくありません。文字としての { は \\{ と書きます"
            d.contains("escape sequence") -> "\\ の使い方が正しくありません"
            else -> d
        }
    }

    // ---------- {...} ----------

    private fun typeBrace(node: BagNode.Brace): Typed {
        // 要素を1つずつ型付けして、数・範囲・パターンに分ける
        val typed = node.elems.map { el ->
            val t = typeOf(el)
            when (t) {
                is Typed.TNum, is Typed.TRange, is Typed.TPat -> {}
                is Typed.TPercent -> percentMisplaced(el)
                else -> fail(
                    BagErrorCode.T2, el,
                    "{…} の中には、数・範囲・パターンだけを置けます(${isA(el, t)})。"
                )
            }
            el to t
        }
        // パターンと、数・範囲の混在は T2
        val firstIsPattern = typed.firstOrNull()?.second is Typed.TPat
        for ((el, t) in typed) {
            if ((t is Typed.TPat) != firstIsPattern) {
                fail(BagErrorCode.T2, el, "{…} の中に、パターンと数値(範囲)を混ぜることはできません。")
            }
        }
        if (firstIsPattern) {
            val pats = typed.map { (it.second as Typed.TPat).v }.distinctBy { it.key }
            return Typed.TPatSet(BagPatternSet.Lit(pats))
        }
        if (typed.all { it.second is Typed.TNum }) {
            return Typed.TSet(BagSet.Lit(typed.map { (it.second as Typed.TNum).v }))
        }
        // 範囲が1つ以上ある → 範囲集合。数は「一致」の範囲にする
        var hasDate = false
        val ranges = typed.map { (el, t) ->
            when (t) {
                is Typed.TRange -> { if (t.hasDate) hasDate = true; t.v }
                is Typed.TNum -> eqRange(el, t.v)
                else -> error("ここには来ない")
            }
        }.distinctBy { it.key }
        return Typed.TRangeSet(BagRangeSet.Lit(ranges), hasDate)
    }

    // ---------- 範囲 ----------

    private fun typeRange(node: BagNode.Range): Typed {
        val a = node.a?.let { endOf(it) }
        val b = node.b?.let { endOf(it) }
        val hasDate = a is BagEnd.Day || b is BagEnd.Day
        val key = when (node.op) {
            BagRangeOp.NullOnly -> "?"
            BagRangeOp.Between -> {
                // 3〜7 と 7〜3 は同じ。端の書き方を並べ替えてから key にする
                val ends = listOf(endKey(node.a!!, a!!), endKey(node.b!!, b!!)).sorted()
                "${ends[0]}〜${ends[1]}" + (if (node.orNull) "?" else "")
            }
            else -> "${node.op}:${endKey(node.a!!, a!!)}" + (if (node.orNull) "?" else "")
        }
        return Typed.TRange(BagRange(node.op, a, b, node.orNull, key), hasDate)
    }

    /** 範囲の端。数値か日付だけ */
    private fun endOf(node: BagNode): BagEnd {
        if (node is BagNode.DateLit) return BagEnd.Day(dateOf(node))
        return when (val t = typeOf(node)) {
            is Typed.TNum -> BagEnd.Num(t.v)
            is Typed.TPercent -> percentMisplaced(node)
            else -> fail(BagErrorCode.T2, node, "範囲の記号は、数値か日付に付けます(${isA(node, t)})。")
        }
    }

    /** 数値を「一致」の範囲にする(範囲の場所に数値だけがあるとき。SRCH(t,7) は 7 秒ちょうど) */
    private fun eqRange(node: BagNode, n: BagNum): BagRange {
        val end = BagEnd.Num(n)
        return BagRange(BagRangeOp.Eq, end, null, false, "${BagRangeOp.Eq}:" + endKey(node, end))
    }

    private fun endKey(node: BagNode, end: BagEnd): String = when (end) {
        is BagEnd.Day -> end.date.toString()
        is BagEnd.Num -> when (val n = end.num) {
            is BagNum.Lit -> BigDecimal(n.value.toString()).stripTrailingZeros().toPlainString()
            is BagNum.Len -> keyOf(node)
        }
    }

    // ============================================================
    // 置き場所ごとの変換(仕様書 第2.2節)
    // ============================================================

    private fun percentMisplaced(node: BagNode): Nothing =
        fail(BagErrorCode.T7, node, "% は、SMALLEST / BIGGEST / RAND の個数(N)にだけ使えます。")

    /** 集合の場所 */
    private fun asSet(t: Typed, node: BagNode, where: String): BagSet = when (t) {
        is Typed.TSet -> t.v
        is Typed.TPercent -> percentMisplaced(node)
        is Typed.TRangeSet -> fail(
            BagErrorCode.T2, node,
            "${where}には、曲の集合が必要です(${isA(node, t)}。曲IDの範囲は SRCH(sgid,{1〜100}) のように書きます)。"
        )
        else -> fail(BagErrorCode.T2, node, "${where}には、曲の集合が必要です(${isA(node, t)})。")
    }

    /**
     * 範囲の場所。
     * @param label   メッセージに出す名前(項目名、または「作曲度」など)
     * @param dateOk  日付を置けるか(chk だけ true)
     */
    private fun asRangeSpec(t: Typed, node: BagNode, label: String, dateOk: Boolean): BagRangeSpec = when (t) {
        is Typed.TNum -> BagRangeSpec.One(eqRange(node, t.v))
        is Typed.TRange -> {
            if (t.hasDate && !dateOk) {
                fail(BagErrorCode.T6, node, "$label には日付は使えません(日付は chk だけです)。")
            }
            BagRangeSpec.One(t.v)
        }
        is Typed.TSet -> BagRangeSpec.OfSet(t.v)
        is Typed.TRangeSet -> {
            if (t.hasDate && !dateOk) {
                fail(BagErrorCode.T6, node, "$label には、日付を含みうる範囲集合は置けません(日付は chk だけです)。")
            }
            BagRangeSpec.OfRangeSet(t.v)
        }
        is Typed.TPercent -> percentMisplaced(node)
        else -> fail(BagErrorCode.T2, node, "$label には、数値の範囲が必要です(${isA(node, t)})。")
    }

    /** パターンの場所 */
    private fun asPatternSet(t: Typed, node: BagNode, label: String): BagPatternSet = when (t) {
        is Typed.TPat -> BagPatternSet.Lit(listOf(t.v))
        is Typed.TPatSet -> t.v
        is Typed.TPercent -> percentMisplaced(node)
        is Typed.TSet -> fail(BagErrorCode.T2, node, "$label にはパターンが必要です(${snip(node)} は数の集合です)。")
        else -> fail(BagErrorCode.T2, node, "$label にはパターンが必要です(${isA(node, t)})。")
    }

    /** N の場所(個数か割合) */
    private fun asCount(t: Typed, node: BagNode, where: String): BagCount = when (t) {
        is Typed.TNum -> BagCount(t.v, percent = false)
        is Typed.TPercent -> BagCount(t.v, percent = true)
        else -> fail(
            BagErrorCode.T2, node,
            "${where}には、個数(数値か、30% のような割合)が必要です(${isA(node, t)})。"
        )
    }

    // ============================================================
    // 関数
    // ============================================================

    /** 引数の数がちょうど n 個で、空欄が無いこと */
    private fun requireExact(call: BagNode.Call, n: Int) {
        val name = call.func.canonical
        val args = call.args
        if (args.size != n) {
            val msg = if (n == 0) "$name には引数を書きません。" else
                "$name には、引数が${n}つ必要です(${args.size}つあります)。"
            fail(BagErrorCode.T1, call, msg)
        }
        requireNotEmpty(call, 0 until n)
    }

    /** 必須の位置(indices)に空欄が無いこと */
    private fun requireNotEmpty(call: BagNode.Call, indices: IntRange) {
        for (i in indices) {
            val a = call.args.getOrNull(i) ?: continue
            if (a is BagNode.Empty) {
                fail(BagErrorCode.T1, a, "${call.func.canonical} の${i + 1}番目の引数が空です(必須の引数です)。")
            }
        }
    }

    /** 「AND の2番目の引数」のような、メッセージ用の場所の名前 */
    private fun argWhere(call: BagNode.Call, i: Int) = "${call.func.canonical} の${i + 1}番目の引数"

    private fun typeCall(call: BagNode.Call): Typed = when (call.func) {
        BagFunc.ALL -> { requireExact(call, 0); Typed.TSet(BagSet.All) }
        BagFunc.AND, BagFunc.OR, BagFunc.SUB -> typeSetOp(call)
        BagFunc.NOT -> {
            requireExact(call, 1)
            Typed.TSet(BagSet.Not(asSet(typeOf(call.args[0]), call.args[0], argWhere(call, 0))))
        }
        BagFunc.SRCH -> typeSrch(call)
        BagFunc.SMALLEST, BagFunc.SMALLEST_NULL_FIRST, BagFunc.BIGGEST, BagFunc.BIGGEST_NULL_FIRST -> typeTop(call)
        BagFunc.RAND -> typeRand(call)
        BagFunc.LEN -> typeLen(call)
        BagFunc.HAS, BagFunc.EXACT, BagFunc.STARTS, BagFunc.ENDS -> typeWrap(call)
    }

    /** AND / OR / SUB。2つ以上。3つ目以降の空欄は無視する */
    private fun typeSetOp(call: BagNode.Call): Typed {
        val name = call.func.canonical
        requireNotEmpty(call, 0..1)
        val present = call.args.withIndex().filter { it.value !is BagNode.Empty }
        if (present.size < 2) {
            fail(BagErrorCode.T1, call, "$name には、引数が2つ以上必要です(${present.size}つしかありません)。")
        }
        val sets = present.map { (i, a) -> asSet(typeOf(a), a, argWhere(call, i)) }
        return Typed.TSet(
            when (call.func) {
                BagFunc.AND -> BagSet.And(sets)
                BagFunc.OR -> BagSet.Or(sets)
                else -> BagSet.Sub(sets)
            }
        )
    }

    /** SRCH(項目, 値, 追加の引数…) */
    private fun typeSrch(call: BagNode.Call): Typed {
        val args = call.args
        if (args.size < 2) {
            fail(
                BagErrorCode.T1, call,
                "SRCH には、項目と範囲(またはパターン)の2つが必要です(${args.size}つしかありません)。"
            )
        }
        requireNotEmpty(call, 0..1)

        // 1つ目: 項目名
        val fieldNode = args[0]
        val ft = typeOf(fieldNode)
        if (ft !is Typed.TField) {
            fail(BagErrorCode.T2, fieldNode, "SRCH の1番目には、項目名(t や sgnm など)を書きます(${isA(fieldNode, ft)})。")
        }
        val field = ft.f
        val name = field.canonical
        usedFields.add(field)

        // 3つ目以降を取れない項目
        if (args.size > 2 && !field.extras) {
            fail(
                BagErrorCode.T5, args[2],
                "$name は3つ目以降の引数を取れません(取れるのは cpid cpnm ctid content だけです)。"
            )
        }

        // 2つ目: 値
        val valueNode = args[1]
        val vt = typeOf(valueNode)
        var range: BagRangeSpec? = null
        var pattern: BagPatternSet? = null
        when (field.kind) {
            BagFieldKind.Number -> range = asRangeSpec(vt, valueNode, name, dateOk = field == BagField.CHK)
            BagFieldKind.Text -> pattern = asPatternSet(vt, valueNode, name)
            BagFieldKind.Both -> {
                if (vt is Typed.TPat || vt is Typed.TPatSet) pattern = asPatternSet(vt, valueNode, name)
                else range = asRangeSpec(vt, valueNode, "$name(${degreeName(field)})", dateOk = false)
            }
        }

        // 3つ目以降: 役割名・関わり方名のパターン と 度数の範囲(どちらも0〜1個。順番は自由)
        var extraPattern: BagPatternSet? = null
        var extraRange: BagRangeSpec? = null
        for (i in 2 until args.size) {
            val a = args[i]
            if (a is BagNode.Empty) continue   // あってもなくてもよい位置の空欄
            val t = typeOf(a)
            when (t) {
                is Typed.TPat, is Typed.TPatSet -> {
                    if (extraPattern != null) {
                        fail(BagErrorCode.T9, a, "SRCH の追加の引数に、パターンが2つあります(パターンは0〜1個です)。")
                    }
                    extraPattern = asPatternSet(t, a, nameOfExtraPattern(field))
                }
                is Typed.TNum, is Typed.TRange, is Typed.TSet, is Typed.TRangeSet -> {
                    if (extraRange != null) {
                        fail(BagErrorCode.T9, a, "SRCH の追加の引数に、範囲が2つあります(範囲は0〜1個です)。")
                    }
                    extraRange = asRangeSpec(t, a, degreeName(field), dateOk = false)
                }
                is Typed.TPercent -> percentMisplaced(a)
                else -> fail(
                    BagErrorCode.T2, a,
                    "SRCH の${i + 1}番目には、${nameOfExtraPattern(field)}のパターンか、${degreeName(field)}の範囲を書きます(${isA(a, t)})。"
                )
            }
        }
        return Typed.TSet(BagSet.Srch(field, range, pattern, extraPattern, extraRange))
    }

    /** 度数の名前。作者の側は作曲度、コンテンツの側は関連度 */
    private fun degreeName(f: BagField): String = when (f) {
        BagField.CPID, BagField.CPNM, BagField.ROLE -> "作曲度"
        else -> "関連度"
    }

    private fun nameOfExtraPattern(f: BagField): String = when (f) {
        BagField.CPID, BagField.CPNM -> "役割名"
        else -> "関わり方名"
    }

    /** SMALLEST / BIGGEST(? 付きも)(項目, N, 集合) */
    private fun typeTop(call: BagNode.Call): Typed {
        requireExact(call, 3)
        val name = call.func.canonical
        val fieldNode = call.args[0]
        val ft = typeOf(fieldNode)
        if (ft !is Typed.TField) {
            fail(BagErrorCode.T2, fieldNode, "$name の1番目には、項目名(t や aff など)を書きます(${isA(fieldNode, ft)})。")
        }
        val field = ft.f
        if (!field.sortable) {
            val why = when {
                field == BagField.BPM -> "BPM の区間で比べる項目です。bpmlo や bpmhi を使ってください"
                field.kind != BagFieldKind.Number -> "数値の項目ではありません"
                else -> "1曲に値が複数ある項目です"
            }
            fail(BagErrorCode.T4, fieldNode, "$name では ${field.canonical} は使えません($why)。")
        }
        usedFields.add(field)
        val n = asCount(typeOf(call.args[1]), call.args[1], argWhere(call, 1))
        val of = asSet(typeOf(call.args[2]), call.args[2], argWhere(call, 2))
        val biggest = call.func == BagFunc.BIGGEST || call.func == BagFunc.BIGGEST_NULL_FIRST
        val nullFirst = call.func == BagFunc.SMALLEST_NULL_FIRST || call.func == BagFunc.BIGGEST_NULL_FIRST
        return Typed.TSet(BagSet.Top(field, n, of, biggest, nullFirst))
    }

    /** RAND(N, 集合 / 範囲集合 / パターン集合)。戻り値は2つ目と同じ種類 */
    private fun typeRand(call: BagNode.Call): Typed {
        requireExact(call, 2)
        val n = asCount(typeOf(call.args[0]), call.args[0], argWhere(call, 0))
        val xNode = call.args[1]
        return when (val x = typeOf(xNode)) {
            is Typed.TSet -> Typed.TSet(BagSet.Rand(n, x.v))
            is Typed.TRangeSet -> Typed.TRangeSet(BagRangeSet.Rand(n, x.v), x.hasDate)
            is Typed.TPatSet -> Typed.TPatSet(BagPatternSet.Rand(n, x.v))
            is Typed.TPercent -> percentMisplaced(xNode)
            else -> fail(
                BagErrorCode.T2, xNode,
                "RAND の2番目の引数には、集合・範囲集合・パターン集合のどれかが必要です(${isA(xNode, x)})。"
            )
        }
    }

    /** LEN(集合 / 範囲集合 / パターン集合) → 数値 */
    private fun typeLen(call: BagNode.Call): Typed {
        requireExact(call, 1)
        val xNode = call.args[0]
        val of: BagCollection = when (val x = typeOf(xNode)) {
            is Typed.TSet -> x.v
            is Typed.TRangeSet -> x.v
            is Typed.TPatSet -> x.v
            is Typed.TPercent -> percentMisplaced(xNode)
            else -> fail(
                BagErrorCode.T2, xNode,
                "LEN の引数には、集合・範囲集合・パターン集合のどれかが必要です(${isA(xNode, x)})。"
            )
        }
        return Typed.TNum(BagNum.Len(of))
    }

    /** HAS / EXACT / STARTS / ENDS(文字列) → パターン */
    private fun typeWrap(call: BagNode.Call): Typed {
        requireExact(call, 1)
        val name = call.func.canonical
        val a = call.args[0]
        if (a is BagNode.RegexLit) {
            fail(
                BagErrorCode.T8, a,
                "正規表現には $name は使えません(⦑…⦒ はそのままで部分一致です。端は ^ や $ で指定します)。"
            )
        }
        if (a !is BagNode.StrLit) {
            fail(BagErrorCode.T2, a, "$name には、\"…\" か '…' の文字列を1つだけ渡します(${isA(a, typeOf(a))})。")
        }
        val match = when (call.func) {
            BagFunc.HAS -> BagMatch.Has
            BagFunc.EXACT -> BagMatch.Exact
            BagFunc.STARTS -> BagMatch.Starts
            else -> BagMatch.Ends
        }
        return Typed.TPat(patternOf(match, a))
    }
}
