package com.example.aleatorolmusic
/*
コンテンツ（ゲームなど）に関する3つの表。
コンテンツそのもの、コンテンツの名前、
「どの曲がどのコンテンツに、どんな関わり方で所属するか」
*/
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// parentId: 親コンテンツのID(例: Final Verdict の親は Arcaea)。親なしは null
// 親が消えたら、子は親なし(null)に戻る(曲やコンテンツ自体は消えない)
@Entity(
    tableName = "content",
    foreignKeys = [ForeignKey(Content::class, ["id"], ["parentId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("parentId")]
)
data class Content(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val parentId: Long? = null
)

// isPrimary: このコンテンツの「標準表記」か。1コンテンツにつき1つだけ true にする運用
@Entity(
    tableName = "content_name",
    primaryKeys = ["contentId", "name"],
    foreignKeys = [ForeignKey(Content::class, ["id"], ["contentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("normName")]
)
data class ContentName(
    val contentId: Long,
    val name: String,
    val normName: String,
    @ColumnInfo(defaultValue = "0") val isPrimary: Boolean = false
)

@Entity(
    tableName = "song_content",
    primaryKeys = ["songId", "contentId", "relation"],
    foreignKeys = [
        ForeignKey(Song::class, ["id"], ["songId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Content::class, ["id"], ["contentId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("contentId")]
)
data class SongContent(val songId: Long, val contentId: Long, val relation: String)