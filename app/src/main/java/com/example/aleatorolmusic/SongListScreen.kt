package com.example.aleatorolmusic
/*
最初に作った、保存と表示の動作確認用の画面。今は使っていない
*/
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

@Composable
fun SongListScreen() {
    val context = LocalContext.current
    val dao = AppDatabase.get(context).songDao()
    val songs by dao.observeAll().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val samples = listOf(
    "Rrhar'il解放演出\\Phigros■不明.m4a",
"女王アルエット\\MuseDush■LeaF.m4a",
"Destruction 3.2.1.\\Phigros\\Paradigm/ Reboot\\Kalpa\\CHUNITHM■Normal1zer vs. Broken Nerdz.m4a",
"すばらしきすいようびのうた\\すいようびがやってくる■ZZ ZZZ(アレジゴク).m4a",
"Testify\\Arcaea■void(Mournfinale)feat. 星熊南巫.m4a",
"レクイエム(カバー)■kanaria cover/羽竜メイ&宵月夜弥.m4a",
"確かにカニカニ (言わせてやるよ ver.)【高田健志と愉快な労働者たち】■ぺす4444.m4a",
"ぼっちざろっく11話セックス■CH FR.m4a",
"【音MAD】伊沢拓司でグッバイ宣言【QuizKnock】■ニードルボム.m4a",
"Sky Road■はるねこ.m4a")
Column(
    Modifier
        .fillMaxSize()
        .padding(top = 48.dp, start = 16.dp, end = 16.dp)
        .verticalScroll(rememberScrollState())
) {
Button(onClick = {
            scope.launch {
                dao.insert(
                    Song(title = "テスト曲", displayAuthor = "テスト作者", isCover = false)
                )
            }
        }) { Text("ダミー曲を追加") }
        /*
        LazyColumn {
            items(songs, key = { it.id }) { song ->
                Text("${song.id}: ${song.title} / ${song.displayAuthor}")
            }
        }
        */
    samples.forEach { name ->
        val p = parseFileName(name)
        Text(
            "曲名: ${p.title}\n" +
            "コンテンツ: ${p.contents}\n" +
            "作者: ${p.authors}\n" +
            "カバー: ${p.isCover} / 要確認: ${p.needsCheck}\n"
        )
    }
}}