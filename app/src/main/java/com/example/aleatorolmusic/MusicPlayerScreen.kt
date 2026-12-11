package com.example.aleatorolmusic

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.Text
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ============================================================
// 色の定義
// ============================================================

/**
 * アプリ全体で使う色の一覧。
 */
object AppColors {
    val White = Color(0xFFD0D0D0)
    val Black = Color(0xFF303030)
    val Red = Color(0xFF740A00)
    val Blue = Color(0xFF2180f3)
    val PureBlack = Color(0xFF000000)
    val DarkRed = Color(0xFF450700)
    val PureWhite = Color(0xFFFFFFFF)
    val DarkWhite = Color(0xff858585)
    val LightBlue = Color(0xFF67A2E5)
    val DarkBlue = Color(0xFF1669d1)
}

// ============================================================
// 状態の定義
// ============================================================

/**
 * アプリのモード
 * アプリを開いた直後は [Normal] になる。
 */
enum class AppMode {
    /** 0: 通常(アプリを開いたときこれになる) */
    Normal,

    /** 1: ライブラリ(保存した再生バッグの一覧。旧称「再生リスト」) */
    Library,

    /** 2: 楽曲を登録 */
    Register,

    /** 3: 検索 */
    Search,

    /** 4: 登録済み楽曲の情報追加 */
    AddInfo,

    /** 5: 異常行動(楽曲の削除やデータベースのバックアップなど) */
    Dangerous,
}

/**
 * 再生の状態(原文の play。0,1,2の数値だったものを enum にした)。
 */
enum class PlaybackState {
    /** 0: 停止 */
    Stopped,

    /** 1: 一時停止 */
    Paused,

    /** 2: 再生 */
    Playing,
}

// ============================================================
// 画面全体
// ============================================================

/**
 * アプリのメイン画面。
 *
 * 重ね順(原文のレイヤー番号)は、Box の中で「先に書いたものが下、後に書いたものが上」になるので、
 * 以下の順番で書いている。
 *  レイヤー0: 背景
 *  レイヤー1,2: メインコンテンツ(まだ中身なし)
 *  レイヤー3: 上下のバー
 *  レイヤー4: 丸いボタンの下地
 *  レイヤー5: ボタンの見た目
 *  レイヤー9: 当たり判定(透明) → 丸いボタンは下地・図形・当たり判定を1つにまとめた
 */
@Composable
fun MusicPlayerScreen() {
    // ---------- アプリ全体の状態 ----------

    /** 今のモード。アプリを開いたときは通常モード。 */
    var mode by remember { mutableStateOf(AppMode.Normal) }

    /** 詳細メニューを開いているかどうか。原文では0か1だったが、実質的な真偽値なので Boolean にした。 */
    var isMenuOpen by remember { mutableStateOf(false) }

    val context = LocalContext.current

    /** 入力欄のフォーカス(キーボード)を外すための窓口 */
    val focusManager = LocalFocusManager.current

    /** 再生の窓口(PlayerConnection.kt)。本当の再生状態は、再生の本体(PlaybackService.kt)が持っている */
    val player = rememberPlayerConnection()

    /** 今の再生状態(停止・一時停止・再生中)。再生の本体から読む */
    val playback = player.state

    /** いまのバッグA・B(通常モードのデバッグ表示用。MainBagsStore.kt) */
    val mainBags by remember { MainBagsStore.state(context) }.collectAsState()

    /** 今の曲の、曲名とアツさ(取得するのはこの2つだけ。docs/再生仕様.txt 第5節)。曲が無いときは null */
    val nowSongId = player.songId
    val nowPlaying by produceState<NowPlayingInfo?>(initialValue = null, nowSongId) {
        value = if (nowSongId == null) null else withContext(Dispatchers.IO) {
            AppDatabase.get(context).songDao().nowPlayingInfo(nowSongId)
        }
    }
    
    // 権限のダイアログを出す仕組み
    val permissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()
    ) { /* 許可されたかどうかをここで受け取れる(今は何もしない) */ }
    LaunchedEffect(Unit) {
        createNotificationChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    
    /**
     * 「モードを切り替えて、メニューを閉じる」という操作。
     */
    fun changeMode(newMode: AppMode) {
        // 入力欄に文字を打っている途中(キーボードが出ている)なら、キーボードを閉じる。
        // 隠したモードの入力欄にフォーカスが残ると、キーボードが出たままになるため
        focusManager.clearFocus()
        mode = newMode
        isMenuOpen = false
    }

    BoxWithConstraints(modifier = Modifier) {
        // ---------- 縦横の定数(原文の h, w) ----------

        /** 画面の高さ(dp)。 */
        val h: Dp = maxHeight

        /** 画面の幅(dp)。 */
        val w: Dp = maxWidth

        // ---------- 上下のバーまわりの定数 ----------

        /** 下のバーの高さ。80dp、または画面の高さの30%のうち小さいほう。 */
        val bottomBarHeight: Dp = minOf(80.dp, h * 0.3f)

        /** メニューのボタン1段分の高さ(原文の m1)。70dp、または画面の高さの20%のうち小さいほう。 */
        val menuRowHeight: Dp = minOf(70.dp, h * 0.2f)

        /** メニューのボタン1個分の幅(原文の m2)。画面幅の1/4。 */
        val menuColumnWidth: Dp = w / 4

        // ---------- 再生ボタンの大きさの基準(原文の pr) ----------
        // 真ん中のボタンは半径3pr、左右のボタンは半径2pr。
        // 画面幅の1/16、画面高さの15%、40dp のうち一番小さいもの。

        /** 再生ボタン類のサイズの基準。 */
        val pr: Dp = minOf(w / 16, h * 0.15f, 40.dp)
        

        /** メニューボタン類のサイズの基準。 */
        val mr: Dp = minOf(menuRowHeight, menuColumnWidth)*0.9f
        
        // ============================================================
        // レイヤー0: 背景(標準の黒)
        // ============================================================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AppColors.Black)
        )

        // ============================================================
        // レイヤー1,2: メインコンテンツ
        // モードごとに違う内容を表示する。
        // ただしモード0(通常)の内容だけは、他のモードのときも
        // 「作られたまま・画面には出さない」状態で残しておく
        // (いつでも呼び出せるように、また中の状態を失わないように)。
        // ============================================================
        // モード0の内容: 常に組み立てておき、モード0以外のときは画面に出さない。
        HiddenWhen(hidden = mode != AppMode.Normal) {
            NormalModeContent(
                topPad = menuRowHeight,     // 上のバーに隠れない高さ
                bottomPad = pr * 7,         // 真ん中の再生ボタンより上
                nowTitle = nowPlaying?.title,
                mainBags = mainBags
            )
        }

        // モード4(情報追加)も同じ。他のモードへ移っても、修正画面の入力途中の内容や
        // 見ていたページを失わないように、組み立てたまま残しておく
        HiddenWhen(hidden = mode != AppMode.AddInfo) {
            AddInfoModeContent(
                topPad = menuRowHeight,   // 上のバーに隠れない高さ
                bottomPad = pr * 7,       // 真ん中の再生ボタンより上
                active = mode == AppMode.AddInfo
            )
        }

        // モード2(登録)も同じ。入力途中の登録画面を、他のモードへ移っても失わないようにする
        HiddenWhen(hidden = mode != AppMode.Register) {
            RegisterModeContent(
                topPad = menuRowHeight,   // 上のバーに隠れない高さ
                bottomPad = pr * 7,       // 真ん中の再生ボタンより上
                active = mode == AppMode.Register
            )
        }

        // モード1(ライブラリ)も同じ。編集途中の再生バッグを、他のモードへ移っても失わないようにする
        HiddenWhen(hidden = mode != AppMode.Library) {
            LibraryModeContent(
                topPad = menuRowHeight,   // 上のバーに隠れない高さ
                bottomPad = pr * 7,       // 真ん中の再生ボタンより上
                active = mode == AppMode.Library
            )
        }

        // モード3(検索)も同じ。他のモードへ移っても、検索結果を失わないように組み立てたまま残す
        HiddenWhen(hidden = mode != AppMode.Search) {
            SearchModeContent(
                topPad = menuRowHeight,   // 上のバーに隠れない高さ
                bottomPad = pr * 7,       // 真ん中の再生ボタンより上
                player = player,          // 一覧の ▶ / ⏸(単曲再生)
                active = mode == AppMode.Search
            )
        }

        // モード1~5の内容: そのモードのときだけ表示する。
        when (mode) {
            AppMode.Normal -> Unit // 上で表示済み
            AppMode.Library -> Unit // 上で表示済み
            AppMode.Register -> Unit // 上で表示済み
            AppMode.Search -> Unit // 上で表示済み
            AppMode.AddInfo -> Unit // 上で表示済み
            AppMode.Dangerous -> DangerousModeContent(
                topPad = menuRowHeight,   // メニューを開いても隠れない高さ
                bottomPad = pr * 7            // 真ん中の再生ボタンより上
                )
            }

        // ============================================================
        // レイヤー3: 下のバー
        // ガチ黒。画面の下端に置く。
        // 押すとモードが通常(0)に戻り、メニューも閉じる。
        // ============================================================
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(bottomBarHeight)
                .background(AppColors.PureBlack)
                .transparentClickable { changeMode(AppMode.Normal) }
        )

        // ============================================================
        // レイヤー3: 上のバー
        // ガチ黒。画面の上端に置く。
        // メニューを開くと2段分(高さ2倍)になるので注意。
        // ============================================================
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(menuRowHeight * (if (isMenuOpen) 2 else 1))
                .background(AppColors.PureBlack)
        )

        // ============================================================
        // レイヤー9: 上のバーのボタンの当たり判定(透明)
        // 見た目は無し。押せる範囲だけを置く。
        // ============================================================

        // --- 1段目(常に有効) ---
        // 「広げ」ボタン: 左端。押すと詳細メニューを開く/閉じるを切り替える。
        TransparentButton(
            x = 0.dp, y = 0.dp,
            width = menuColumnWidth, height = menuRowHeight,
            onClick = { isMenuOpen = !isMenuOpen }
        ) { Icon(
            imageVector = if (isMenuOpen) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
            contentDescription = "メニュー開閉",
            modifier = Modifier.size(mr),
            tint = AppColors.White
            )
        }

        // 「通常」ボタン: 戻りやすいように幅広(ボタン2個分)になっている。
        TransparentButton(
            x = menuColumnWidth, y = 0.dp,
            width = menuColumnWidth * 2, height = menuRowHeight,
            onClick = { changeMode(AppMode.Normal) }
        ) { Icon(
            imageVector = Icons.Default.Home,
            contentDescription = "ホーム",
            modifier = Modifier.size(mr),
            tint = AppColors.White
            )
        }

        // 「ライブラリ」ボタン: 右端。
        TransparentButton(
            x = menuColumnWidth * 3, y = 0.dp,
            width = menuColumnWidth, height = menuRowHeight,
            onClick = { changeMode(AppMode.Library) }
        ) { Icon(
            imageVector = Icons.Default.LibraryMusic,
            contentDescription = "ライブラリ",
            modifier = Modifier.size(mr),
            tint = AppColors.White
            )
        }

        // --- 2段目(メニューを開いているときだけ有効) ---
        if (isMenuOpen) {
            // 「楽曲を登録」ボタン
            TransparentButton(
                x = 0.dp, y = menuRowHeight,
                width = menuColumnWidth, height = menuRowHeight,
                onClick = { changeMode(AppMode.Register) }
            ) { Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "曲追加",
                modifier = Modifier.size(mr),
                tint = AppColors.White
                )
            }

            // 「検索」ボタン
            TransparentButton(
                x = menuColumnWidth, y = menuRowHeight,
                width = menuColumnWidth, height = menuRowHeight,
                onClick = { changeMode(AppMode.Search) }
            ) { Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "検索",
                modifier = Modifier.size(mr),
                tint = AppColors.White
                )
            }
            
            // 「情報追加」ボタン
            TransparentButton(
                x = menuColumnWidth * 2, y = menuRowHeight,
                width = menuColumnWidth, height = menuRowHeight,
                onClick = { changeMode(AppMode.AddInfo) }
            ) { Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = "情報追加",
                modifier = Modifier.size(mr),
                tint = AppColors.White
                )
            }
            
            // 「異常行動」ボタン
            TransparentButton(
                x = menuColumnWidth * 3, y = menuRowHeight,
                width = menuColumnWidth, height = menuRowHeight,
                onClick = { changeMode(AppMode.Dangerous) }
            ) { Icon(
                imageVector = Icons.Default.Dangerous,
                contentDescription = "変な行動",
                modifier = Modifier.size(mr),
                tint = AppColors.White
                )
            }}
            

        // ============================================================
        // 再生ボタン類
        // 原文では「下地(レイヤー4) + 見た目(レイヤー5) + 当たり判定(レイヤー9)」を
        // 別々のオブジェクトで作っていたが、ここでは [CircleButton] 1個にまとめた。
        // 円の中心の点(TP, PP, SP)も、非表示で計算用だったので
        // 中心座標を直接計算して渡している。
        // ============================================================

        // --- 再生破棄ボタン(左) ---
        // 中心は (2.5pr, h-2.5pr)、半径2pr。再生中・一時停止中(停止以外)のときだけ表示。
        if (playback != PlaybackState.Stopped) {
            CircleButton(
                centerX = pr * 2.5f,
                centerY = h - pr * 2.5f,
                radius = pr * 2,
                pr = pr,
                drawIcon = { center, prPx -> drawDiscardIcon(center, prPx) },
            ) {
                // 再生をやめて、停止の状態に戻す(状態は再生の本体から自動で読み直される)
                player.discard()
            }
        }

        // --- 再生 / 一時停止ボタン(真ん中) ---
        // 中心は (w/2, h-3.5pr)、半径3pr。常に表示。
        // 原文では「新規再生」「継続再生」「一時停止」の当たり判定が別々にあり、
        // どれも同じ位置・同じ大きさで、再生状態によってどれか1つだけ有効だった。
        // 見た目も、再生中は「||」、それ以外は「▶」だったので、1つにまとめた。
        CircleButton(
            centerX = w / 2,
            centerY = h - pr * 3.5f,
            radius = pr * 3,
            pr = pr,
            drawIcon = { center, prPx ->
                if (playback == PlaybackState.Playing) {
                    drawPauseIcon(center, prPx)
                } else {
                    drawPlayIcon(center, prPx)
                }
            },
        ) {
            // 状態(playback)は、ここでは書き換えない。再生の本体が変わると、自動で読み直される
            when (playback) {
                PlaybackState.Stopped -> {
                    // 新規再生ボタン(停止中に押した): 1曲目を選んで鳴らす
                    player.startNew(onNoSong = {
                        Toast.makeText(
                            context,
                            "再生できる曲がありません(曲の登録と保存場所を確認してください)",
                            Toast.LENGTH_LONG
                        ).show()
                    })
                }

                PlaybackState.Paused -> {
                    // 継続再生ボタン(一時停止中に押した)
                    player.resume()
                }

                PlaybackState.Playing -> {
                    // 一時停止ボタン(再生中に押した)
                    player.pause()
                }
            }
        }

        // --- スキップボタン(右) ---
        // 中心は (w-2.5pr, h-2.5pr)、半径2pr。再生中・一時停止中(停止以外)のときだけ表示。
        if (playback != PlaybackState.Stopped) {
            CircleButton(
                centerX = w - pr * 2.5f,
                centerY = h - pr * 2.5f,
                radius = pr * 2,
                pr = pr,
                drawIcon = { center, prPx -> drawSkipIcon(center, prPx) },
            ) {
                // 次の1曲へ(試しに出していた「スキップしました」の通知は外した。docs/再生仕様.txt 第5節)
                player.skip()
            }
        }
    }
}

// ============================================================
// 部品
// ============================================================

/**
 * 円の下地の上に、図形を描いた丸ボタン。
 *
 * @param centerX 円の中心のx座標(画面左端から)
 * @param centerY 円の中心のy座標(画面上端から)
 * @param radius 円の半径
 * @param pr 図形の大きさの基準(アイコンの寸法は pr の何倍、という形で決まっている)
 * @param drawIcon 円の中心(px)と pr(px)を受け取って赤い図形を描く関数
 * @param onClick 押されたときの処理
 */
@Composable
private fun CircleButton(
    centerX: Dp,
    centerY: Dp,
    radius: Dp,
    pr: Dp,
    drawIcon: DrawScope.(center: Offset, prPx: Float) -> Unit,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            // 中心座標から、円を囲む正方形の左上の座標に直して配置する。
            .offset(x = centerX - radius, y = centerY - radius)
            .size(radius * 2)
            // 円の下地(レイヤー4相当)。当たり判定も円形にする(レイヤー9相当)。
            .clip(CircleShape)
            .background(AppColors.Red)
            .transparentClickable(onClick)
            // 図形(レイヤー5相当)。
            .drawBehind {
                drawIcon(Offset(size.width / 2, size.height / 2), pr.toPx())
            }
    )
}

/**
 * 見た目の無い(透明な)長方形のボタン。上のバーのメニューボタンに使う。
 *
 * @param x 左端のx座標
 * @param y 上端のy座標
 */
@Composable
private fun TransparentButton(
    x: Dp,
    y: Dp,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit = {} 
) {
    Box(
        modifier = Modifier
            .offset(x = x, y = y)
            .size(width = width, height = height)
            .transparentClickable(onClick),
            contentAlignment = Alignment.Center, // 中身を中央揃えにする
            content = content
            
    )
}

/**
 * 押したときの波紋(リップル)を出さない clickable。
 * 原文の当たり判定は「透明で、押しても見た目が変わらない」ものだったので、それに合わせる。
 */
@Composable
private fun Modifier.transparentClickable(onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
    )

 /**
 * 中身を「組み立てたまま、画面には出さない」ようにする入れ物。
 *
 * [hidden] が true のとき、中身は作られて状態も保たれるが、
 * 配置されないので描画もタッチも受けない。
 * 「モード0のコンテンツだけは他のモードのときも呼び出せる状態にしておく」ために使う。
 */
 
 /**
 * 中身を「組み立てたまま、画面には出さない」ようにする入れ物。
 *
 * [hidden] が true のとき、中身は作られて状態も保たれるが、
 * 画面の外(上のずっと上)に置かれるので、見えないしタッチも受けない。
 * 「配置しない」方式だと、切り替えたときに画面が描き直されないことがあったので、
 * 隠すときは「位置を変える」方式にしている(位置が変われば必ず描き直される)。
 * 「モード0とモード4のコンテンツだけは他のモードのときも呼び出せる状態にしておく」ために使う。
 */
@Composable
private fun HiddenWhen(
    hidden: Boolean,
    content: @Composable () -> Unit,
) {
    // hidden を「状態」にして、配置の中で読む(変わったときに配置がやり直される)
    val hiddenNow by rememberUpdatedState(hidden)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                // 中身の大きさの計算(measure)は常に行う。
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    // hidden のときは、画面の高さ2つ分だけ上(画面の外)に置く
                    placeable.place(0, if (hiddenNow) -placeable.height * 2 else 0)
                }
            }
    ) {
        content()
    }
}

// ============================================================
// 赤い図形の描画(DrawScope の拡張関数)
// 引数 c は円の中心(px)、pr は基準の長さ(px)。
// ============================================================

/**
 * 再生破棄ボタンの見た目(×印)。
 * 幅0.6pr・高さ2.8prの長方形を、円の中心を軸に45°と135°回転させて重ねて×にする。
 */
private fun DrawScope.drawDiscardIcon(c: Offset, pr: Float) {
    for (angle in listOf(45f, 135f)) {
        rotate(degrees = angle, pivot = c) {
            drawRect(
                color = AppColors.LightBlue,
                topLeft = Offset(c.x - 0.3f * pr, c.y - 1.4f * pr),
                size = Size(0.6f * pr, 2.8f * pr),
            )
        }
    }
}

/**
 * 再生ボタンの見た目(右向きの三角形 ▶)。
 */
private fun DrawScope.drawPlayIcon(c: Offset, pr: Float) {
    val path = Path().apply {
        moveTo(c.x - 1.5f * pr, c.y - 2f * pr) // 左上
        lineTo(c.x - 1.5f * pr, c.y + 2f * pr) // 左下
        lineTo(c.x + 2f * pr, c.y)             // 右の頂点
        close()
    }
    drawPath(path, AppColors.LightBlue)
}

/**
 * 一時停止ボタンの見た目(縦棒2本 ||)。
 * 中心から左右に0.5pr離れた位置に、幅1pr・高さ4prの棒を置く。
 */
private fun DrawScope.drawPauseIcon(c: Offset, pr: Float) {
    // 左の棒(x: -1.5pr ~ -0.5pr)
    drawRect(
        color = AppColors.LightBlue,
        topLeft = Offset(c.x - 1.5f * pr, c.y - 2f * pr),
        size = Size(pr, 4f * pr),
    )
    // 右の棒(x: 0.5pr ~ 1.5pr)
    drawRect(
        color = AppColors.LightBlue,
        topLeft = Offset(c.x + 0.5f * pr, c.y - 2f * pr),
        size = Size(pr, 4f * pr),
    )
}

/**
 * スキップボタンの見た目(三角形 + 縦棒 ▶|)。
 */
private fun DrawScope.drawSkipIcon(c: Offset, pr: Float) {
    // 三角形(x: -1pr ~ 0.5pr、高さ2.4pr)
    val triangle = Path().apply {
        moveTo(c.x - pr, c.y - 1.2f * pr)
        lineTo(c.x - pr, c.y + 1.2f * pr)
        lineTo(c.x + 0.5f * pr, c.y)
        close()
    }
    drawPath(triangle, AppColors.LightBlue)

    // 縦棒(x: 0.5pr ~ 1pr、高さ2.4pr)
    drawRect(
        color = AppColors.LightBlue,
        topLeft = Offset(c.x + 0.5f * pr, c.y - 1.2f * pr),
        size = Size(0.5f * pr, 2.4f * pr),
    )
}

// ============================================================
// モードごとのメインコンテンツ(まだ中身は書いていない)
// ============================================================


/** モード0(通常)のコンテンツ。他のモードのときも、画面に出さないまま組み立てられ続ける。
 *  一番上に、いま流れている曲の曲名を出す(停止中は出さない)。
 *  縦スクロールの入れ物に乗せてある(あとで要素を足していく。今は少ないのでスクロールはしない)。
 *  曲名をタップして「曲の情報を見る」状態にするのは、まだ作っていない(docs/再生仕様.txt 第5節)。
 *  その下に、デバッグ用(いずれ消す)に、いまのバッグA・B の式を出す(docs/ライブラリモード仕様.txt 第7節) */
@Composable
private fun NormalModeContent(topPad: Dp, bottomPad: Dp, nowTitle: String?, mainBags: MainBags) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = topPad, bottom = bottomPad)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        if (nowTitle != null) {
            Text(
                if (nowTitle.isEmpty()) "(無題)" else nowTitle,
                color = AppColors.White,
                fontSize = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        // デバッグ用(いずれ消す): いまのバッグA・B の式(1行化したもの)。
        // A・B に何が入っているかを確かめるためだけのもの。本物の表示と編集は N1 で作る
        for (slot in MainSlot.values()) {
            val text = mainBags.of(slot).text
            Text(
                "${slot.label}: " + text.ifEmpty { "(${slot.label} は空)" },
                color = AppColors.DarkWhite,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        // デバッグ用(いずれ消す): オーディオオフロードの状態(OffloadStatus.kt。電池の比較のときに見る)
        val offload by OffloadStatus.state.collectAsState()
        Text(
            offload.debugText(),
            color = AppColors.DarkWhite,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
        // デバッグ用(原因が分かったら消す): 無音になったときに押す。直前の再生の出来事を 出力/再生記録_日時.txt に書き出す
        // (PlaybackDebugLog.kt。docs/再生仕様.txt 第9節「無音になる件」)
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        AppButton(
            "無音の記録を保存",
            {
                scope.launch {
                    val file = try {
                        PlaybackDebugLog.save(context)
                    } catch (e: Exception) {
                        Toast.makeText(context, "保存できませんでした: ${e.message}", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val msg = if (file == null) "保存場所が未設定です" else "出力/${file.name} に保存しました"
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
            Modifier.padding(top = 8.dp),
            compact = true
        )
        // デバッグ用(原因が分かったら消す): 上げる曲と普通の曲を交互に流す(PlaybackDebugLog.kt の DebugAlternate)。
        // 切り替えたあと、次に選ばれる曲から効く
        val alternate by DebugAlternate.enabled.collectAsState()
        AppButton(
            if (alternate) "交互モード: オン(押すとオフ)" else "交互モード: オフ(押すとオン)",
            {
                DebugAlternate.enabled.value = !alternate
                PlaybackDebugLog.add("交互モードを ${if (!alternate) "オン" else "オフ"} にした")
            },
            Modifier.padding(top = 8.dp),
            compact = true
        )
        // TODO: 通常モードの残り(バッグA・B、排出率など。前提書 N1)
    }
}

/** モード1(ライブラリ)のコンテンツ。保存した再生バッグの一覧と編集画面(LibraryScreen.kt)。
 *  active = いま見えているか(隠れている間は、戻るボタンに反応させない) */
@Composable
private fun LibraryModeContent(topPad: Dp, bottomPad: Dp, active: Boolean) {
    CompositionLocalProvider(LocalContentColor provides AppColors.White) {
        LibraryScreen(PaddingValues(top = topPad, bottom = bottomPad), active = active)
    }
}

/** モード2(楽曲を登録)のコンテンツ。今は RegisterScreen がモード全体を使う。
 *  active = いま見えているか(隠れている間は、許可の確認の繰り返しや戻るボタンを止める) */
@Composable
private fun RegisterModeContent(topPad: Dp, bottomPad: Dp, active: Boolean) {
    CompositionLocalProvider(LocalContentColor provides AppColors.White) {
        RegisterScreen(PaddingValues(top = topPad, bottom = bottomPad), active = active)
    }
}

/** モード3(検索)のコンテンツ(SearchScreen.kt。前提書 Q1)。
 *  active = いま見えているか(隠れている間は、修正画面の戻るボタンに反応させない) */
@Composable
private fun SearchModeContent(topPad: Dp, bottomPad: Dp, player: PlayerConnection, active: Boolean) {
    CompositionLocalProvider(LocalContentColor provides AppColors.White) {
        SearchScreen(PaddingValues(top = topPad, bottom = bottomPad), player = player, active = active)
    }
}

/** モード4(登録済み楽曲の情報追加)のコンテンツ。今は確認機能がモード全体を使う。
 *  active = いま見えているか(隠れている間は、戻るボタンなどに反応させない) */
@Composable
private fun AddInfoModeContent(topPad: Dp, bottomPad: Dp, active: Boolean) {
    CompositionLocalProvider(LocalContentColor provides AppColors.White) {
        ConfirmScreen(PaddingValues(top = topPad, bottom = bottomPad), active = active)
    }
}

/** モード5(尋常ならざる操作)のコンテンツ。楽曲の削除やデータベースのバックアップなど。 */
@Composable
private fun DangerousModeContent(topPad: Dp, bottomPad: Dp) {
    CompositionLocalProvider(LocalContentColor provides AppColors.White) {
        BackupScreen(PaddingValues(top = topPad, bottom = bottomPad))
    }
}