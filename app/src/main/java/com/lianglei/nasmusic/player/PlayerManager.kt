package com.lianglei.nasmusic.player

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.data.StatsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide observable player state. The Activity wires the MediaController
 * into [bind], and all Compose screens read from the exposed flows.
 */
enum class PlayMode { SEQUENTIAL, REPEAT_ALL, REPEAT_ONE, SHUFFLE }

object PlayerManager {
    private var controller: MediaController? = null
    /** 进程级连接请求（v1.5.26）：MainActivity / PlayerActivity 共用，只建一次 */
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /**
     * 播放意图（playWhenReady）：切歌缓冲时 isPlaying 会短暂变 false，
     * 播放键图标跟着闪；图标改看这个，缓冲期间不变。
     */
    private val _playWhenReady = MutableStateFlow(false)
    val playWhenReady: StateFlow<Boolean> = _playWhenReady.asStateFlow()

    /** 是否已连上播放服务（v1.5.26：播放页在数据未就绪时按此显示"连接中/恢复中"） */
    private val _bound = MutableStateFlow(false)
    val bound: StateFlow<Boolean> = _bound.asStateFlow()

    /** 恢复是否已终结（成功 / 明确放弃 / 曲库空），供 UI 区分“恢复中”和“空态”，不再永久挂“正在恢复”。 */
    private val _recoveryDone = MutableStateFlow(false)
    val recoveryDone: StateFlow<Boolean> = _recoveryDone.asStateFlow()

    /** 恢复放弃原因（空=正常或恢复中），UI 空态直接显示。 */
    private val _recoveryNote = MutableStateFlow("")
    val recoveryNote: StateFlow<String> = _recoveryNote.asStateFlow()

    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    // 播放模式：顺序播放 → 列表循环 → 单曲循环 → 随机播放（点随机按钮循环切换）
    private val _playMode = MutableStateFlow(PlayMode.REPEAT_ALL)
    val playMode: StateFlow<PlayMode> = _playMode.asStateFlow()

    // ── 播放计数（统计页数据源）：每"一轮"播放满 15 秒计一次 ──
    // 一轮 = 从头开始播放这首歌直到它结束/重播；单曲循环每循环一圈就是新的一轮，
    // 因此循环 3 圈各满 15 秒 = 计 3 次（旧实现用 countedTrackId 只允许同一首歌整场计一次，循环不多算）
    private var playedMsInTrack = 0L
    private var countedInThisPlay = false
    // tick 节流计数：每 60 次（约 30s）持久化一次播放位置
    private var tickCount = 0

    // ── NAS 断线自动重连 + 失败重试：最多自动重试 5 次，仍失败弹出询问 ──
    private const val MAX_RETRIES = 5
    private var retryCount = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // 播放位置高频刷新协程标志：与 UI 的 500ms tick() 解耦，歌词/进度条按 100ms 拿到实时位置
    private var positionTickerStarted = false
    private const val POSITION_TICK_MS = 100L
    private val _retryPrompt = MutableStateFlow(false)
    /** true = 自动重试 5 次已耗尽，等待用户在弹窗里选择"继续重试"或"切回本地" */
    val retryPrompt: StateFlow<Boolean> = _retryPrompt.asStateFlow()

    fun bind(controller: MediaController) {
        // 换绑前移除旧监听，避免重复绑定累积
        this.controller?.removeListener(playerListener)
        this.controller = controller
        controller.addListener(playerListener)
        _bound.value = true
        // v1.5.12：绑定后立刻把真实状态同步到 UI。冷启动时恢复队列会先 prepare()，
        // 而 {_isPlaying} 之前只靠 onIsPlayingChanged 更新 —— 一旦监听回调在 setUp 期间
        // 报过一次 true（或回调漏了一次 false），UI 就会一直显示"暂停键"（以为在播），
        // 而实际没有任何音频在放。这里以 controller 的真实状态为准先校正一次。
        _isPlaying.value = controller.isPlaying
        _playWhenReady.value = controller.playWhenReady
        _buffering.value = controller.playbackState == Player.STATE_BUFFERING
        // v1.5.2：重新绑定后必须把 mode 下发给底层，否则 Activity 重建/回前台时
        // 底层可能还留着上一次的 shuffle 状态，导致"显示顺序播放、实际随机跳歌"
        applyModeToController()
        // v1.5.8：controller 就绪是所有恢复动作的前提。冷启动时曲库（缓存）往往比服务连接先到，
        // 旧的恢复逻辑在 controller 为 null 时直接 return 且永不重试 → mini player 一直"未在播放"。
        if (!restoredOnce) restoreState(com.lianglei.nasmusic.data.SourceManager.songs.value)
        startPositionTicker()
    }

    /**
     * 播放位置高频刷新（100ms）：UI 的 tick() 每 500ms 才写一次 positionMs，
     * 歌词高亮/扫色与进度条会有最多半秒的阶梯滞后。这里在播放中以 100ms 粒度直接读
     * MediaController.currentPosition 写入同一 StateFlow；tick() 仍负责播放状态校正、
     * 统计计数与 30s 持久化，两者互不影响。controller 为空时跳过，换绑后自动用新实例。
     */
    private fun startPositionTicker() {
        if (positionTickerStarted) return
        positionTickerStarted = true
        scope.launch {
            while (true) {
                delay(POSITION_TICK_MS)
                val c = controller ?: continue
                if (c.isPlaying) {
                    _positionMs.value = c.currentPosition
                }
            }
        }
    }

    /**
     * v1.5.26：进程级幂等连接（MainActivity 与 PlayerActivity 都可以调用）。
     *
     * 旧实现只有 MainActivity.onStart 建连接、onDestroy 又 unbind。进程被系统回收后
     * 用户再次打开 App 时，系统可能直接恢复栈顶的 PlayerActivity（播放页），此时
     * 没有任何页面去建连接 → PlayerManager.controller 一直为 null → 队列无法从存档
     * 恢复，播放页没有任何数据（只有背景），直到返回主界面 MainActivity 重建才通。
     */
    fun ensureBound(ctx: Context) {
        if (controller != null || controllerFuture != null) return
        val app = ctx.applicationContext
        val token = SessionToken(app, ComponentName(app.packageName, PlayerService::class.java.name))
        val future = MediaController.Builder(app, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val c = runCatching { future.get() }.getOrNull()
            if (c != null) {
                bind(c)
            } else {
                // 连接失败：清掉占位，下一次 ensureBound（页面 onStart）还能重试
                controllerFuture = null
            }
        }, ContextCompat.getMainExecutor(app))
    }

    /**
     * 释放进程级连接（v1.5.26）。Activity 销毁时**不再**调用：
     * 播放页可能还在前台，把连接解绑会让它立刻变空白。只在换绑/彻底退出时用。
     */
    fun releaseConnection() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        unbind()
    }

    // v1.5.72：点歌（重建整条队列）的令牌。后台构建 MediaItem 期间又点了一首时，
    // 旧那次直接作废，不会把旧队列下发给播放器。
    private var queueToken = 0

    // v1.5.73-cold2：延迟下发期间的待生效目标。>=0 表示界面已经乐观切到这一首、
    // 但控制器里还是旧队列——这段时间 tick() 的 500ms 校正和旧队列的切歌回调
    // 都不能把 _currentIndex 拽回旧歌，否则封面会先跳回上一首、半秒后才换到新歌；
    // 快速连点时还会把中间那首依次演一遍（1→2→3）。新一次点歌直接取消旧任务，
    // 只让最后一次生效。
    private var pendingApplyJob: Job? = null
    private var pendingApplyIndex = -1

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            val idx = controller?.currentMediaItemIndex ?: return
            // v1.5.73-cold2：待下发期间旧队列的切歌回调不许覆盖乐观下标（见 pendingApplyIndex）
            if (pendingApplyIndex >= 0 && idx != pendingApplyIndex) return
            if (controller?.mediaItemCount ?: 0 > 0) {
                _currentIndex.value = idx
                _durationMs.value = controller?.duration?.coerceAtLeast(0) ?: 0
            }
            // 切歌后重新累计播放时长；计数器按"轮"归零，换歌即新一轮
            playedMsInTrack = 0L
            countedInThisPlay = false
            // 换歌即保存播放进度（v1.4.82）：下次启动从这里继续播放列表
            saveState()
        }
        override fun onIsPlayingChanged(playing: Boolean) {
            _isPlaying.value = playing
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _playWhenReady.value = playWhenReady
        }
        // v1.5.2：底层 shuffle 被外部改动时以底层为准回写 UI，保证"界面显示的模式"永远是真的
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (shuffleModeEnabled && _playMode.value != PlayMode.SHUFFLE) {
                _playMode.value = PlayMode.SHUFFLE
            } else if (!shuffleModeEnabled && _playMode.value == PlayMode.SHUFFLE) {
                _playMode.value = PlayMode.REPEAT_ALL
            }
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            _buffering.value = playbackState == Player.STATE_BUFFERING
        }
        override fun onPositionDiscontinuity(
            oldPos: Player.PositionInfo, newPos: Player.PositionInfo, reason: Int
        ) {
            val c = controller ?: return
            _positionMs.value = c.currentPosition
            _durationMs.value = c.duration.coerceAtLeast(0)
            // 同一首歌播放位置大幅回退 = 这一轮播完了（单曲循环/列表循环重头播，或用户拖回开头），
            // 视为新的一轮：清空累计时长与"本轮已计"标记，下一轮满 15 秒再计一次
            if (oldPos.mediaItemIndex == newPos.mediaItemIndex &&
                newPos.positionMs + 5000L < oldPos.positionMs) {
                playedMsInTrack = 0L
                countedInThisPlay = false
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            val c = controller ?: return
            val cur = _currentIndex.value
            val song = _queue.value.getOrNull(cur)
            val isNas = song?.data?.startsWith("http://") == true ||
                    song?.data?.startsWith("https://") == true
            if (isNas && retryCount < MAX_RETRIES) {
                retryCount++
                val n = retryCount
                scope.launch {
                    delay(1500)
                    if (c.playbackState == Player.STATE_IDLE) c.prepare()
                    c.play()
                }
            } else {
                // 本地错误或 5 次自动重试已耗尽 → 弹窗询问用户
                retryCount = 0
                _retryPrompt.value = true
            }
        }
    }

    /** 弹窗选择"继续重试"：重置计数并立即重试一次 */
    fun retryNow() {
        _retryPrompt.value = false
        retryCount = 0
        val c = controller ?: return
        scope.launch {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    /** 弹窗选择"切回本地"：停止 NAS 播放，自动切换到本地音源 */
    fun switchToLocalAfterFailure() {
        _retryPrompt.value = false
        retryCount = 0
        com.lianglei.nasmusic.data.SourceManager.switchTo(com.lianglei.nasmusic.data.MusicSource.LOCAL)
    }

    /** Activity.onStop 时调用：释放引用，避免对已释放 controller 操作导致按钮失灵/进度归零 */
    fun unbind() {
        controller?.removeListener(playerListener)
        controller = null
        _bound.value = false
    }

    /**
     * [deferApplyMs]：把 setMediaItems/prepare/play 下发给控制器的时机往后推。
     * v1.5.73：从列表点歌时默认推 450ms——一万多条 MediaItem 下发到 MediaSession
     * 是主线程上的一次大 IPC，之前它正好落在展开动画中间（后台构建一完成就下发），
     * 冷启动时这一下能卡住一两百毫秒，动画被啃掉大半。队列引用和当前下标照常
     * 立刻更新（封面/标题/走马灯马上切到新歌），只是出声晚约半秒。
     * 播放页已经开着的场景（队列页点歌）传 0，不延迟。
     * v1.5.73-cold2：同队列切歌不走这条延迟路（直接 seekTo，见函数内）；
     * 只有换了一条队列才延迟下发，且延迟期间界面下标不被 tick 拽回旧歌。
     */
    fun playQueue(songs: List<Song>, startIndex: Int, deferApplyMs: Long = 450L) {
        val c = controller ?: run {
            return
        }
        if (startIndex !in songs.indices) return
        // v1.5.73-cold2：同队列快切。之前只要换歌就整条重建一万多条 MediaItem
        // 再延迟 450ms 下发——哪怕点的就是当前队列里的另一首。控制器里已经
        // 装着这条队列时直接 seekTo 就行：封面立刻换、出声不延迟，也不用等动画。
        // 判定要够严：长度/首/尾/目标曲目都对上，且没有待下发的旧任务
        // （有待下发说明控制器里装的还不是 _queue 这条），且控制器当前曲目
        // 正是界面显示的那首——三者缺一就走下面整条下发的老路。
        val cur = _queue.value
        val sameQueue = cur.size == songs.size && songs.isNotEmpty() &&
                cur.firstOrNull()?.id == songs.first().id &&
                cur.lastOrNull()?.id == songs.last().id &&
                cur[startIndex].id == songs[startIndex].id
        val controllerHasQueue = pendingApplyIndex < 0 &&
                c.mediaItemCount == songs.size &&
                c.currentMediaItem?.mediaId ==
                cur.getOrNull(_currentIndex.value)?.id?.toString()
        if (sameQueue && controllerHasQueue) {
            queueToken++
            pendingApplyJob?.cancel()
            pendingApplyJob = null
            pendingApplyIndex = -1
            val wasSameIndex = _currentIndex.value == startIndex
            _queue.value = songs
            _currentIndex.value = startIndex
            applyModeToController()
            if (wasSameIndex) {
                if (c.playbackState != Player.STATE_READY) { c.prepare(); c.play() }
                else if (!c.isPlaying) { c.play() }
            } else {
                _positionMs.value = 0L
                _durationMs.value = 0L
                c.seekTo(startIndex, 0L)
                if (c.playbackState == Player.STATE_IDLE ||
                    c.playbackState == Player.STATE_ENDED) c.prepare()
                c.play()
            }
            return
        }
        _queue.value = songs
        // v1.5.72：界面立刻切到这一首（封面 / 标题 / 走马灯不用等控制器回调先回来）
        _currentIndex.value = startIndex
        _positionMs.value = 0L
        _durationMs.value = 0L
        // v1.5.73-cold2：取消上一次还没下发的任务，快速连点只生效最后一次；
        // 构建与延迟并行，总等待是 max(构建, defer) 而不是两者相加。
        val token = ++queueToken
        pendingApplyIndex = startIndex
        pendingApplyJob?.cancel()
        pendingApplyJob = scope.launch {
            val built = async(Dispatchers.Default) { songs.map { mediaItemOf(it) } }
            if (deferApplyMs > 0L) delay(deferApplyMs)
            val items = built.await()
            withContext(Dispatchers.Main.immediate) {
                if (token != queueToken) return@withContext
                pendingApplyIndex = -1
                pendingApplyJob = null
                val cc = controller ?: c
                cc.setMediaItems(items, startIndex, 0L)
                cc.prepare()
                applyModeToController()
                cc.play()
                // 点歌即保存（v1.4.82）：下次启动从这首歌继续
                saveState()
            }
        }
    }

    private fun mediaItemOf(s: Song): MediaItem = MediaItem.Builder()
        .setUri(s.mediaUri)
        .setMediaId(s.id.toString())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(s.title)
                .setArtist(s.artist)
                .setAlbumTitle(s.album)
                .build()
        )
        .build()

    /**
     * "下一首播放"（歌曲列表加号，v1.4.47）：
     * 把 [song] 放到当前播放曲目的下一首位置。
     * - 队列中已存在该歌曲（按 id 匹配）→ 先移除再插入到下一首位置（相当于立刻提到下一首）；
     * - 队列中不存在 → 直接插入到下一首位置；
     * - 当前无播放曲目（currentIndex < 0）→ 追加到队列末尾；
     * - v1.4.48：队列为空时添加第一首 → 自动开始播放。
     * 每次点击都执行此逻辑：最后点击的歌就是接下来最先播放的一首。
     * 返回：0 = 播放器未就绪（controller 为空）；1 = 新加入；2 = 已在队列中被提升；
     * 3 = 空队列添加第一首并已开始播放。
     */
    fun playNext(song: Song): Int {
        val c = controller ?: return 0
        val q = _queue.value.toMutableList()
        val emptyQueue = q.isEmpty()
        val cur = _currentIndex.value
        val existed = q.indexOfFirst { it.id == song.id }
        val target = if (cur in q.indices) cur + 1 else q.size
        if (existed >= 0) {
            if (existed == target) return 2 // 已经在下一首位置，无需操作
            q.removeAt(existed)
            val adjusted = if (existed < target) target - 1 else target
            q.add(adjusted, song)
            c.removeMediaItem(existed)
            c.addMediaItem(adjusted, mediaItemOf(song))
        } else {
            q.add(target, song)
            c.addMediaItem(target, mediaItemOf(song))
        }
        _queue.value = q
        // 被移除项在当前曲目之前时，Media3 会把当前索引前移一位，立即同步，避免 UI 短暂错位
        _currentIndex.value = c.currentMediaItemIndex
        if (emptyQueue) {
            // 空队列添加第一首：直接开始播放（先确保选中这首）
            c.prepare()
            if (c.currentMediaItemIndex < 0) c.seekTo(0, 0L)
            c.play()
            return 3
        }
        return if (existed >= 0) 2 else 1
    }

    /**
     * 歌曲页左上角"随机播放"按钮（v1.4.98）：切到随机模式，并从 [songs] 里随机挑一首立刻起播。
     * 队列仍是用户当前看到的完整列表，所以后续"下一首"在列表内随机跳。
     */
    fun shufflePlay(songs: List<Song>) {
        if (songs.isEmpty()) return
        val c = controller ?: return
        _playMode.value = PlayMode.SHUFFLE
        persistMode()
        applyModeToController()
        playQueue(songs, kotlin.random.Random.nextInt(songs.size))
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE ||
                c.playbackState == Player.STATE_ENDED) c.prepare()
            c.play()
        }
    }

    /** 切歌后一律自动播放：不管切之前是暂停还是播放，换完歌直接出声。 */
    private fun ensurePlaying(c: MediaController) {
        _playWhenReady.value = true
        if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) c.prepare()
        c.play()
    }

    fun next() { controller?.let { it.seekToNext(); ensurePlaying(it) } }
    fun prev() { controller?.let { it.seekToPrevious(); ensurePlaying(it) } }

    /**
     * v1.5.60：迷你播放条左右滑动切歌专用。
     *
     * 和 [prev] 的区别：seekToPrevious() 有"播放超过 3 秒就重播当前曲"的语义，
     * 滑动切歌时用户要的是明确的"换到上一首"，所以这里走 seekToPreviousMediaItem()。
     * 返回 false 表示队列到头了（没有可切的目标），调用方据此把动画弹回去。
     */
    fun nextTrack(): Boolean {
        val c = controller ?: return false
        if (!c.hasNextMediaItem()) return false
        c.seekToNextMediaItem()
        ensurePlaying(c)
        return true
    }

    fun prevTrack(): Boolean {
        val c = controller ?: return false
        if (!c.hasPreviousMediaItem()) return false
        c.seekToPreviousMediaItem()
        ensurePlaying(c)
        return true
    }
    fun seekTo(ms: Long) { controller?.seekTo(ms); _positionMs.value = ms; saveState() }

    /** 随机播放按钮：顺序播放 → 列表循环 → 单曲循环 → 随机播放，循环切换 */
    /** 右侧循环按钮：顺序播放 → 列表循环 → 单曲循环 之间切换（同时关掉随机）。 */
    fun cycleRepeatMode() {
        // 随机开着时以随机前的循环模式为基准往下切，避免第一下只关随机、图标不变像没反应
        _playMode.value = when (_playMode.value) {
            PlayMode.SEQUENTIAL -> PlayMode.REPEAT_ALL
            PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.SEQUENTIAL
        }
        persistMode()
        applyModeToController()
        toastMode()
    }

    private fun toastMode() {
        // v1.5.2：切模式后给一句文字反馈，"顺序播放"和"列表循环"图标区别不明显，避免误读
        appCtx?.let { ctx ->
            val msg = when (_playMode.value) {
                PlayMode.SEQUENTIAL -> com.lianglei.nasmusic.R.string.play_mode_sequential
                PlayMode.REPEAT_ALL -> com.lianglei.nasmusic.R.string.play_mode_repeat_all
                PlayMode.REPEAT_ONE -> com.lianglei.nasmusic.R.string.play_mode_repeat_one
                PlayMode.SHUFFLE -> com.lianglei.nasmusic.R.string.play_mode_shuffle
            }
            android.widget.Toast.makeText(ctx, ctx.getString(msg), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** 播放模式持久化：下次启动沿用上次的模式，界面显示与实际行为始终一致 */
    private fun persistMode() {
        prefs?.edit()?.putString("playMode", _playMode.value.name)?.apply()
    }

    private fun applyModeToController() {
        val c = controller ?: return
        when (_playMode.value) {
            PlayMode.SEQUENTIAL -> { c.repeatMode = Player.REPEAT_MODE_OFF; c.shuffleModeEnabled = false }
            PlayMode.REPEAT_ALL -> { c.repeatMode = Player.REPEAT_MODE_ALL; c.shuffleModeEnabled = false }
            PlayMode.REPEAT_ONE -> { c.repeatMode = Player.REPEAT_MODE_ONE; c.shuffleModeEnabled = false }
            PlayMode.SHUFFLE -> { c.repeatMode = Player.REPEAT_MODE_ALL; c.shuffleModeEnabled = true }
        }
    }

    /** 定时关闭到点：停止播放（配合 UI 层退出应用） */
    fun stopPlayback() {
        val c = controller ?: return
        c.pause()
    }

    fun removeFromQueue(index: Int) {
        controller?.removeMediaItem(index)
        val newList = _queue.value.toMutableList()
        if (index in newList.indices) newList.removeAt(index)
        _queue.value = newList
    }

    /**
     * v1.5.74：把某首歌从播放队列里彻底摘掉（歌曲被永久删除后调用）。
     * - 队列里可能出现多次，全部移除；
     * - 待下发的队列任务先作废，否则延迟任务会把已删除的歌重新灌回控制器；
     * - 队列变空时停在"无播放"状态，并落一次存档（存档里不再含这首歌）。
     */
    fun removeSongFromQueue(songId: Long) {
        queueToken++
        pendingApplyJob?.cancel()
        pendingApplyJob = null
        pendingApplyIndex = -1
        val c = controller
        var q = _queue.value.toMutableList()
        if (q.none { it.id == songId }) {
            // 队列里没有也要清存档：上次存档可能还留着它
            return
        }
        var removed = false
        var i = q.indexOfFirst { it.id == songId }
        while (i >= 0) {
            runCatching { c?.removeMediaItem(i) }
            if (i in q.indices) q.removeAt(i)
            removed = true
            i = q.indexOfFirst { it.id == songId }
        }
        if (!removed) return
        _queue.value = q
        if (q.isEmpty()) {
            _currentIndex.value = -1
            runCatching { c?.stop() }
            prefs?.let { p ->
                scope.launch(Dispatchers.IO) {
                    runCatching { p.edit().remove("queueIds").remove("index").remove("position").commit() }
                }
            }
        } else {
            _currentIndex.value = (c?.currentMediaItemIndex ?: 0).coerceIn(0, q.size - 1)
            saveState()
        }
    }

    fun clearQueue() {
        // v1.5.73-cold2：待下发的队列一并作废，别清空后又被延迟任务复活
        queueToken++
        pendingApplyJob?.cancel()
        pendingApplyJob = null
        pendingApplyIndex = -1
        controller?.stop()
        controller?.clearMediaItems()
        _queue.value = emptyList()
        _currentIndex.value = -1
        // 用户主动清空队列 = 明确不要恢复：同步清掉存档（commit 保证立刻落盘）
        prefs?.let { p ->
            scope.launch(Dispatchers.IO) {
                runCatching {
                    p.edit().remove("queueIds").remove("index").remove("position").commit()
                }
            }
        }
        restoredOnce = true
    }

    private var prefs: android.content.SharedPreferences? = null
    private var appCtx: android.content.Context? = null
    /** 一次进程内只尝试恢复一次（成功、或确认没有可恢复快照）。 */
    private var restoredOnce = false

    fun init(ctx: android.content.Context) {
        appCtx = ctx.applicationContext
        prefs = ctx.getSharedPreferences("player_state", android.content.Context.MODE_PRIVATE)
        // 恢复上次的播放模式（默认列表循环），避免重启后模式"回到默认但底层另有状态"
        val saved = prefs?.getString("playMode", PlayMode.REPEAT_ALL.name)
        _playMode.value = runCatching { PlayMode.valueOf(saved!!) }.getOrDefault(PlayMode.REPEAT_ALL)
        // v1.5.8：恢复不再只押在 UI 的 LaunchedEffect 上。曲库（本地扫描 / 飞牛缓存）晚到，
        // 这里在每次曲库变化时补一次，直到恢复完成，避免"曲库空着那一次尝试失败就永远不恢复"。
        scope.launch {
            com.lianglei.nasmusic.data.SourceManager.songs.collect { list ->
                // v1.5.56：空列表也放行。曲库刷新完成仍为空时，restoreState 据 loading 终结为
                // “暂无歌曲”空态；旧实现只在非空时触发，songs 一直空就永不恢复、UI 永久挂“正在恢复”。
                if (!restoredOnce) restoreState(list)
            }
        }
        // v1.5.50：启动“下一首”音频 + 歌词后台预加载（仅播放中；音频仅 WiFi/有线）
        appCtx?.let { NextSongPreloader.start(it) }
    }

    fun saveState() {
        val p = prefs ?: return
        val c = controller ?: return
        val q = _queue.value
        // v1.5.8：队列为空时绝不写存档。旧实现在冷启动扫库/连 NAS 期间（队列还是空）
        // 每 30s 用 tick 触发一次 saveState，把空队列覆盖到存档上，导致下次启动彻底没状态可恢复。
        if (q.isEmpty()) return
        // 保存完整队列（songId 列表）：下次启动按 id 重建队列，精确恢复到当时正在播的列表
        val ids = org.json.JSONArray(q.map { it.id.toString() }).toString()
        // v1.5.73-cold2：待下发期间控制器还是旧队列，它的下标/进度配上新队列
        // 的 ids 存下去，下次恢复就会错位；这时按界面乐观下标存、进度归零。
        val index = if (pendingApplyIndex >= 0) _currentIndex.value else c.currentMediaItemIndex
        val pos = if (pendingApplyIndex >= 0) 0L else c.currentPosition
        val source = com.lianglei.nasmusic.data.SourceManager.current.value.name
        // v1.5.8：apply() 是异步落盘，装新版 APK（进程被 force-stop）时最后一次写入可能没落盘；
        // 改为 IO 线程上 commit() 同步落盘，保证"更新前那一刻"的进度不丢。
        scope.launch(Dispatchers.IO) {
            runCatching {
                p.edit()
                    .putString("queueIds", ids)
                    .putInt("index", index)
                    .putLong("position", pos)
                    .putString("source", source)
                    .commit()
            }
        }
    }

    /** 恢复已终结（成功 / 明确放弃 / 曲库空）：落原因到 UI 空态，避免永久显示“正在恢复”。 */
    private fun finishRecovery(note: String) {
        restoredOnce = true
        _recoveryDone.value = true
        _recoveryNote.value = note
    }

    /**
     * 恢复上次播放的队列与进度（不自动播放）。
     * 可重入：controller 未绑定或曲库还在加载时直接返回，等 [bind] 或曲库流再触发一次。
     */
    fun restoreState(songs: List<Song>) {
        if (restoredOnce) return
        // 用户已经自己点了歌，不再用旧快照覆盖
        if (_queue.value.isNotEmpty()) {
            finishRecovery("")
            return
        }
        val p = prefs ?: return
        val savedIds = p.getString("queueIds", "")?.takeIf { it.isNotBlank() } ?: run {
            finishRecovery("")            // 没有快照（新装/清过），无需恢复
            Log.i("NASRecovery", "finish: no saved snapshot")
            return
        }
        val src = p.getString("source", "") ?: ""
        // 音源不一致时不恢复，避免把 NAS 队列塞进本地模式（反之亦然）
        if (src.isNotBlank() && src != com.lianglei.nasmusic.data.SourceManager.current.value.name) {
            finishRecovery("上次播放的是另一音源的歌曲，未自动恢复")
            Log.i("NASRecovery", "finish: source mismatch saved=$src current=${com.lianglei.nasmusic.data.SourceManager.current.value.name}")
            return
        }
        val pool = songs.ifEmpty { com.lianglei.nasmusic.data.SourceManager.songs.value }
        if (controller == null) {
            Log.i("NASRecovery", "wait: controller=null")
            return
        }
        if (pool.isEmpty()) {
            // 曲库还在扫描 / 连 NAS：继续等；加载完仍为空则终结为明确空态，不再永久挂“正在恢复”。
            if (com.lianglei.nasmusic.data.SourceManager.loading.value) {
                Log.i("NASRecovery", "wait: pool empty, library loading")
                return
            }
            finishRecovery("当前音源暂无歌曲，从歌曲列表选一首播放")
            Log.i("NASRecovery", "finish: library empty and not loading")
            return
        }
        val ids = mutableListOf<String>()
        try {
            val arr = org.json.JSONArray(savedIds)
            for (i in 0 until arr.length()) ids.add(arr.getString(i))
        } catch (t: Throwable) {
        }
        if (ids.isEmpty()) {
            finishRecovery("上次播放记录已损坏")
            Log.i("NASRecovery", "finish: saved ids empty/corrupt")
            return
        }
        // 按 songId 从当前曲库重建队列：仍在库里的保留，已删除的歌自动跳过
        val byId = pool.associateBy { it.id.toString() }
        val restored = ids.mapNotNull { byId[it] }
        if (restored.isEmpty()) {
            finishRecovery("上次播放的歌曲已不在当前曲库")
            Log.i("NASRecovery", "finish: saved ids not found in library (pool=${pool.size})")
            return
        }
        var idx = p.getInt("index", 0)
        if (idx !in restored.indices) idx = 0
        val pos = p.getLong("position", 0L).coerceAtLeast(0L)
        playQueueSilent(restored, idx, pos)
        finishRecovery("")
        Log.i("NASRecovery", "restored: size=${restored.size} idx=$idx pos=$pos")
    }

    private fun playQueueSilent(songs: List<Song>, startIndex: Int, position: Long) {
        if (controller == null) return
        // 立即把队列/索引/进度写进 UI 状态：否则 mini player 在 tick 第一次同步前仍显示"未在播放"
        _queue.value = songs
        _currentIndex.value = startIndex
        _positionMs.value = position
        // v1.5.12：恢复只摆好队列和进度，绝不带 playWhenReady。
        // 若底层因为上一次会话残留仍是"待播"（playWhenReady=true），这里显式停住，
        // 否则冷启动会变成"控制条显示播放中、其实没有声音"的怪状态。
        _isPlaying.value = false
        // 12k 首歌构造 MediaItem 有几十~上百毫秒开销，放到后台线程做，避免冷启动第一帧被拖住
        scope.launch {
            val items = withContext(Dispatchers.Default) { songs.map { mediaItemOf(it) } }
            val cc = controller ?: return@launch
            cc.setMediaItems(items, startIndex, position)
            // 先暂停再 prepare：恢复态必须是"暂停"，由用户自己决定要不要继续播
            cc.pause()
            cc.prepare()
            applyModeToController()
            _durationMs.value = cc.duration.coerceAtLeast(0)
            _isPlaying.value = cc.isPlaying
        }
        // Don't auto-play, just restore position
    }

    /** Call from a 500ms ticker in the UI. */
    fun tick() {
        val c = controller ?: return
        // v1.5.12：以底层真实状态为准，每 500ms 校正一次播放/缓冲状态。
        // 监听回调一旦漏一次（冷启动 setUp、MediaSession 重连、通知栏操作都可能漏），
        // 界面按钮就会长期停在错误的一侧（例如没播放却显示暂停键）。
        if (_isPlaying.value != c.isPlaying) _isPlaying.value = c.isPlaying
        val isBuffering = c.playbackState == Player.STATE_BUFFERING
        if (_buffering.value != isBuffering) _buffering.value = isBuffering
        // v1.5.73-cold2：待下发期间控制器里还是旧歌，它的进度/时长/下标
        // 都不能写回界面——旧实现每 500ms 校正一次，正好把点歌时乐观切好的
        // 封面拽回上一首，等延迟下发落地才再换回来，这就是"封面晚半秒"。
        if (pendingApplyIndex < 0) {
            _positionMs.value = c.currentPosition
            _durationMs.value = c.duration.coerceAtLeast(0)
            // Sync current index in case onMediaItemTransition was missed
            // Only sync if controller actually has items (avoids resetting to 0 on rebind when service was killed)
            if (c.mediaItemCount > 0 && c.currentMediaItemIndex != _currentIndex.value) {
                _currentIndex.value = c.currentMediaItemIndex
            }
        }
        // 每 ~30s 持久化一次当前播放位置（进程被杀时最多丢失 30s 进度）
        tickCount++
        if (tickCount % 60 == 0) saveState()
        if (pendingApplyIndex >= 0) return
        // 播放计数：本轮播放满 15 秒计一次（统计页"按播放次数"数据源）；单曲循环每圈各计一次
        if (c.isPlaying) {
            val idx = _currentIndex.value
            val song = _queue.value.getOrNull(idx)
            if (song != null) {
                playedMsInTrack += 500
                if (playedMsInTrack >= 15000L && !countedInThisPlay) {
                    countedInThisPlay = true
                    StatsStore.recordPlay(song.id)
                }
            }
        }
    }
}
