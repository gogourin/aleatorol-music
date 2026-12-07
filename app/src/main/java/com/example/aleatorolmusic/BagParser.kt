package com.example.aleatorolmusic
/*
再生バッグ語の「構文解析」(docs/検索言語仕様.txt 第7節、第10.1節の③)。
字句の列(BagLexer)から、構文木(BagAst)を作る。

ここで見つけるエラー:
  S1 括弧の対応がとれない / S3 知らない名前 / S4 想定外の字句・区切りの抜け
型(集合か、範囲か…)は、まだ見ない。それは BagChecker の仕事。

文法(ざっくり):
  値     = ?                          … NULL のみ
         | 前置きの記号 項               … >5  <=3  =7  ≥2
         | 項 [後ろの記号]              … 5↑  5以上  5〜7  30%  7?
  項     = 数値 | 日付 | 文字列 | 正規表現 | {値, 値, ...} | 名前(値, 値, ...) | 名前
  範囲の後ろには ? を付けられる(「または NULL」)。
*/

class BagParser(private val source: String, private val tokens: List<BagToken>) {
    private val posTable = BagPosTable(source)
    private var p = 0

    private fun peek(): BagToken = tokens[p]
    private fun next(): BagToken = tokens[p++]

    private fun fail(code: BagErrorCode, at: Int, message: String): Nothing =
        bagFail(code, posTable.at(at), message)

    /** 式全体を読む。最後まで読み切れなければエラー */
    fun parseAll(): BagNode {
        if (peek().kind == BagTok.Eof) {
            fail(BagErrorCode.S4, 0, "式が空です。")
        }
        val node = parseValue()
        val t = peek()
        when (t.kind) {
            BagTok.Eof -> {}
            BagTok.RParen -> fail(BagErrorCode.S1, t.start, "${t.text} に対応する開き括弧がありません。")
            BagTok.RBrace -> fail(BagErrorCode.S1, t.start, "} に対応する { がありません。")
            BagTok.Comma -> fail(
                BagErrorCode.S4, t.start,
                "式は1つだけ書けます。複数の条件は AND(…,…) や OR(…,…) でまとめてください。"
            )
            else -> fail(BagErrorCode.S4, t.start, "ここで式が終わるはずです。区切りの , か括弧が抜けていませんか?")
        }
        return node
    }

    // ---------- 値(範囲の記号まで含む) ----------

    private fun parseValue(): BagNode {
        val t = peek()
        when (t.kind) {
            BagTok.Question -> {
                next()
                return BagNode.Range(BagRangeOp.NullOnly, null, null, orNull = true, t.start, t.end)
            }
            BagTok.Eq, BagTok.Gt, BagTok.Lt, BagTok.Ge, BagTok.Le -> {
                next()
                val op = when (t.kind) {
                    BagTok.Eq -> BagRangeOp.Eq
                    BagTok.Gt -> BagRangeOp.Gt
                    BagTok.Lt -> BagRangeOp.Lt
                    BagTok.Ge -> BagRangeOp.Ge
                    else -> BagRangeOp.Le
                }
                val x = parseOperand(t)
                return withQuestion(BagNode.Range(op, x, null, orNull = false, t.start, x.end))
            }
            else -> {}
        }

        val base = parseAtom()
        val n = peek()
        return when {
            n.kind == BagTok.Up -> {
                next(); withQuestion(BagNode.Range(BagRangeOp.Ge, base, null, false, base.start, n.end))
            }
            n.kind == BagTok.Down -> {
                next(); withQuestion(BagNode.Range(BagRangeOp.Le, base, null, false, base.start, n.end))
            }
            n.kind == BagTok.Name && n.text in SUFFIX_WORDS -> {
                next(); withQuestion(BagNode.Range(SUFFIX_WORDS.getValue(n.text), base, null, false, base.start, n.end))
            }
            n.kind == BagTok.Tilde -> {
                next()
                val y = parseOperand(n)
                withQuestion(BagNode.Range(BagRangeOp.Between, base, y, false, base.start, y.end))
            }
            n.kind == BagTok.Percent -> {
                next(); BagNode.Percent(base, base.start, n.end)
            }
            // 7? は =7? と同じ(数値・日付・関数の結果の後ろの ? だけ)
            n.kind == BagTok.Question && (base is BagNode.NumLit || base is BagNode.DateLit || base is BagNode.Call) -> {
                next(); BagNode.Range(BagRangeOp.Eq, base, null, orNull = true, base.start, n.end)
            }
            else -> base
        }
    }

    /** 範囲の後ろに ? があれば「または NULL」にする */
    private fun withQuestion(r: BagNode.Range): BagNode.Range {
        val q = peek()
        if (q.kind != BagTok.Question) return r
        next()
        return BagNode.Range(r.op, r.a, r.b, orNull = true, r.start, q.end)
    }

    /** 範囲の記号(> や 〜)の後ろの項。無ければエラー */
    private fun parseOperand(op: BagToken): BagNode {
        val t = peek()
        if (t.kind == BagTok.Eof || t.kind == BagTok.Comma || t.kind == BagTok.RParen || t.kind == BagTok.RBrace) {
            fail(BagErrorCode.S4, op.start, "範囲の記号の後ろに、数値か日付がありません。")
        }
        return parseAtom()
    }

    // ---------- 項 ----------

    private fun parseAtom(): BagNode {
        val t = peek()
        return when (t.kind) {
            BagTok.Number -> { next(); BagNode.NumLit(t.text, t.start, t.end) }
            BagTok.Date -> { next(); BagNode.DateLit(t.dateParts!!, t.start, t.end) }
            BagTok.Str -> { next(); BagNode.StrLit(t.text, t.quote!!, t.start, t.end) }
            BagTok.Regex -> { next(); BagNode.RegexLit(t.text, t.start, t.end) }
            BagTok.LBrace -> parseBrace()
            BagTok.Name -> {
                next()
                if (peek().kind == BagTok.LParen) parseCall(t) else nameRef(t)
            }
            BagTok.LParen -> fail(
                BagErrorCode.S4, t.start,
                "ここに括弧は書けません。括弧は関数名の後ろ(AND(…) など)にだけ書きます。"
            )
            BagTok.Eof -> fail(BagErrorCode.S4, t.start, "式が途中で終わっています。")
            else -> fail(BagErrorCode.S4, t.start, "ここに「${source.substring(t.start, t.end)}」は書けません。")
        }
    }

    /** 括弧の付かない名前。項目名として引く。見つからなければ S3 */
    private fun nameRef(t: BagToken): BagNode {
        BagField.find(t.text)?.let { return BagNode.NameRef(it, t.start, t.end) }
        BagFunc.find(t.text)?.let {
            fail(BagErrorCode.S3, t.start, "${t.text} は関数です。${t.text}(…) のように括弧を付けてください。")
        }
        if (t.text in SUFFIX_WORDS) {
            fail(BagErrorCode.S3, t.start, "${t.text} は、5${t.text} のように数の後ろに付けて使います。")
        }
        val hint = bagSuggest(t.text, BagField.allNames)
        fail(
            BagErrorCode.S3, t.start,
            "${t.text} という項目はありません。" + (hint?.let { "もしかして $it ですか?" } ?: "")
        )
    }

    /** 関数の呼び出し。name は関数名の字句。今は ( か [ の位置にいる */
    private fun parseCall(name: BagToken): BagNode {
        val func = BagFunc.find(name.text) ?: run {
            if (BagField.find(name.text) != null) {
                fail(BagErrorCode.S3, name.start, "${name.text} は項目名です。関数ではないので、後ろに括弧は付けません。")
            }
            val hint = bagSuggest(name.text, BagFunc.allNames)
            fail(
                BagErrorCode.S3, name.start,
                "${name.text} という名前の関数はありません。" + (hint?.let { "もしかして $it ですか?" } ?: "")
            )
        }
        val open = next()   // ( か [
        val args = mutableListOf<BagNode>()
        if (peek().kind == BagTok.RParen) {
            closeParen(open)
            return BagNode.Call(func, args, name.start, tokens[p - 1].end)
        }
        while (true) {
            val t = peek()
            if (t.kind == BagTok.Comma || t.kind == BagTok.RParen) {
                args.add(BagNode.Empty(t.start, t.end))   // 空欄の引数
            } else {
                if (t.kind == BagTok.Eof) unclosed(open)
                args.add(parseValue())
            }
            val sep = peek()
            when (sep.kind) {
                BagTok.Comma -> next()
                BagTok.RParen -> {
                    closeParen(open)
                    return BagNode.Call(func, args, name.start, tokens[p - 1].end)
                }
                BagTok.Eof -> unclosed(open)
                BagTok.RBrace -> fail(BagErrorCode.S1, sep.start, "${open.text} に対応する閉じ括弧の前に } があります。")
                else -> fail(BagErrorCode.S4, sep.start, "区切りの , が抜けています。")
            }
        }
    }

    /** 閉じ括弧を読む。( には )、[ には ] が対応していること */
    private fun closeParen(open: BagToken) {
        val close = next()
        val want = if (open.text == "(") ")" else "]"
        if (close.text != want) {
            fail(BagErrorCode.S1, close.start, "${open.text} に対応する閉じ括弧は $want です(${close.text} になっています)。")
        }
    }

    private fun unclosed(open: BagToken): Nothing {
        val want = if (open.text == "(") ")" else "]"
        fail(BagErrorCode.S1, open.start, "${open.text} に対応する $want がありません。")
    }

    /** {...}。空の要素は無視する( {1,,2} = {1,2} ) */
    private fun parseBrace(): BagNode {
        val open = next()
        val elems = mutableListOf<BagNode>()
        while (true) {
            val t = peek()
            when (t.kind) {
                BagTok.Comma -> { next(); continue }
                BagTok.RBrace -> { next(); return BagNode.Brace(elems, open.start, t.end) }
                BagTok.Eof -> fail(BagErrorCode.S1, open.start, "{ に対応する } がありません。")
                BagTok.RParen -> fail(BagErrorCode.S1, t.start, "{ に対応する } の前に ${t.text} があります。")
                else -> {}
            }
            elems.add(parseValue())
            val sep = peek()
            when (sep.kind) {
                BagTok.Comma, BagTok.RBrace -> {}
                BagTok.Eof -> fail(BagErrorCode.S1, open.start, "{ に対応する } がありません。")
                BagTok.RParen -> fail(BagErrorCode.S1, sep.start, "{ に対応する } の前に ${sep.text} があります。")
                else -> fail(BagErrorCode.S4, sep.start, "区切りの , が抜けています。")
            }
        }
    }

    companion object {
        /** 数の後ろに付ける言葉(仕様書 第4.1節) */
        val SUFFIX_WORDS = mapOf(
            "以上" to BagRangeOp.Ge,
            "以下" to BagRangeOp.Le,
            "超" to BagRangeOp.Gt,
            "未満" to BagRangeOp.Lt
        )
    }
}
