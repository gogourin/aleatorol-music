package com.example.aleatorolmusic
/*
ユーザーの表 app_user。DB version 17 で追加。将来の「楽曲情報の交換」「引き継ぎ」のための準備で、今は1行だけ。
(user という名前は、ほかの DB では予約語のことがあるので避けた)

  id   1 = このデータの持ち主。2 以降 = 交換したことのある相手(今は作らない)
  uuid その人を世界で1人に決める ID(UUIDv4。java.util.UUID.randomUUID())
  name 名前。今は登録画面が無いので NULL

1行目(id 1)は、DB を開くたびに「無ければ作る」(AppDatabase.kt の ensureOwnerRow)。
新しく入れたとき・version 16 以前から更新したとき・古いバックアップを戻したとき、のどれでも、ここで作られる。
バックアップを戻すと、DB のファイルが丸ごと入れ替わるので、バックアップの側の UUID になる(開発者の決定)。
注意: 自分のバックアップを他の人が戻すと、2人が同じ UUID になる(docs/前提書.md 第7節)。

曲の id は AUTOINCREMENT(消した番号は再利用されない)なので、将来は「持ち主の UUID + 曲の id」で、世界で1つの曲を指せる。
*/
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.sqlite.db.SupportSQLiteDatabase
import java.util.UUID

/** このデータの持ち主の id */
const val OWNER_USER_ID = 1L

@Entity(tableName = "app_user", indices = [Index(value = ["uuid"], unique = true)])
data class AppUser(
    @PrimaryKey val id: Long,
    val uuid: String,
    val name: String? = null
)

/** 持ち主の行(id 1)が無ければ、新しい UUID で作る。あれば何もしない(INSERT OR IGNORE) */
fun ensureOwnerRow(db: SupportSQLiteDatabase) {
    db.execSQL(
        "INSERT OR IGNORE INTO app_user (id, uuid, name) VALUES (?, ?, NULL)",
        arrayOf<Any>(OWNER_USER_ID, UUID.randomUUID().toString())
    )
}
