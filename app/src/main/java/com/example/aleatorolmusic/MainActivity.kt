package com.example.aleatorolmusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // アプリの画面をバーの裏まで広げない(バーの分は避けて表示する)。
        WindowCompat.setDecorFitsSystemWindows(window, true)

        // 上(ステータスバー)と下(ナビゲーションバー)を定義済みの黒にする。
        window.statusBarColor = AppColors.Black.toArgb()
        window.navigationBarColor = AppColors.Black.toArgb()

        // バーのアイコンを明るい色にする(暗い背景で見えるように)。
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        // 使っていないように見えるが、起動時にDBを開く役割がある(バックアップからの復元が反映される)。
        val dao = AppDatabase.get(this).songDao()

        setContent {
            var tab by remember { mutableStateOf(3) }   // 最初は本番の画面
            Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
                Row {
                    Button(onClick = { tab = 0 }) { Text("取り込み") }
                    Button(onClick = { tab = 2 }) { Text("バックアップ") }
                    Button(onClick = { tab = 3 }) { Text("本番") }
                }
                Box(Modifier.weight(1f)) {
                    when (tab) {
                        0 -> ImportCheckScreen()
                        2 -> BackupScreen()
                        else -> MusicPlayerScreen()
                    }
                }
            }
        }
    }
}