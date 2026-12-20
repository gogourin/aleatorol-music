package com.example.aleatorolmusic
/*
設定(前提書 S1)。尋常ならざるモードの画面(BackupScreen.kt)の一番上に出す。
見た目は仮(開発者の依頼 2026-12-15「細かいデザインは実物を見てから」)。

いじれるもの(どれも SharedPreferences。DB の外なので、DBのバックアップ・復元の対象ではない):
  ・通知(5段階)          … NotifyStore(Notifications.kt)。通常モードの通知設定と同じもの(どちらで変えても同じ)
  ・登録のときのタグ      … loadStripArtwork / saveStripArtwork(AppSettings.kt)
  ・変換のビットレート    … loadAacBitrateKbps / saveAacBitrateKbps(AppSettings.kt)。wav / flac → m4a のとき
  ・役割の選択肢          … ChoiceStore.kt(CHOICE_KEY_ROLE)。足す・消す
  ・関連性の選択肢        … ChoiceStore.kt(CHOICE_KEY_RELATION)。足す・消す
  ・保存場所              … 表示だけ(選び直すのは登録モードの画面。RegisterScreen.kt)

選択肢を消しても、DBで使われているものと、最初から入れておく役割(作曲・歌唱・原作)は、
次に修正画面を開いたときに戻ってくる(ChoiceStore.kt の mergeUsedChoices)。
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 変換のビットレートの選択肢(kbps)
private val AAC_BITRATE_CHOICES = listOf(96, 128, 160, 192, 256, 320)

/** 設定の欄(尋常ならざるモードの一番上) */
@Composable
fun SettingsSection() {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .border(2.dp, AppColors.Blue, RoundedCornerShape(8.dp))
            .padding(12.dp)
    ) {
        Text("設定", color = AppColors.White, fontSize = 18.sp)

        // ---- 通知 ----
        val notifyLevel by remember { NotifyStore.state(context) }.collectAsState()
        FieldLabel("通知(通常モードのものと同じ)")
        NotifyLevel.values().forEach { level ->
            RadioRow(level.label, level == notifyLevel) { NotifyStore.set(context, level) }
        }

        // ---- 登録のときのタグ ----
        var strip by remember { mutableStateOf(loadStripArtwork(context)) }
        FieldLabel("登録のとき、ジャケットなどのタグを")
        RadioRow("剥ぎ取る(曲名・アーティストは、剥ぎ取る前に読んで登録画面に入れる)", strip) {
            strip = true
            saveStripArtwork(context, true)
        }
        RadioRow("剥ぎ取らない(ファイルをそのまま置き場へ移す)", !strip) {
            strip = false
            saveStripArtwork(context, false)
        }

        // ---- 変換のビットレート ----
        var bitrate by remember { mutableStateOf(loadAacBitrateKbps(context)) }
        FieldLabel("wav・flac を m4a に変換するときのビットレート")
        AAC_BITRATE_CHOICES.chunked(3).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 2.dp)) {
                line.forEach { k ->
                    val mark = if (k == DEFAULT_AAC_BITRATE_KBPS) "(初期値)" else ""
                    AppButton(if (k == bitrate) "● ${k}kbps$mark" else "${k}kbps$mark", {
                        bitrate = k
                        saveAacBitrateKbps(context, k)
                    }, compact = true)
                }
            }
        }

        // ---- 役割・関連性の選択肢 ----
        ChoiceListEditor("役割の選択肢", CHOICE_KEY_ROLE)
        ChoiceListEditor("関連性の選択肢(コンテンツへの属し方)", CHOICE_KEY_RELATION)

        // ---- 保存場所(表示だけ) ----
        FieldLabel("保存場所")
        val root = remember { loadStorageDirs(context)?.root?.absolutePath }
        Text(
            (root ?: "まだ決めていません") + "\n(選び直すのは、登録モードの画面から)",
            color = AppColors.DarkWhite,
            fontSize = 13.sp
        )
    }
}

/**
 * 選択肢のリストの編集(足す・消す)。key = ChoiceStore.kt の CHOICE_KEY_ROLE / CHOICE_KEY_RELATION。
 * 消すときは、押し間違いを防ぐために「消す?」→「本当に消す」の2回押し
 */
@Composable
private fun ChoiceListEditor(title: String, key: String) {
    val context = LocalContext.current
    var list by remember { mutableStateOf(loadChoices(context, key)) }
    var input by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<String?>(null) }   // 「本当に消す」を出している選択肢

    FieldLabel(title)
    if (list.isEmpty()) Text("(まだありません)", color = AppColors.DarkWhite, fontSize = 13.sp)
    list.forEach { item ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(item, color = AppColors.White, modifier = Modifier.weight(1f))
            if (confirming == item) {
                AppButton("本当に消す", {
                    removeChoice(context, key, item)
                    list = loadChoices(context, key)
                    confirming = null
                    note = "「$item」を消しました(DBで使われていれば、修正画面を開いたときに戻ります)"
                }, red = true, compact = true)
                AppButton("やめる", { confirming = null }, compact = true)
            } else {
                AppButton("消す?", { confirming = item }, compact = true)
            }
        }
    }
    Row(
        Modifier.padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        EditTextField(value = input, onValueChange = { input = it }, severity = null, modifier = Modifier.weight(1f))
        AppButton("足す", {
            note = when (addChoice(context, key, input)) {
                AddChoiceResult.Added -> {
                    list = loadChoices(context, key)
                    input = ""
                    null
                }
                AddChoiceResult.Duplicate -> "同じものがもうあります"
                AddChoiceResult.Empty -> "空欄は足せません"
            }
        }, compact = true)
    }
    note?.let { Text(it, color = AppColors.DarkWhite, fontSize = 13.sp) }
}
