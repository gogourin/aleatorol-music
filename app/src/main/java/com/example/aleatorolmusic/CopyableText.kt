package com.example.aleatorolmusic
/*
コピーできる文字(長押しで選んで、出てくるメニューの「コピー」でコピーする)。
ふつうの Text を SelectionContainer で包んだだけのもの。

使い分け:
  ・名義・表記・ファイル名・エラーの文など、「書き写したくなる文字」に使う。
  ・見出しや飾り(「分割元: 」「・」「ID 12(」など)は、ふつうの Text にして外に出す
    (コピーしたときに、余計な文字が混ざらないように)。
  ・押すと何かが起きる場所(ボタン・🔍の候補・検索結果のカード)には使わない
    (長押しの選択と、押す操作がぶつかるため)。
使っている場所: docs/修正画面仕様.txt ほか(前提書 第6節 2026-12-14)
*/
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit

@Composable
fun CopyableText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null
) {
    SelectionContainer(modifier) {
        Text(text, color = color, fontSize = fontSize, textDecoration = textDecoration)
    }
}
