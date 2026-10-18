package com.example.aiphone

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * バックグラウンド処理の共通部品。
 *
 * - [thread] : 素の Thread と同じ使い方(start / interrupt / join)のまま、中で起きた想定外の例外をログに残して
 *   アプリが落ちないようにする。ブロッキング入出力のスレッドは、これまで通りスレッドで動かす。
 * - [warn] / [tryLog] : 失敗を握りつぶさずにログへ残す。同じ内容が連続しても 5 秒に 1 回だけ出す(ループ内でログが溢れない)。
 */
object Bg {
    private const val TAG = "RLAudio"
    private const val INTERVAL_MS = 5_000L
    private val lastLogged = ConcurrentHashMap<String, Long>()

    fun warn(what: String, e: Throwable) {
        val now = System.currentTimeMillis()
        val prev = lastLogged[what]
        if (prev != null && now - prev < INTERVAL_MS) return
        lastLogged[what] = now
        Log.w(TAG, "[warn] $what: ${e.javaClass.simpleName}: ${e.message}")
    }

    /** block を実行し、例外ならログに残して null を返す */
    inline fun <T> tryLog(what: String, block: () -> T): T? =
        try { block() } catch (e: Throwable) { warn(what, e); null }

    /** Thread(block, name) の代わり。割り込み(InterruptedException)以外の例外はログに残す */
    fun thread(block: () -> Unit, name: String): Thread = Thread({
        try {
            block()
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            Log.e(TAG, "[thread:$name] 想定外の例外で終了: ${e.javaClass.simpleName}: ${e.message}", e)
        }
    }, name)
}
