package com.example.aleatorolmusic
/*
キーボードを閉じたら、入力欄のフォーカスも外す(カーソルが残らないように)。
MusicPlayerScreen から1回だけ呼ぶ。アプリの画面すべての入力欄に効く。

なぜ要るか:
  戻るボタンや、キーボードの「閉じる」ボタンでキーボードを閉じても、
  Compose の入力欄はフォーカスを持ったまま(カーソルが点滅したまま)になる。
  そこで「キーボードが出ていた → 消えた」を見張って、そのとき clearFocus() する。

見張り方:
  MainActivity は WindowCompat.setDecorFitsSystemWindows(window, true) なので、
  Compose の WindowInsets.ime ではキーボードの出入りが分からないことがある。
  そこで昔ながらのやり方を使う: 画面の「見えている範囲」(getWindowVisibleDisplayFrame)が、
  画面全体の高さより 15% 以上低ければ「キーボードが出ている」とみなす
  (ナビゲーションバーくらいの差なら 15% に届かないので、キーボードと間違えない)。
*/
import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView

@Composable
fun ClearFocusWhenKeyboardCloses() {
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    DisposableEffect(view) {
        val rect = Rect()
        var wasOpen = false   // 前に見たとき、キーボードが出ていたか
        // 画面の大きさや並びが変わるたびに呼ばれる(キーボードの出入りでも呼ばれる)
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val root = view.rootView
            root.getWindowVisibleDisplayFrame(rect)
            val hidden = root.height - rect.bottom          // 下から隠れている高さ(キーボードの分)
            val open = hidden > root.height * 0.15f
            if (wasOpen && !open) focusManager.clearFocus()  // 出ていた → 消えた: フォーカスを外す
            wasOpen = open
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
}
