package com.example.aleatorolmusic
/*
曲の登録(1曲ずつ)と、置き場の後始末。

【登録の流れ】(registerSong)  ← 修正画面の「保存」から呼ばれる
  0. 画面を開いたとき(buildRegisterRequest): ファイル名とタグから、入力欄の初期値を作る。ファイルは触らない
  1. 保存を押したら、まず重い作業(タグの剥ぎ取り)を済ませる。結果は 置き場/作業場(ファイルを入れないで)/ の「.tmp-…」に書く(DBはまだ触らない)
  2. 1回のトランザクションの中で:
       曲を追加(IDが決まる) → 作者・コンテンツ・歌詞などを保存 → ファイル名を作る →
       tmp を 曲/ へ移して本来の名前にする(または、剥ぎ取り不要ならそのまま移す) → 入力の元ファイルを消す →
       filePath と長さを書く
     途中で失敗したらDBは巻き戻る。ファイルも、できるだけ入力フォルダに戻す
  3. 保存の前に落ちたら、DBにも置き場にも何も残らない(入力フォルダのファイルはそのまま)

【DBにない曲の吐き出し】(scanOrphans / releaseOrphans)
  保存の瞬間に落ちたときや、DBをバックアップから戻した・消したときは、
  ファイルは置き場にあるのに、DBに曲の行が無いことがある(孤児)。
  置き場の全ファイルと song.filePath を突き合わせて、DBに無いものを入力フォルダへ戻す。
  「.tmp-」で始まる中途半端なファイルは消す。
  自動ではやらない。尋常ならざるモードのボタン(BackupScreen.kt)から、手動で実行する
  (例: 曲をダウンロードし直してから、バックアップを戻す予定のときに、勝手に入力へ戻されると困るため)。

置き場のファイル名: 楽曲ID.曲名.表示作者.コンテンツ代表名.…(作り方は FileMover.kt の buildLibraryStem)
*/
import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.roundToLong

// 「いま登録しようとしている1曲」の情報(修正画面に渡す)
class RegisterRequest(
    val dirs: StorageDirs,
    val source: File,                    // 入力フォルダの中の音声ファイル
    val draft: Song,                     // 初期値を入れた「まだDBに無い曲」(id = 0)
    val initialAuthors: List<AuthorRow>, // 作者行の初期値(読み取れたものだけ)
    val contentNames: List<String>,      // ファイル名から読めたコンテンツ名(コンテンツ行の初期値になる)
    val stripTags: Boolean,              // タグ・ジャケットを剥ぎ取るか(設定。初期値 true)
    val aacBitrateKbps: Int,             // wav / flac を m4a に変換するときのビットレート(設定。初期値 128)
    val cacheDir: File                   // 本体の記憶装置の、アプリ用の一時置き場(context.cacheDir)。重い作業はここでやる
)

// 登録と後始末が同時に動かないようにする鍵(登録の途中のファイルを、後始末が「孤児」と間違えないように)
val libraryLock = Mutex()

// ---------- 画面を開くときの初期値づくり ----------
// ファイル名の終わりの「 (2)」「 (1)」は、曲の情報ではない
// (入力フォルダへ移すとき、同名を避けるために付けたもの。ブラウザなどが付けることもある)ので、外して読む。
// 外さないと、「曲名■作者 (2)」の作者が「作者 (2)」になってしまう
private val DUPLICATE_NAME_SUFFIX = Regex("\\s*\\(\\d{1,3}\\)$")

fun nameForParsing(fileName: String): String {
    val (stem, ext) = splitExtension(fileName)
    return stem.replace(DUPLICATE_NAME_SUFFIX, "") + ext
}

// 優先順位: ファイル名が「曲名\コンテンツ■作者」の形で正しく読めたら、それ。読めなければ、タグの曲名・アーティスト。
// 作者行・コンテンツ行は、読めたものを1行ずつ入れておく(紐づけは、画面の🔍でユーザーが行う。不要なら消してよい)
// ファイルを読むので、IOスレッドで呼ぶこと
fun buildRegisterRequest(context: Context, dirs: StorageDirs, file: File): RegisterRequest {
    val parsed = parseFileName(nameForParsing(file.name))
    val tags = readTagInfo(file)

    val title: String
    val displayAuthor: String
    val isCover: Boolean
    val authors = mutableListOf<AuthorRow>()

    if (!parsed.needsCheck) {
        title = parsed.title
        displayAuthor = parsed.displayAuthor
        isCover = parsed.isCover
        for (a in parsed.authors) {
            if (!isBlankName(a.name)) {
                authors += emptyAuthorRow(authors.size + 1L).copy(roles = listOf(a.role), name = a.name)
            }
        }
    } else {
        title = tags.title ?: parsed.title
        displayAuthor = tags.artist ?: ""
        isCover = false
        if (tags.artist != null) {
            authors += emptyAuthorRow(1L).copy(roles = listOf(ROLE_COMPOSE), name = tags.artist)
        }
    }
    if (authors.isEmpty()) authors += emptyAuthorRow(1L)

    return RegisterRequest(
        dirs = dirs,
        source = file,
        draft = Song(title = title, displayAuthor = displayAuthor, isCover = isCover),
        initialAuthors = authors,
        contentNames = if (!parsed.needsCheck) parsed.contents else emptyList(),
        stripTags = loadStripArtwork(context),
        aacBitrateKbps = loadAacBitrateKbps(context),
        cacheDir = context.cacheDir
    )
}

// コンテンツ行の初期値(ファイル名から読めたコンテンツ名)。
// すでに登録されているコンテンツと名前が(正規化して)ちょうど1つ一致するものは、その場で紐づけておく。
// 一致が無い・複数ある名前は、紐づけずに入れておく(🔍でユーザーが選ぶ)。
// 関連性(所属の仕方)は決められないので、未選択のままにする(選ぶまで保存できない)
fun initialContentRows(names: List<String>, index: ContentIndex): List<AuthorRow> {
    val rows = mutableListOf<AuthorRow>()
    val seen = HashSet<String>()
    for (n in names) {
        if (isBlankName(n)) continue
        val norm = normalizeName(n)
        if (!seen.add(norm)) continue
        var row = emptyAuthorRow(rows.size + 1L).copy(name = n.trim())
        val holders = index.holdersOf(norm).distinct()
        if (holders.size == 1) row = row.linkedTo(index.candidateOf(holders.first()))
        rows += row
    }
    return rows
}

// ---------- 登録 ----------
// 失敗したら例外(画面側で表示する)。DBもファイルも、できるだけ元に戻る
suspend fun registerSong(
    db: AppDatabase,
    req: RegisterRequest,
    form: SongForm,
    confidence: Double,
    nowMillis: Long
) {
    val timer = RegisterTimer()   // 【調査用】段階ごとの時間を測る(下の RegisterTiming)
    val measuringAtStart = AutoLoudness.isRunning   // 【調査用】始めたとき、裏で音量を測っていたか
    libraryLock.withLock {
        timer.lap("順番待ち")      // ほかの登録・吐き出しが動いていると、ここで待つ
        val dirs = req.dirs
        val src = req.source
        val srcBytes = src.length()
        if (!src.isFile) throw IOException("入力フォルダのファイルが見つかりません")
        val ext = src.extension.lowercase()
        if (ext !in IMPORTABLE_EXTENSIONS) throw IOException("この形式は登録できません: .$ext")
        dirs.ensureFolders()?.let { throw IOException(it) }

        // 処理の仕方は、拡張子ではなく中身で決める(AudioKind.kt)。
        // 拡張子が中身と違うファイル(「〜.wav.m4a」で中身は mp3 など)があるため。
        // ・中身が mp3 → mp3 として保存(拡張子も .mp3 にする)
        // ・中身が m4a(AAC)→ m4a として保存
        // ・それ以外(wav・flac・入れ物と中身が合わないもの)→ m4a(AAC)に変換して保存。変換前のファイルは、成功したら捨てる
        val kind = detectAudioKind(src)
        val convert = kind == AudioKind.Transcode
        val finalExt = kind.ext
        timer.lap("中身の判定")

        // ① 重い作業(変換・タグの剥ぎ取り)は、DBを止めないよう、トランザクションの外で先に済ませる。
        // できあがりは、曲/ ではなく、ふだん空の 作業場/ の .tmp- に置く(StorageConfig.kt)。
        //
        // 変換と m4a の書き直しは、本体の記憶装置(アプリのキャッシュ)の中でやる(本体で作業)。
        // この2つは、音を数百バイトずつ何万回も読み書きする。SDカードでは1回ごとに Android の
        // 変換の層を通るので、11分の曲で7〜67秒とひどくばらついた(2026-12-11 の実測。時間は全部「中身を写す」)。
        // 本体では、ルートを本体にした実機の試しで、どれも速かった。
        // 流れ: 元を本体へ大きなかたまりでコピー → 本体の中で作業 → できあがりを大きなかたまりで 作業場/ へコピー。
        // 本体の空きが足りないときは、今までどおり SDカードの上で直接やる。
        // mp3 のタグ除去は、もともと 64KB ずつの読み書きなので、そのまま。
        val tmp = File(dirs.libraryWork, ".tmp-${System.nanoTime()}")
        val needsCodecWork = convert || (req.stripTags && kind == AudioKind.M4a)
        val localDir = File(req.cacheDir, LOCAL_WORK_DIR)
        val useLocal = needsCodecWork && prepareLocalWork(localDir, srcBytes)
        val localIn = File(localDir, "in-${System.nanoTime()}.$ext")
        val localOut = File(localDir, "out-${System.nanoTime()}")
        val rewritten: Boolean = try {
            if (useLocal) {
                copyInBigChunks(src, localIn, sync = false)
                timer.lap("本体へコピー")
                if (convert) {
                    transcodeToM4a(localIn, localOut, req.aacBitrateKbps)
                } else {
                    stripTagsToTemp(localIn, kind.ext, localOut, timer::lap)
                }
                timer.lap(if (convert) "変換(AACへ)・本体で" else "書き直し: 閉じる(release)")
                copyInBigChunks(localOut, tmp, sync = true)
                timer.lap("作業場へコピー")
                true
            } else {
                val r = if (convert) {
                    transcodeToM4a(src, tmp, req.aacBitrateKbps)
                    true
                } else {
                    req.stripTags && stripTagsToTemp(src, kind.ext, tmp, timer::lap)
                }
                // m4a の書き直しは、中の段階も別に出る(上の timer::lap)。ここはその残り(閉じる・後片付け)
                timer.lap(
                    when {
                        convert -> "変換(AACへ)・SDカードで"
                        r && kind == AudioKind.M4a -> "書き直し: 閉じる(release)・SDカードで"
                        r -> "書き直し(タグ除去)"
                        else -> "加工なし"
                    }
                )
                r
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            // 本体側の途中のファイルは、成功しても失敗しても消す
            localIn.delete()
            localOut.delete()
        }
        val duration = readDurationSec(if (rewritten) tmp else src)
        timer.lap("長さの読み取り")
        val outBytes = if (rewritten) tmp.length() else srcBytes

        // ② DBとファイルの確定
        var dest: File? = null      // 置き場に出来上がったファイル
        var srcGone = false         // 入力の元ファイルが無くなったか
        try {
            db.withTransaction {
                val songDao = db.songDao()
                val c = confidence.coerceIn(0.0, 1.0)
                val lyrics = form.lyricsSave()
                val base = req.draft.copy(
                    id = 0,
                    title = if (form.title.isBlank()) "" else form.title,
                    displayAuthor = if (form.displayAuthor.isBlank()) "" else form.displayAuthor,
                    isCover = form.isCover,
                    songness = form.songness,
                    lyricsStatus = lyrics.status,
                    lyricsFromSongId = lyrics.fromSongId,
                    bpm = form.bpm.valueForSave(),
                    minBpm = form.minBpm.valueForSave(),
                    maxBpm = form.maxBpm.valueForSave(),
                    volumeChoice = form.volumeChoice,   // 音量の好み(VolumeLevel.kt)
                    lastCheckedAt = (nowMillis * c).roundToLong(),
                    durationSec = duration
                )
                val id = songDao.insert(base)
                if (id <= 0L) throw IllegalStateException("曲を追加できませんでした")
                saveSongDetails(db, id, form, lyrics.body)
                timer.lap("DBへの書き込み")

                // ファイル名: 保存した内容から作る。同じコンテンツが複数の関わり方をしていても1回だけ。
                // 並びは「直接紐づけたコンテンツ(ID順)」→「親子の登録でつながる祖先」の順(fileNameContentIds)。
                // 長すぎて後ろから削られたときに、直接のものが残りやすいように
                val contentDao = db.contentDao()
                val directIds = contentDao.linksOfSong(id).map { it.contentId }
                val parents = contentDao.allParents().associate { it.id to it.parentId }
                val contentNames = fileNameContentIds(directIds, parents)
                    .mapNotNull { contentDao.displayName(it) }
                val dotExt = ".$finalExt"
                val stem = buildLibraryStem(id, base.title, base.displayAuthor, contentNames, dotExt)
                val target = File(dirs.librarySongs, availableName(dirs.librarySongs, stem, dotExt))

                if (rewritten) {
                    // 作業場 → 曲/。同じ記憶装置なので、ふつうは名前の付け替えだけで済む
                    // (できなければ moveFileTo がコピーに切り替える)
                    moveFileTo(tmp, target)
                    dest = target
                    if (!src.delete()) throw IOException("入力フォルダの元のファイルを消せませんでした")
                    srcGone = true
                } else {
                    moveFileTo(src, target)   // 加工しない場合は、同じ記憶装置なら名前の付け替えだけ
                    dest = target
                    srcGone = true
                }

                timer.lap("ファイル名作り・置き場へ移動")
                val relative = dirs.toRelativePath(target)
                    ?: throw IllegalStateException("置き場のファイルの場所を記録できません")
                songDao.update(base.copy(id = id, filePath = relative))
            }
            timer.lap("DBの確定")
            // 【調査用】結果を残す(登録画面の「登録しました」の下に出る)。
            // 再生記録(PlaybackDebugLog)には入れない: 一括取り込みで数百行になり、無音の件の記録を押し流すため
            val text = timer.report(
                "形式: ${kind.ext}(${kind.name}) / 長さ: ${duration ?: "?"}秒 / " +
                    "大きさ: ${mb(srcBytes)} → ${mb(outBytes)}\n" +
                    "裏の音量測定: 始めたとき ${yesNo(measuringAtStart)} / 終わったとき ${yesNo(AutoLoudness.isRunning)}"
            )
            RegisterTiming.lastText = text
        } catch (e: Exception) {
            // DBは巻き戻っている。ファイルも元に戻す(戻せなかったら、次回の後始末が拾う)
            tmp.delete()
            val d = dest
            if (d != null && d.exists()) {
                if (srcGone) {
                    try {
                        moveFileTo(d, src)
                    } catch (e2: Exception) {
                        // 置き場に残る → 尋常ならざるモードの「DBにない曲を入力へ吐き出す」で戻せる
                    }
                } else {
                    d.delete()
                }
            }
            throw e
        }
    }
}

// ---------- 本体で作業(重い作業を、本体の記憶装置のキャッシュでやる) ----------
// 使っている場所: registerSong(上)

// キャッシュの中の作業用フォルダの名前
private const val LOCAL_WORK_DIR = "register-work"

// 本体で作業できるように用意する。できれば true、できなければ(空きが足りない・作れない)false。
// 前回アプリが落ちて残った途中のファイルは、ここで消す(libraryLock の中で呼ぶので、使用中のものは無い)
private fun prepareLocalWork(dir: File, srcBytes: Long): Boolean {
    return try {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return false
        dir.listFiles()?.forEach { it.delete() }
        // 元のコピー + できあがり + 余裕(変換で大きくなることはまず無いが、多めに見る)
        dir.usableSpace > srcBytes * 3 + 50L * 1024 * 1024
    } catch (e: Exception) {
        false
    }
}

// src を dest へ、1MB ずつのかたまりでコピーする(SDカードは、細切れより一気に読み書きするほうがずっと速い)。
// sync = true なら、最後に記憶装置へ確実に書き出す(SDカードへのコピーで使う)。
// 失敗したら例外(dest は呼び出し側で消す)。大きさが元と合わなくても例外
private fun copyInBigChunks(src: File, dest: File, sync: Boolean) {
    FileInputStream(src).use { input ->
        FileOutputStream(dest).use { out ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            if (sync) out.fd.sync()
        }
    }
    if (dest.length() != src.length()) throw IOException("コピーしたファイルの大きさが元と合いません")
}

// ---------- 【調査用・一時的】登録にかかった時間 ----------
// 単曲登録の保存が遅い件の調査用。原因が分かって直したら、消してよい。
// 使っている場所: registerSong(上)・RegisterScreen.kt(「登録しました」の表示)

// 最後に登録した曲の、段階ごとの時間(画面に出す文章)。登録していなければ null
object RegisterTiming {
    @Volatile
    var lastText: String? = null
}

// ストップウォッチ。lap(名前) を呼ぶたびに、前の lap からの時間を記録する
private class RegisterTimer {
    private val start = System.nanoTime()
    private var last = start
    private val laps = mutableListOf<Pair<String, Long>>()   // (段階の名前, ミリ秒)

    fun lap(name: String) {
        val now = System.nanoTime()
        laps += name to (now - last) / 1_000_000L
        last = now
    }

    // 例:「合計 15.2秒\n 順番待ち 0.0秒\n 中身の判定 0.1秒 …」
    fun report(head: String): String {
        val sb = StringBuilder()
        sb.append(head).append('\n')
        sb.append("合計 ").append(sec((last - start) / 1_000_000L))
        for ((name, ms) in laps) sb.append("\n  ").append(name).append(' ').append(sec(ms))
        return sb.toString()
    }

    private fun sec(ms: Long): String = String.format(java.util.Locale.ROOT, "%.1f秒", ms / 1000.0)
}

private fun yesNo(b: Boolean): String = if (b) "測定中" else "なし"

// バイト数を「1.23MB」の形に
private fun mb(bytes: Long): String = String.format(java.util.Locale.ROOT, "%.2fMB", bytes / 1_048_576.0)

// ---------- DBにない曲の吐き出し(手動) ----------
// 置き場の中の、DBにない曲(孤児)と、中途半端なファイル(.tmp-。作業場と、以前の版で作った 曲/ の中のもの)
class OrphanScan(val orphans: List<File>, val temps: List<File>)

// 数えるだけ(何も動かさない)。確認ダイアログに数を出すのに使う。IOスレッドで呼ぶこと
suspend fun scanOrphans(db: AppDatabase, dirs: StorageDirs): OrphanScan = libraryLock.withLock {
    scanOrphansUnlocked(db, dirs)
}

private suspend fun scanOrphansUnlocked(db: AppDatabase, dirs: StorageDirs): OrphanScan {
    val known = db.songDao().allFilePaths().toHashSet()
    val orphans = mutableListOf<File>()
    val temps = mutableListOf<File>()
    for (f in dirs.librarySongs.walkTopDown().filter { it.isFile }) {
        if (f.name.startsWith(".tmp-")) {
            temps += f
            continue
        }
        val relative = dirs.toRelativePath(f) ?: continue
        if (relative !in known) orphans += f
    }
    // 作業場: .tmp- だけを後始末の対象にする(ユーザーが間違えて入れたファイルは触らない)
    dirs.libraryWork.listFiles()?.forEach { f ->
        if (f.isFile && f.name.startsWith(".tmp-")) temps += f
    }
    return OrphanScan(orphans, temps)
}

// 吐き出しの結果: 入力へ戻した数・戻せなかった数・消した .tmp- の数
class OrphanReleaseResult(val released: Int, val failed: Int, val tempsDeleted: Int)

// DBにない曲を入力フォルダへ戻し、.tmp- を消す。名前は置き場の形のまま(重なれば「 (2)」など)。
// 実行の直前にもう一度調べ直す(確認ダイアログを出している間に変わっていてもよいように)。
// 登録と同時に動かないよう、libraryLock を持って動く。IOスレッドで呼ぶこと
suspend fun releaseOrphans(db: AppDatabase, dirs: StorageDirs): OrphanReleaseResult = libraryLock.withLock {
    dirs.ensureFolders()?.let { throw IOException(it) }
    val scan = scanOrphansUnlocked(db, dirs)
    var tempsDeleted = 0
    for (t in scan.temps) if (t.delete()) tempsDeleted++
    var released = 0
    var failed = 0
    for (f in scan.orphans) {
        try {
            val (stem, ext) = splitExtension(f.name)
            moveFileTo(f, File(dirs.input, availableName(dirs.input, stem, ext)))
            released++
        } catch (e: Exception) {
            failed++   // 置き場に残る。もう一度押せば、また試す
        }
    }
    OrphanReleaseResult(released, failed, tempsDeleted)
}
