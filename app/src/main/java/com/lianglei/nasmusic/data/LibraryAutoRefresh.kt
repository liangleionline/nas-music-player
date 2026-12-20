package com.lianglei.nasmusic.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * v1.5.74：切到后台时静默全量重拉 NAS 曲库。
 *
 * 为什么要在后台拉：飞牛音乐不会因为文件被删而自动更新曲库（社区已确认它连手动刷新都没有），
 * 所以 App 里删完歌只能自己先把本地那条摘掉；真正的权威数据要靠下一次整库拉取。
 * 放在"切后台"这一刻做，用户回到前台时列表已经是新的，又不会占用他用 App 时的带宽。
 *
 * 回到前台时的提示（按用户要求）：
 *  - 还在拉 → toast「正在拉取最新歌曲列表」
 *  - 已经拉完 → toast「已从NAS获取最新歌曲列表」
 *
 * [running] / [loaded] / [total] 同时给"删除被拦住"的进度对话框用（实时显示 xxx/xxx 首）。
 */
object LibraryAutoRefresh {
    private const val KEY_DIRTY = "library_dirty"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 是否正在全量拉取 */
    val running = MutableStateFlow(false)

    /** 已加载首数 / 曲库总首数（total 为 0 表示服务端还没报总数） */
    val loaded = MutableStateFlow(0)
    val total = MutableStateFlow(0)

    /** 最近一条进度文案（扫描对话框那种一行行往上滚的感觉） */
    val progressText = MutableStateFlow("")

    private var job: Job? = null

    /** 本次后台触发的刷新是否已经完成（用于回前台时给"已获取"的 toast） */
    @Volatile private var finishedInBackground = false

    /** 是否由"切后台"触发（决定完成时要不要记一笔给回前台提示） */
    @Volatile private var triggeredByBackground = false

    /**
     * v1.5.75：曲库"脏标记"。
     *
     * 用户要求：**只有刚删过歌**的那一次切后台才全量重拉，平时切后台不要每次都拉。
     * 删歌成功时 [markLibraryDirty]，后台刷新成功后清掉；用 SharedPreferences 存，
     * 进程被杀也不丢（不然删完直接划掉 App，就再也不会自动更新曲库了）。
     */
    @Volatile private var dirtyCache = false
    private var prefs: android.content.SharedPreferences? = null

    fun init(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences("library_refresh", Context.MODE_PRIVATE)
        dirtyCache = prefs?.getBoolean(KEY_DIRTY, false) ?: false
    }

    /** 删歌成功后调用：标记"曲库需要重新拉一次" */
    fun markLibraryDirty() {
        dirtyCache = true
        runCatching { prefs?.edit()?.putBoolean(KEY_DIRTY, true)?.apply() }
        DeleteLogger.log("refresh", "标记曲库待刷新（下次切后台才会拉）")
    }

    private fun isLibraryDirty(): Boolean =
        dirtyCache || (prefs?.getBoolean(KEY_DIRTY, false) ?: false)

    private fun clearLibraryDirty() {
        dirtyCache = false
        runCatching { prefs?.edit()?.remove(KEY_DIRTY)?.apply() }
    }

    fun isRunning(): Boolean = running.value

    /** App 进入后台（所有 Activity 都 stop 了） */
    fun onAppBackground() {
        val src = SourceManager.current.value
        if (src != MusicSource.FEINIU) {
            DeleteLogger.log("refresh", "切后台：音源不是飞牛（$src），不刷新")
            return
        }
        if (!SourceManager.fnConnected.value) {
            DeleteLogger.log("refresh", "切后台：飞牛未连接，不刷新")
            return
        }
        if (running.value) {
            DeleteLogger.log("refresh", "切后台：已经在刷新中，跳过")
            return
        }
        // 没删过歌就不拉：每次切后台都整库重拉太费流量/电量
        if (!isLibraryDirty()) {
            DeleteLogger.log("refresh", "切后台：没删过歌，不刷新")
            return
        }
        DeleteLogger.log("refresh", "切后台：检测到删过歌，开始静默全量刷新")
        triggeredByBackground = true
        finishedInBackground = false
        start()
    }

    /** App 回到前台（第一个 Activity start 了） */
    fun onAppForeground(ctx: Context) {
        val msg = when {
            running.value -> "正在拉取最新歌曲列表"
            finishedInBackground -> {
                finishedInBackground = false
                "已从NAS获取最新歌曲列表"
            }
            else -> return
        }
        toast(ctx, msg)
    }

    /** 手动触发一次（设置页/被删除流程复用）；返回是否真的开跑了 */
    fun startNow(): Boolean {
        if (running.value) return false
        triggeredByBackground = false
        start()
        return true
    }

    private fun start() {
        if (running.value) return
        running.value = true
        loaded.value = 0
        total.value = 0
        progressText.value = "正在连接服务器..."
        job = scope.launch {
            var ok = false
            DeleteLogger.log("refresh", "全量刷新开始")
            try {
                SourceManager.refreshFeiniu(
                    onProgress = { msg -> progressText.value = msg },
                    force = true,
                    onCounts = { l, t ->
                        loaded.value = l
                        if (t > 0) total.value = t
                    }
                )
                ok = true
            } catch (t: Throwable) {
                progressText.value = "同步失败：${t.message ?: t.javaClass.simpleName}"
                DeleteLogger.log("refresh", "全量刷新异常：${t.javaClass.simpleName}: ${t.message}")
            } finally {
                running.value = false
                job = null
                // 拉成功说明曲库是最新的，脏标记清掉：下次切后台不用再拉
                if (ok) clearLibraryDirty()
                DeleteLogger.log(
                    "refresh",
                    "全量刷新结束：ok=$ok 已加载=${loaded.value} 总数=${total.value} 脏标记=${isLibraryDirty()}"
                )
                if (triggeredByBackground) {
                    triggeredByBackground = false
                    finishedInBackground = ok
                }
            }
        }
    }

    private fun toast(ctx: Context, text: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
