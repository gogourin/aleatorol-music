package com.example.aleatorolmusic
/*
新しく登録した曲の音量を、裏で自動で測る係(docs/音量仕様.txt 第3節)。

呼ぶところ(kick):
・単曲取り込み: 登録に成功したとき(SongEditScreen.kt の doSave)
・一括取り込み: 実行が終わったとき(中断・失敗も含む。BatchImportScreen.kt の startRun)
・アプリを開いたとき(MainActivity.kt)… 途中でアプリが終わって測り残した曲を拾うため

やること:
・「まだ測っていない曲」(ファイルがあって trackPeak が NULL。SongDao.unmeasuredPlayable)を、1曲ずつ測って DB に書く
  (測り方は[音量を測る]と同じ measureAndSaveSong。LoudnessSurvey.kt)。
・登録の保存は待たせない(保存が終わってから、裏で測る)。測り終わるまでに選ばれた曲は、未測定の扱いで流れる
  (下げる側は好みの分だけ、上げる側は上げない。VolumeLevel.kt)。
・1曲ずつ(同時に測らない)。再生や画面の邪魔をしないように。
・測っている途中で、また kick されたら、今の分が終わってから、もう一度「まだ測っていない曲」を探す。
・測れなかった曲は、このアプリが動いている間は測り直さない(同じ曲で何度も失敗しないように)。
  アプリを開き直すと、もう一度だけ試す。
・アプリ(プロセス)が終わると止まる。残りは、次に開いたとき、または次の登録のときに測る。
・下調べの CSV の取り込みはしない([音量を測る]ボタンだけが行う)。
*/
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object AutoLoudness {
    // アプリ全体で1つの、裏の作業場所(画面を閉じても、アプリが動いている間は続く)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // いま測っているか
    private val running = AtomicBoolean(false)

    // 【調査用】今、裏で測っている最中か(登録が遅い件で、取り合いを疑って表示する。Registrar.kt)
    val isRunning: Boolean get() = running.get()

    // 測っている途中で kick されたか(true なら、終わったあとにもう一度探す)
    @Volatile private var again = false

    // このアプリが動いている間に、測れなかった曲(測り直さない)
    private val failedIds: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** まだ測っていない曲を、裏で測り始める(もう測っている途中なら、終わったあとにもう一度探す) */
    fun kick(context: Context) {
        val app = context.applicationContext
        again = true
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (again) {
                    again = false
                    val dirs = loadStorageDirs(app) ?: break   // 保存場所が未設定なら、ファイルが読めない
                    val db = AppDatabase.get(app)
                    for (s in db.songDao().unmeasuredPlayable()) {
                        if (s.id in failedIds) continue
                        if (!measureAndSaveSong(db, dirs, s.id, s.filePath)) failedIds += s.id
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // DB が読めないなど。次の kick でまた試す
            } finally {
                running.set(false)
                // 「終わった」と「kick された」がほぼ同時だったときの取りこぼしを防ぐ
                if (again) kick(app)
            }
        }
    }
}
