package com.example.aleatorolmusic
/*
通常モードの「簡単に書く」の画面部分(計算は SimpleBag.kt。docs/通常モード仕様.txt 第7節)。
A(か B)の入力欄の下の[A を簡単に書く]で開く。見た目は仮(開発者の依頼 2026-12-15「実物を見てから」)。

  ・欄を書くと、下に「できる式」がすぐ出る(書いた欄の値は A・B で別々に覚えておく。次に開いたときも残っている)
  ・[A に書く]で、A の中身をその式に置き換える(出やすさは変えない)。
    A に別の式が入っているときは、押し間違いを防ぐため「本当に置き換える」の2回押し
  ・式は念のため検査(bagCheck)してから書く。通らなければ書かずに理由を出す(ふつうは起きない)
*/
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 「簡単に書く」の欄。slot = A か B / current = いまの A(か B)の式 / onClose = 閉じる */
@Composable
fun SimpleBagPanel(slot: MainSlot, current: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var form by remember(slot) { mutableStateOf(loadSimpleBagForm(context, slot)) }
    var confirming by remember { mutableStateOf(false) }   // 「本当に置き換える」を出しているか
    var note by remember { mutableStateOf<String?>(null) }

    // 欄を変えたら、すぐ覚えておく(閉じても、アプリを開き直しても残る)
    fun update(f: SimpleBagForm) {
        form = f
        confirming = false
        note = null
        saveSimpleBagForm(context, slot, f)
    }

    val result = buildSimpleBag(form)

    // A(か B)に書く。検査を通った式だけ
    fun write(expr: String) {
        val err = bagCheck(expr).error
        if (err != null) {
            note = "式を作れませんでした: ${err.message}"
            return
        }
        MainBagsStore.setText(context, slot, expr)
        confirming = false
        note = "${slot.label} に書きました(次の再生開始から効きます)"
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .border(2.dp, AppColors.Blue, RoundedCornerShape(8.dp))
            .padding(12.dp)
    ) {
        Text("${slot.label} を簡単に書く", color = AppColors.White, fontSize = 16.sp)

        // ---- 絞り込み ----
        Text("絞り込み(書いた欄すべてに当てはまる曲。空欄の欄では絞り込まない)", color = AppColors.DarkWhite, fontSize = 13.sp,
            modifier = Modifier.padding(top = 8.dp))
        SimpleField("曲名(別名も。含む)", form.title) { update(form.copy(title = it)) }
        SimpleField("作者(表示作者か、作者の名義。含む)", form.author) { update(form.copy(author = it)) }
        SimpleField("作者の役割(含む。例: 歌唱)", form.role) { update(form.copy(role = it)) }
        SimpleField("コンテンツ(含む。子孫のコンテンツの曲も)", form.content) { update(form.copy(content = it)) }
        SimpleField("関連性(含む。例: ゲームに収録)", form.relation) { update(form.copy(relation = it)) }
        SimplePair("長さ(秒)", "最低(以上)", form.minSec, { update(form.copy(minSec = it)) },
            "最高(以下)", form.maxSec, { update(form.copy(maxSec = it)) })
        SimplePair("アツさ(-2.0〜2.0)", "下限(以上)", form.hotMin, { update(form.copy(hotMin = it)) },
            "上限(以下)", form.hotMax, { update(form.copy(hotMax = it)) })

        // ---- 除外 ----
        Text("除外(どれか1つでも当てはまれば除く。空欄の欄では除外しない)", color = AppColors.DarkWhite, fontSize = 13.sp,
            modifier = Modifier.padding(top = 16.dp))
        SimpleField("曲名(別名も。含む)", form.exTitle) { update(form.copy(exTitle = it)) }
        SimpleField("作者(表示作者か、作者の名義。含む)", form.exAuthor) { update(form.copy(exAuthor = it)) }
        SimpleField("コンテンツ(含む。子孫のコンテンツの曲も)", form.exContent) { update(form.copy(exContent = it)) }
        FieldLabel("カバー")
        SimpleCover.values().forEach { c ->
            RadioRow(c.label, form.exCover == c) { update(form.copy(exCover = c)) }
        }

        // ---- できる式と、書くボタン ----
        FieldLabel("できる式")
        val expr = result.expr
        Text(expr ?: (result.error ?: ""), color = if (expr != null) AppColors.White else AppColors.Red, fontSize = 13.sp)
        Row(
            Modifier.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (confirming && expr != null) {
                AppButton("本当に置き換える", { write(expr) }, red = true, compact = true)
                AppButton("やめる", { confirming = false }, compact = true)
            } else {
                AppButton("${slot.label} に書く", {
                    // いまの中身が空か、同じ式なら、そのまま書く。別の式が入っていれば2回押し
                    if (expr != null) {
                        if (current.isBlank() || current == expr) write(expr) else confirming = true
                    }
                }, enabled = expr != null, compact = true)
                AppButton("閉じる", onClose, compact = true)
            }
        }
        if (confirming) {
            Text("${slot.label} の中身(いまの式)が、この式に置き換わります", color = AppColors.DarkWhite, fontSize = 13.sp)
        }
        note?.let { Text(it, color = AppColors.DarkWhite, fontSize = 13.sp) }
    }
}

/** 見出しつきの1行の欄 */
@Composable
private fun SimpleField(label: String, value: String, onChange: (String) -> Unit) {
    FieldLabel(label)
    EditTextField(value = value, onValueChange = { onChange(it.replace("\n", "")) }, severity = null)
}

/** 見出しと、横に並んだ2つの欄(最低・最高 など) */
@Composable
private fun SimplePair(
    label: String,
    leftLabel: String, left: String, onLeft: (String) -> Unit,
    rightLabel: String, right: String, onRight: (String) -> Unit
) {
    FieldLabel(label)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(leftLabel, color = AppColors.DarkWhite, fontSize = 12.sp)
            EditTextField(value = left, onValueChange = { onLeft(it.replace("\n", "")) }, severity = null)
        }
        Column(Modifier.weight(1f)) {
            Text(rightLabel, color = AppColors.DarkWhite, fontSize = 12.sp)
            EditTextField(value = right, onValueChange = { onRight(it.replace("\n", "")) }, severity = null)
        }
    }
}
