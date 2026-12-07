package com.example.aleatorolmusic
/*
再生バッグ語を試すための「仮の画面」(前提書の X1・X2)。検索モードに置いている。
式を入れて「検査」を押すと、正しい式か、最初のエラー1件(位置・原因・直し方)が出る。

本物の検索モード(前提書の Q1)を作るときに、この画面は置き換える。
*/
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun BagTestScreen(contentPadding: PaddingValues = PaddingValues(0.dp)) {
    val focusManager = LocalFocusManager.current

    // ---------- 状態 ----------
    var expression by remember { mutableStateOf("") }                  // 入力中の式
    var checked by remember { mutableStateOf<BagCheckResult?>(null) }  // 最後に検査した結果(まだなら null)
    var checkedText by remember { mutableStateOf("") }                 // 最後に検査した式(入力を変えたら結果を消すため)

    // 入力を変えたら、前の結果は古くなるので消す
    val result = checked?.takeIf { checkedText == expression }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("再生バッグ語の試し書き(仮の画面)", color = AppColors.White, fontSize = 18.sp)
        Text(
            "例: AND(SRCH(t,5〜200),SRCH(sgnm,'live'))",
            color = AppColors.DarkWhite,
            fontSize = 13.sp
        )

        // エラーがあるときは、入力欄の枠を赤くする
        EditTextField(
            value = expression,
            onValueChange = { expression = it },
            severity = if (result?.error != null) Severity.Notice else null,
            modifier = Modifier.heightIn(min = 120.dp),
            singleLine = false
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("検査", {
                focusManager.clearFocus()
                checked = bagCheck(expression)
                checkedText = expression
            })
            AppButton("消す", {
                expression = ""
                checked = null
            }, red = true)
        }

        // ---------- 検査の結果 ----------
        when {
            result == null -> {}
            result.error != null -> {
                val e = result.error
                Text("[エラー ${e.code}] ${e.display()}", color = AppColors.White)
            }
            else -> {
                val fields = result.usedFields.joinToString(" ") { it.canonical }
                Text("正しい式です。", color = AppColors.White)
                if (fields.isNotEmpty()) {
                    Text("使っている項目: $fields", color = AppColors.DarkWhite, fontSize = 13.sp)
                }
            }
        }
    }
}
