package com.example.aleatorolmusic
/*
曲の修正画面(SongEditScreen)で使う「データの箱」。
画面そのものは SongEditScreen.kt / SongEditAuthors.kt、判定は SongEditCheck.kt、
保存は SongEditSave.kt にある。

GeoGebra で例えると、ここは「スライダーや変数の一覧」にあたる。
画面(図形)は、この変数から描かれる。変数が変わると画面が自動で描き直される。
*/

// ---------- 作者行 ----------
// 画面の「作者の1行」。1行 = 1人の作者(役割は横に複数持てる)。
// 作者そのもの(DBの artist 表)ではなく「いま画面で入力中の状態」
data class AuthorRow(
    // 画面の中で行を見分けるための番号(DBとは無関係。行の追加・削除をしても変わらない)
    val key: Long,
    // 役割欄。1つの欄に1つの役割。null は「未選択の欄」。横に増やせる
    val roles: List<String?>,
    // 作者欄の文字
    val name: String,
    // 別名義欄(空欄も含む。保存時に空欄は無視する)
    val aliases: List<String>,
    // 🔍で選んだ既存の作者のID。null は「既存の作者には紐づいていない」
    val artistId: Long?,
    // 🔍で「新規作成さん」を選んだか(保存時に新しい作者を作る)。artistId とは排他
    val createNew: Boolean,
    // 紐づけた既存の作者が、すでに持っている名義の normName(「新しく登録する名義」の判定用)
    val registeredNorms: Set<String>,
    // 🔍で複数の作者を選んだとき、artistId 以外に選んだ作者のID。
    // 「同じ人」とみなして統合するまで保存できない(警告)。統合が終わると空になる
    val mergeIds: List<Long> = emptyList(),
    // コンテンツ行だけで使う: 新規作成さん(createNew)の行で選んだ「親コンテンツ」のID。
    // 画面の中だけで覚えておき、保存のときに、新しいコンテンツと一緒にDBに書く(保存するまでDBは変えない)。
    // 親にできるのは既存のコンテンツだけ。既存のコンテンツに紐づけ直したら null に戻す。作者行では常に null
    val newParentId: Long? = null
)

fun emptyAuthorRow(key: Long): AuthorRow = AuthorRow(
    key = key,
    roles = listOf<String?>(null),
    name = "",
    aliases = listOf(""),
    artistId = null,
    createNew = false,
    registeredNorms = emptySet()
)

// 何も入力されていない行か(役割も作者も別名義も空で、紐づけも無い)。この行は無視する
fun AuthorRow.isBlankRow(): Boolean =
    roles.all { it == null } &&
        isBlankName(name) &&
        aliases.all { isBlankName(it) } &&
        artistId == null &&
        !createNew

// 保存すると「不明」(ID 0)になる行か。
// ID 0 に紐づけた行、または新規作成さんで作者欄に「不明」と入力した行
fun AuthorRow.resolvesToUnknown(): Boolean =
    artistId == UNKNOWN_ARTIST_ID ||
        (createNew && !isBlankName(name) &&
            normalizeName(name) == normalizeName(UNKNOWN_ARTIST_NAME))

// 作者欄に「不明」と書いてあるか(正規化して比べる。全角・半角などの違いは同じとみなす)
fun AuthorRow.namedUnknown(): Boolean =
    !isBlankName(name) && normalizeName(name) == normalizeName(UNKNOWN_ARTIST_NAME)

// 「不明」(ID 0)に紐づけた行にする(🔍の候補で「不明」を選んだときと同じ結果)。
// 「不明」は ID 0 にしか付かないので、作者欄が「不明」なら🔍で候補を出さずに、これで紐づける
fun AuthorRow.asUnknownArtist(): AuthorRow = linkedTo(
    ArtistCandidate(
        artistId = UNKNOWN_ARTIST_ID,
        names = listOf(UNKNOWN_ARTIST_NAME),
        norms = setOf(normalizeName(UNKNOWN_ARTIST_NAME)),
        songCount = 0   // 紐づけには使わない
    )
)

// 作者欄の文字を書き換えたとき: 紐づけが外れるだけ(検索は🔍を押してから)
fun AuthorRow.withTypedName(text: String): AuthorRow = copy(
    name = text,
    artistId = null,
    createNew = false,
    registeredNorms = emptySet(),
    mergeIds = emptyList(),
    aliases = if (aliases.isEmpty()) listOf("") else aliases
)

// 🔍で「新規作成さん」を選んだとき
fun AuthorRow.asNewArtist(): AuthorRow = copy(
    artistId = null,
    createNew = true,
    registeredNorms = emptySet(),
    mergeIds = emptyList(),
    aliases = if (aliases.isEmpty()) listOf("") else aliases
)

// 🔍で既存の作者を選んだとき。
//  ・「不明」(ID 0)なら、作者欄を「不明」にして別名義欄は無くす(別名義は付けられない)
//  ・作者欄が空、または作者欄の文字が候補の名義に無い(部分一致で出た)ときは、
//    作者欄を候補の先頭の名義に置き換える。それ以外は作者欄の文字をそのまま使う
//  ・候補の既存の名義は別名義欄に入れる(入力済みの名義と重複するものは入れない)
//  ・空の別名義欄は、末尾に1つだけ残す
fun AuthorRow.linkedTo(c: ArtistCandidate): AuthorRow {
    if (c.artistId == UNKNOWN_ARTIST_ID) {
        return copy(
            artistId = UNKNOWN_ARTIST_ID,
            createNew = false,
            name = UNKNOWN_ARTIST_NAME,
            aliases = emptyList(),
            registeredNorms = c.norms,
            mergeIds = emptyList(),
            newParentId = null
        )
    }
    val typedNorm = normalizeName(name)
    val keepTyped = typedNorm.isNotEmpty() && typedNorm in c.norms
    val newName = if (keepTyped) name else (c.names.firstOrNull() ?: "")

    val have = HashSet<String>()
    have.add(normalizeName(newName))
    val keptAliases = aliases.filter { !isBlankName(it) }
    keptAliases.forEach { have.add(normalizeName(it)) }
    val added = mutableListOf<String>()
    for (n in c.names) {
        val nn = normalizeName(n)
        if (nn.isNotEmpty() && have.add(nn)) added += n
    }
    return copy(
        artistId = c.artistId,
        createNew = false,
        name = newName,
        aliases = keptAliases + added + "",
        registeredNorms = c.norms,
        mergeIds = emptyList(),
        newParentId = null   // 既存のコンテンツの親は、そのコンテンツ自体の設定(すぐ反映する方)で変える
    )
}

// 🔍で複数の作者を選んだとき(「同じ人」とみなす)。
// IDの小さいものを artistId にし、残りは mergeIds に入れる(統合が済むまで保存できない)。
// 全員の名義を別名義欄に入れる(重複は入れない)。名義は、統合すると全部が残る作者に移る
fun AuthorRow.linkedToMany(cs: List<ArtistCandidate>): AuthorRow {
    val sorted = cs.sortedBy { it.artistId }
    var r = linkedTo(sorted.first())
    for (c in sorted.drop(1)) {
        val have = HashSet<String>()
        have.add(normalizeName(r.name))
        r.aliases.forEach { have.add(normalizeName(it)) }
        val added = c.names.filter { n ->
            val nn = normalizeName(n)
            nn.isNotEmpty() && have.add(nn)
        }
        r = r.copy(
            aliases = r.aliases.filter { !isBlankName(it) } + added + "",
            registeredNorms = r.registeredNorms + c.norms
        )
    }
    return r.copy(mergeIds = sorted.drop(1).map { it.artistId })
}

// ---------- 修正画面全体の入力値 ----------
// 画面で「いま入力中の値」。
// data class なので「==」で「元の値と同じか」を一発で比べられる(変更検知)。
// 好感度(affinity)はユーザーに触らせない方針なので、ここには入れていない
// (保存時は DB 上の今の値がそのまま残る)。
data class SongForm(
    val title: String,
    val displayAuthor: String,
    val isCover: Boolean,
    // 曲度。選択肢に「未評価(NULL)」は無いので、元が null なら選ばない限り null のまま
    val songness: Int?,
    val authors: List<AuthorRow>,
    // 曲名の別名(空欄も含む。保存時に、空欄・曲名と同じもの・重複は除く)
    val aliases: List<String>,
    // コンテンツの行。作者の行と同じ形の AuthorRow を流用している:
    //   roles = 関連性(所属の仕方)、artistId = コンテンツID、aliases = 表記揺れ
    // 行が0個でも保存できる
    val contents: List<AuthorRow>,
    // ---- 歌詞(詳しくは SongEditExtra.kt) ----
    val lyricsMode: LyricsMode,
    val lyricsText: String,              // 歌詞の本文。状態が「全部/一部」以外のときも、入力済みの中身は保持する
    val lyricsFromSongId: Long?,         // 参照先の曲ID(参照を選んだときだけ保存される)
    val lyricsRefInput: String,          // 参照先ID入力欄の文字
    // ---- メモ(1つの欄。改行ごとに別のメモ) ----
    val memoText: String,
    // ---- BPM ----
    val bpm: BpmInput,
    val minBpm: BpmInput,
    val maxBpm: BpmInput,
    // ---- 音量の好み(大きめ 1 / 標準 0 / 小さめ -1。VolumeLevel.kt の VolumeChoice)----
    val volumeChoice: Int = 0
)

// DB の1曲分(Song)と作者行から、入力欄の初期値を作る
fun Song.toForm(
    authors: List<AuthorRow>,
    aliases: List<String>,
    contents: List<AuthorRow>,
    extra: ExtraLoaded
): SongForm = SongForm(
    title = title,
    displayAuthor = displayAuthor,
    isCover = isCover,
    songness = songness,
    authors = authors,
    aliases = aliases + "",   // 末尾に空の入力欄を1つ
    contents = contents,
    // lyricsFromSongId があれば、状態の値に関係なく「参照」を選んだ状態にする(保存すると状態は 0 に揃う)。
    // 参照先の曲が見つからないときは、参照先は未設定(警告が出る)
    lyricsMode = when {
        lyricsFromSongId != null -> LyricsMode.Reference
        else -> when (lyricsStatus) {
            3 -> LyricsMode.Full
            2 -> LyricsMode.Partial
            0 -> LyricsMode.None
            1 -> LyricsMode.Untranscribable
            else -> LyricsMode.Unknown
        }
    },
    lyricsText = extra.lyricsText,
    lyricsFromSongId = extra.lyricsRef?.songId,
    lyricsRefInput = lyricsFromSongId?.toString() ?: "",
    memoText = extra.memoText,
    bpm = bpmInputOf(bpm),
    minBpm = bpmInputOf(minBpm),
    maxBpm = bpmInputOf(maxBpm),
    volumeChoice = volumeChoice
)

// コンテンツ行で「コンテンツの入力がある」か(紐づけ済み、または名前・表記揺れに文字がある)。
// 関連性だけ選んで、コンテンツが空の行は、この判定が false になる(保存時は放置される)
fun AuthorRow.hasContentInput(): Boolean =
    artistId != null || createNew || !isBlankName(name) || aliases.any { !isBlankName(it) }

// 行に入力済みで、まだ登録していない名前(名前欄と別名義・表記揺れ欄のうち、登録済みでないもの)。
// 前後の空白を除き、normName が同じものは1つにする
fun AuthorRow.pendingNames(): List<String> =
    (listOf(name) + aliases)
        .filter { !isBlankName(it) && normalizeName(it) !in registeredNorms }
        .map { it.trim() }
        .distinctBy { normalizeName(it) }

// 名前の変更(標準表記の切り替えなど)があとから入ったとき、行の名前を最新にする。
// まだ登録していない、入力中の別名義(表記揺れ)は残す
fun AuthorRow.withNamesFrom(c: ArtistCandidate): AuthorRow {
    val pending = aliases.filter {
        !isBlankName(it) && normalizeName(it) !in registeredNorms && normalizeName(it) !in c.norms
    }
    return copy(
        name = c.names.firstOrNull() ?: "",
        aliases = c.names.drop(1) + pending + "",
        registeredNorms = c.norms
    )
}

// 画面を開くときにDBから読んでくるもの一式。
// contents は今は「表示だけ」(編集できるようにするのは次の段階)。
// RoleName は SongDao.kt で定義済みで、role=役割(または所属の仕方)、name=名前
data class SongEditData(
    val song: Song,
    val authors: List<AuthorRow>,
    val contentRows: List<AuthorRow>,       // コンテンツの行(AuthorRow を流用)
    val roleChoices: List<String>,
    val nameIndex: ArtistNameIndex,
    val aliases: List<String>,
    val relationChoices: List<String>,      // 関連性(所属の仕方)の選択肢リスト
    val contentIndex: ContentIndex,         // 全コンテンツの索引
    val extra: ExtraLoaded                  // 歌詞の本文・メモ・歌詞の参照先
)
