package com.lianglei.nasmusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import com.lianglei.nasmusic.ui.suppressClickOnRightSwipe
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.lianglei.nasmusic.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.lianglei.nasmusic.BuildConfig
import com.lianglei.nasmusic.data.MusicRepository
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.player.PlayerManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun artUri(albumId: Long) = "content://media/external/audio/albumart/$albumId"

/** 歌曲列表排序项（歌曲页 / 文件夹内歌曲列表共用），下标即排序模式。每一项都支持正序与倒序。 */
val SongSortLabels = listOf(
    R.string.sort_added,
    R.string.sort_by_title,
    R.string.sort_by_artist,
    R.string.sort_by_album,
    R.string.sort_by_duration
)

/**
 * 歌曲排序：index 与 [SongSortLabels] 一一对应。
 * 0 = 添加时间：按库里的真实入库时间 createdAt 排序，正序 = 最近添加的在最前（与升级前默认视图一致），
 *     逆序 = 最早添加的在最前。没有可用时间戳（如本地媒体库）时退回列表原样顺序，同样支持正逆序。
 */
fun sortSongs(songs: List<Song>, mode: Int, desc: Boolean): List<Song> {
    if (mode == 0) {
        val timed = songs.filter { it.addedAt > 0 }
        // 至少两条且时间戳有区分度，才用时间排序；否则保持原样，避免"伪排序"
        if (timed.size > 1 && timed.map { it.addedAt }.distinct().size > 1) {
            val unknown = songs.filter { it.addedAt <= 0 }
            return if (desc) timed.sortedBy { it.addedAt } + unknown
            else timed.sortedByDescending { it.addedAt } + unknown
        }
        return if (desc) songs.reversed() else songs
    }
    val base = when (mode) {
        1 -> songs.sortedBy { it.title.lowercase() }
        2 -> songs.sortedBy { it.artist.lowercase() }
        3 -> songs.sortedBy { it.album.lowercase() }
        4 -> songs.sortedBy { it.duration }
        else -> songs
    }
    return if (desc) base.reversed() else base
}

/** 专辑排序项：添加时间 / 名称 / 发行年份 / 歌曲数量 */
val AlbumSortLabels = listOf(
    R.string.sort_added,
    R.string.sort_by_name,
    R.string.sort_by_year,
    R.string.sort_by_count
)

/**
 * 专辑分组排序。分组值 = (albumId, 该专辑全部歌曲)。
 * 0 = 添加时间：用专辑自身的入库时间 createdAt（缺失时退回该专辑最早的曲目入库时间），
 *     正序 = 最近添加的在最前，逆序 = 最早添加的在最前。
 * 年份、时间未知（<= 0）的专辑无论正序还是倒序都排在末尾，避免"未知值"抢占列表头部。
 */
fun sortAlbums(
    albums: List<Pair<Long, List<Song>>>,
    mode: Int,
    desc: Boolean
): List<Pair<Long, List<Song>>> {
    fun yearOf(g: List<Song>) = g.firstOrNull { it.year > 0 }?.year ?: 0
    fun nameOf(g: List<Song>) = (g.firstOrNull()?.album ?: "").lowercase()
    fun addedOf(g: List<Song>): Long =
        g.firstOrNull { it.albumAddedAt > 0 }?.albumAddedAt
            ?: (g.map { it.addedAt }.filter { it > 0 }.minOrNull() ?: 0L)
    return when (mode) {
        0 -> {
            val known = albums.filter { addedOf(it.second) > 0 }
            val unknown = albums.filter { addedOf(it.second) <= 0 }
            if (known.size > 1 && known.map { addedOf(it.second) }.distinct().size > 1) {
                if (desc) known.sortedBy { addedOf(it.second) } + unknown
                else known.sortedByDescending { addedOf(it.second) } + unknown
            } else {
                if (desc) albums.reversed() else albums
            }
        }
        1 -> albums.sortedBy { nameOf(it.second) }.let { if (desc) it.reversed() else it }
        2 -> {
            val known = albums.filter { yearOf(it.second) > 0 }.sortedBy { yearOf(it.second) }
            val unknown = albums.filter { yearOf(it.second) <= 0 }
            if (desc) known.reversed() + unknown else known + unknown
        }
        3 -> albums.sortedBy { it.second.size }.let { if (desc) it.reversed() else it }
        else -> albums
    }
}

/** 艺术家排序项：名称 / 歌曲数量 */
val ArtistSortLabels = listOf(R.string.sort_by_name, R.string.sort_by_count)

/**
 * 排序状态（内存 + 持久化）：按 [key] 读完上次的选择，[choose] 时立即写回，
 * 这样退出应用再进来还保持用户上次的排序方式。
 */
class SortStateHolder(private val key: String) {
    var mode by mutableStateOf(com.lianglei.nasmusic.data.SortPrefs.mode(key))
        private set
    var desc by mutableStateOf(com.lianglei.nasmusic.data.SortPrefs.desc(key))
        private set

    fun choose(index: Int, descending: Boolean) {
        mode = index
        desc = descending
        com.lianglei.nasmusic.data.SortPrefs.save(key, index, descending)
    }
}

@Composable
fun rememberSortState(key: String): SortStateHolder = remember(key) { SortStateHolder(key) }

/**
 * 通用排序底部弹层：与歌曲页同一套交互。
 * 点未选中的项 → 切到该排序项（保持当前方向）；点已选中的项 → 切换正序 / 倒序。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SortOptionsSheet(
    options: List<Int>,
    selected: Int,
    descending: Boolean,
    onChoose: (index: Int, desc: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(20.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.sort_title), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.sort_dir_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
            options.forEachIndexed { idx, labelRes ->
                val active = selected == idx
                Row(
                    Modifier.fillMaxWidth().clickable {
                        onChoose(idx, if (active) !descending else descending)
                    }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(labelRes),
                        fontSize = 15.sp,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    if (active) {
                        Icon(
                            if (descending) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                            contentDescription = stringResource(R.string.sort_title),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SongListScreen(
    songs: List<Song>,
    loading: Boolean,
    searchTrigger: Boolean = false,
    onPlay: (List<Song>, Int) -> Unit,
    onShuffle: (List<Song>) -> Unit = {}
) {
    var searchQuery by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    // 排序方式持久化：下次进页面沿用上次的选择
    val sort = rememberSortState(com.lianglei.nasmusic.data.SortPrefs.SONGS)
    var showSortSheet by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(searchTrigger) {
        searching = searchTrigger
        if (!searchTrigger) searchQuery = ""
    }

    // 搜索展开时按返回键先退出搜索框并清空关键字，而不是直接触发"再按一次退出"
    androidx.activity.compose.BackHandler(enabled = searching) {
        searching = false
        searchQuery = ""
    }

    val filtered = remember(songs, sort.mode, sort.desc, searchQuery) {
        val sorted = sortSongs(songs, sort.mode, sort.desc)
        if (searchQuery.isBlank()) sorted
        else sorted.filter {
            it.title.contains(searchQuery, ignoreCase = true) ||
            it.album.contains(searchQuery, ignoreCase = true) ||
            it.artist.contains(searchQuery, ignoreCase = true)
        }
    }
    Column(Modifier.fillMaxSize()) {
        // v1.5.84：顶栏下面这块留白压缩。原来上下各 16dp，加上 32dp 的状态栏留白后，
        // 列表上方空出一大片；改成上下各 2dp（整行 36dp），歌曲列表整体上提。
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            // 左上角随机播放：点击即从当前列表（含搜索过滤后的结果）随机起播，并切到随机模式
            Box(
                Modifier.size(32.dp).clickable { onShuffle(filtered) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Shuffle,
                    stringResource(R.string.shuffle),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("${filtered.size}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showSortSheet = true }) {
                Icon(Icons.Filled.Sort, stringResource(R.string.sort_title), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (searching) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.search_placeholder), fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
            Spacer(Modifier.height(8.dp))
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(filtered, key = { it.id }) { s ->
                Row(
                    Modifier.fillMaxWidth().suppressClickOnRightSwipe { onPlay(filtered, filtered.indexOf(s)) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = if (s.coverId.isNotEmpty()) com.lianglei.nasmusic.data.FnApi.coverUrl(s.coverId) else artUri(s.albumId),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, maxLines = 1, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (s.isHighQuality) {
                                Box(Modifier.background(Color(0xFFE8DCC8), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp)) {
                                    Text("HQ", color = Color(0xFF8B6F47), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("${s.artist} - ${s.album}", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, fontSize = 12.sp)
                        }
                    }
                    IconButton(
                        onClick = {
                            val r = com.lianglei.nasmusic.player.PlayerManager.playNext(s)
                            val msg = when (r) {
                                3 -> context.getString(R.string.toast_added_started)
                                2 -> context.getString(R.string.toast_moved_next)
                                1 -> context.getString(R.string.toast_added_next)
                                else -> context.getString(R.string.toast_player_not_ready)
                            }
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(36.dp)
                    ) { Icon(Icons.Filled.Add, stringResource(R.string.add_next), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                    Icon(Icons.Filled.MoreVert, "more", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }

    if (showSortSheet) {
        SortOptionsSheet(
            options = SongSortLabels,
            selected = sort.mode,
            descending = sort.desc,
            onChoose = { idx, desc ->
                sort.choose(idx, desc)
                showSortSheet = false
            },
            onDismiss = { showSortSheet = false }
        )
    }
}

@Composable
fun AlbumGridScreen(songs: List<Song>, onOpenAlbum: (Long) -> Unit) {
    val sort = rememberSortState(com.lianglei.nasmusic.data.SortPrefs.ALBUMS)
    var showSortSheet by remember { mutableStateOf(false) }
    val albums = remember(songs, sort.mode, sort.desc) {
        sortAlbums(songs.groupBy { it.albumId }.entries.map { it.key to it.value }, sort.mode, sort.desc)
    }
    Column(Modifier.fillMaxSize()) {
        // v1.5.84：与歌曲页统一——头一行改成上下各 2dp、按钮点击区 32dp（整行 36dp），
        // 原来 16dp padding + 48dp IconButton 一共 80dp，专辑网格被压得很低
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${albums.size}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            // 排序按钮：32dp 点击区，与其它分类页一致
            Box(Modifier.size(32.dp).clickable { showSortSheet = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Sort, stringResource(R.string.sort_title), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        LazyVerticalGrid(
            // v1.5.57：按可用宽度自适应列数——手机仍是 2 列，平板横屏自动铺更多列，封面不再被拉得过大
            columns = GridCells.Adaptive(minSize = 168.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(albums) { (albumId, group) ->
                // 合并后组内各曲目封面可能不同，取第一个非空封面作为专辑封面
                val coverId = group.firstOrNull { it.coverId.isNotEmpty() }?.coverId ?: ""
                Column(Modifier.padding(8.dp).suppressClickOnRightSwipe { onOpenAlbum(albumId) }) {
                    AsyncImage(
                        model = if (coverId.isNotEmpty()) com.lianglei.nasmusic.data.FnApi.coverUrl(coverId) else artUri(albumId),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(group.first().album, maxLines = 1, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(stringResource(R.string.song_count, group.size), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
    }
    if (showSortSheet) {
        SortOptionsSheet(
            options = AlbumSortLabels,
            selected = sort.mode,
            descending = sort.desc,
            onChoose = { idx, desc ->
                sort.choose(idx, desc)
                showSortSheet = false
            },
            onDismiss = { showSortSheet = false }
        )
    }
}

@Composable
fun ArtistListScreen(songs: List<Song>, onOpenArtist: (String) -> Unit) {
    val sort = rememberSortState(com.lianglei.nasmusic.data.SortPrefs.ARTISTS) // 0 = 名称，1 = 歌曲数量
    var showSortSheet by remember { mutableStateOf(false) }
    val groups = remember(songs, sort.mode, sort.desc) {
        val base = songs.groupBy { it.artist }.entries.filter { it.key.isNotBlank() }
        val sorted = when (sort.mode) {
            1 -> base.sortedBy { it.value.size }
            else -> base.sortedBy { it.key.lowercase() }
        }
        if (sort.desc) sorted.reversed() else sorted
    }
    Column(Modifier.fillMaxSize()) {
        // v1.5.84：与歌曲/专辑页统一——上下各 2dp、按钮点击区 32dp（整行 36dp）
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${groups.size}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            // 排序按钮：32dp 点击区，与歌曲页随机播放按钮同款，避免 48dp 把行撑高
            Box(Modifier.size(32.dp).clickable { showSortSheet = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Sort, stringResource(R.string.sort_title), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(groups) { (artist, group) ->
                val coverId = group.firstOrNull { it.coverId.isNotEmpty() }?.coverId ?: ""
                Row(Modifier.fillMaxWidth().padding(16.dp).suppressClickOnRightSwipe { onOpenArtist(artist) }, verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(
                        model = if (coverId.isNotEmpty()) com.lianglei.nasmusic.data.FnApi.coverUrl(coverId) else artUri(group.first().albumId),
                        contentDescription = null,
                        modifier = Modifier.size(52.dp).clip(CircleShape)
                    )
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(artist, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Text(stringResource(R.string.song_count, group.size), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        }
    }
    if (showSortSheet) {
        SortOptionsSheet(
            options = ArtistSortLabels,
            selected = sort.mode,
            descending = sort.desc,
            onChoose = { idx, desc ->
                sort.choose(idx, desc)
                showSortSheet = false
            },
            onDismiss = { showSortSheet = false }
        )
    }
}

@Composable
fun FolderListScreen(songs: List<Song>, onOpenFolder: (String) -> Unit) {
    val groups = songs.groupBy { it.folder }.entries.sortedBy { it.key }
    LazyColumn {
        item {
            // v1.5.84：与其它分类页统一压缩顶部留白（12dp → 上 4dp），卡片内部 16dp → 12dp
            Card(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.SdStorage, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(stringResource(R.string.internal_storage), fontWeight = FontWeight.Medium)
                        Text("/storage/emulated/0", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        }
        items(groups) { (folder, group) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).suppressClickOnRightSwipe { onOpenFolder(folder) }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Folder, null, tint = Color(0xFF7E57C2), modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(folder, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                    Text(stringResource(R.string.song_count, group.size), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Icon(Icons.Filled.MoreVert, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 飞牛文件夹树浏览（feature/fn-folder-browser 分支尝试实现）。
 * Song.folder 保存服务器返回的完整文件路径（如 /vol1/media/music/周杰伦/夜曲.mp3），
 * 路径按 '/' 分段，最后一段视为文件名、其余为目录层级；逐层下钻显示目录与歌曲。
 * 无路径的歌（folder == "飞牛NAS"）归入顶层歌曲列表（功能降级为平铺）。
 */
@Composable
fun FolderBrowserScreen(
    songs: List<Song>,
    currentPath: String,
    onOpenFolder: (String) -> Unit,
    onPlay: (List<Song>, Int) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // 若歌曲全部仍是旧缓存的"飞牛NAS"（无路径），自动触发一次强制刷新以拿到服务器真实路径
    var autoRefreshed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!autoRefreshed && songs.isNotEmpty() && songs.all { it.folder == "飞牛NAS" }
            && com.lianglei.nasmusic.data.SourceManager.fnConnected.value
            && !com.lianglei.nasmusic.data.SourceManager.loading.value) {
            autoRefreshed = true
            com.lianglei.nasmusic.data.SourceManager.refreshFeiniuForce()
        }
    }
    val currentSegs = remember(currentPath) {
        currentPath.trim('/').split('/').filter { it.isNotEmpty() }
    }
    // 每首歌的目录段 = 路径去掉最后一段（文件名）
    fun dirSegsOf(folder: String): List<String> {
        if (folder.isBlank() || folder == "飞牛NAS") return emptyList()
        val segs = folder.trim('/').split('/').filter { it.isNotEmpty() }
        return if (segs.size <= 1) emptyList() else segs.dropLast(1)
    }
    // 当前目录的子目录（去重 + 歌曲计数）
    val children = remember(songs, currentPath) {
        val map = LinkedHashMap<String, Pair<List<String>, Int>>()
        for (s in songs) {
            val dirs = dirSegsOf(s.folder)
            if (dirs.size <= currentSegs.size || dirs.take(currentSegs.size) != currentSegs) continue
            val name = dirs[currentSegs.size]
            val segs = currentSegs + name
            val prev = map[name]
            map[name] = segs to (if (prev == null) 1 else prev.second + 1)
        }
        map.entries.sortedBy { it.key }.map { it.value }
    }
    // 当前目录下的歌曲（复用歌曲页排序，排序方式持久化）
    val sort = rememberSortState(com.lianglei.nasmusic.data.SortPrefs.FOLDERS)
    var showSortSheet by remember { mutableStateOf(false) }
    val rawSongs = remember(songs, currentPath) {
        songs.filter { dirSegsOf(it.folder) == currentSegs }
    }
    val curSongs = remember(rawSongs, sort.mode, sort.desc) {
        sortSongs(rawSongs, sort.mode, sort.desc)
    }
    Column(Modifier.fillMaxSize()) {
        // 路径面包屑 + 排序按钮：与歌曲/专辑/艺术家页统一——16dp 左右内边距的标题行 +
        // 右侧 IconButton（v1.5.84 起与其它页同款：32dp 点击区、20dp 图标、上下各 2dp）
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (currentSegs.isEmpty()) stringResource(R.string.folder) else currentSegs.joinToString(" / "),
                fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.dir_count, children.size, curSongs.size), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            // 排序按钮：32dp 点击区，与各分类页保持一致
            Box(Modifier.size(32.dp).clickable { showSortSheet = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Sort, stringResource(R.string.sort_title), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            // 子目录
            items(children.size) { i ->
                val (segs, count) = children[i]
                Row(
                    Modifier.fillMaxWidth().suppressClickOnRightSwipe { onOpenFolder(segs.joinToString("/")) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Folder, null, tint = Color(0xFF7E57C2), modifier = Modifier.size(32.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(segs.last(), fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1)
                        Spacer(Modifier.height(2.dp))
                        Text(stringResource(R.string.song_count, count), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
            // 当前目录歌曲
            items(curSongs, key = { it.id }) { s ->
                Row(
                    Modifier.fillMaxWidth().suppressClickOnRightSwipe { onPlay(curSongs, curSongs.indexOf(s)) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = if (s.coverId.isNotEmpty()) com.lianglei.nasmusic.data.FnApi.coverUrl(s.coverId) else artUri(s.albumId),
                        contentDescription = null,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, maxLines = 1, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (s.isHighQuality) {
                                Box(Modifier.background(Color(0xFFE8DCC8), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp)) {
                                    Text("HQ", color = Color(0xFF8B6F47), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("${s.artist} - ${s.album}", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, fontSize = 12.sp)
                        }
                    }
                    IconButton(
                        onClick = {
                            val r = com.lianglei.nasmusic.player.PlayerManager.playNext(s)
                            val msg = when (r) {
                                3 -> context.getString(R.string.toast_added_started)
                                2 -> context.getString(R.string.toast_moved_next)
                                1 -> context.getString(R.string.toast_added_next)
                                else -> context.getString(R.string.toast_player_not_ready)
                            }
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(36.dp)
                    ) { Icon(Icons.Filled.Add, stringResource(R.string.add_next), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                    Icon(Icons.Filled.MoreVert, "more", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                }
            }
            if (children.isEmpty() && curSongs.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.no_songs_in_dir), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                }
            }
            if (currentSegs.isEmpty() && children.isEmpty() && curSongs.isNotEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                        Text(
                            stringResource(R.string.no_dir_structure),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
    if (showSortSheet) {
        SortOptionsSheet(
            options = SongSortLabels,
            selected = sort.mode,
            descending = sort.desc,
            onChoose = { idx, desc ->
                sort.choose(idx, desc)
                showSortSheet = false
            },
            onDismiss = { showSortSheet = false }
        )
    }
}

@Composable
fun PlaylistScreen(
    playlists: List<com.lianglei.nasmusic.data.FnApi.FnPlaylist>,
    loading: Boolean = false,
    onOpenPlaylist: (String) -> Unit = {}
) {
    // v1.5.84：与其它分类页统一压缩顶部留白（上 16dp → 2dp，左右/底部保持 16dp）
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 16.dp)) {
        if (playlists.isEmpty()) {
            // v1.5.11：正在拉歌单时显示加载中，只有确认"服务器上没有歌单"才显示暂无歌单
            // （旧版不管在不在加载都报"暂无歌单"，于是打开时闪一下空页、过一会歌单又冒出来）
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator()
                else Text(stringResource(R.string.no_playlists), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        LazyColumn {
            items(playlists) { p ->
                Row(
                    Modifier.fillMaxWidth().suppressClickOnRightSwipe { onOpenPlaylist(p.guid) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (p.coverId.isNotEmpty()) {
                        AsyncImage(
                            model = com.lianglei.nasmusic.data.FnApi.coverUrl(p.coverId),
                            contentDescription = null,
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                        )
                    } else {
                        Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
                    }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(p.name, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        if (p.trackCount > 0) {
                            Text(stringResource(R.string.song_count, p.trackCount), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceholderRow(title: String, sub: String, onClick: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().suppressClickOnRightSwipe { onClick() }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 16.sp)
            Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}

@Composable
fun ScanSourceScreen() {
    val context = LocalContext.current
    val currentSource by com.lianglei.nasmusic.data.SourceManager.current.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var scanLog by remember { mutableStateOf(listOf<String>()) }
    var showDialog by remember { mutableStateOf(false) }
    val prefs = remember { context.getSharedPreferences("scan_prefs", android.content.Context.MODE_PRIVATE) }
    var skipShort by remember { mutableStateOf(prefs.getBoolean("skip_short", true)) }
    var customFolders by remember { mutableStateOf(prefs.getStringSet("custom_folders", setOf())?.toList() ?: emptyList()) }
    var blockedFolders by remember { mutableStateOf(prefs.getStringSet("blocked_folders", setOf())?.toList() ?: emptyList()) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            val path = it.toString()
            customFolders = customFolders + path
            prefs.edit().putStringSet("custom_folders", customFolders.toSet()).apply()
        }
    }

    // NAS mode: just a refresh button
    if (currentSource == com.lianglei.nasmusic.data.MusicSource.FEINIU) {
        LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
            item {
                Spacer(Modifier.height(40.dp))
                Card(
                    Modifier.fillMaxWidth().clickable(enabled = !scanning) {
                        scanning = true
                        scanLog = emptyList()
                        scope.launch {
                            com.lianglei.nasmusic.data.SourceManager.refreshFeiniuForce { msg ->
                                scanLog = scanLog + msg
                            }
                            scanning = false
                            showDialog = true
                        }
                    }
                ) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Refresh, null, tint = Color(0xFF1F6FEB))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.reload_from_server), color = Color(0xFF1F6FEB), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    } else {
        // Local mode: folder scanner
        LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
            item { Spacer(Modifier.height(20.dp)) }
            item {
                Card(
                    Modifier.fillMaxWidth().clickable(enabled = !scanning) {
                        scanning = true
                        scanLog = emptyList()
                        scope.launch {
                            try {
                                scanLog = scanLog + context.getString(R.string.scan_starting)
                                com.lianglei.nasmusic.data.SourceManager.refreshLocalForce(context)
                                val count = com.lianglei.nasmusic.data.SourceManager.songs.value.size
                                scanLog = scanLog + context.getString(R.string.scan_done, count)
                            } catch (t: Throwable) {
                                scanLog = scanLog + context.getString(R.string.scan_error, t.message ?: "")
                            }
                            scanning = false
                            showDialog = true
                        }
                    }
                ) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Refresh, null, tint = Color(0xFF1F6FEB))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.scan_start_btn), color = Color(0xFF1F6FEB), fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Custom folders
            item {
                Text(stringResource(R.string.custom_folders), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
            }
            items(customFolders) { folder ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(folder.takeLast(40), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        }
                        Icon(Icons.Filled.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable {
                            customFolders = customFolders - folder
                            prefs.edit().putStringSet("custom_folders", customFolders.toSet()).apply()
                        })
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.clickable { launcher.launch(null) }.padding(16.dp)) {
                        Icon(Icons.Filled.CreateNewFolder, null, tint = Color(0xFF1F6FEB))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.add_custom_folder), color = Color(0xFF1F6FEB))
                    }
                }
            }

            // Settings
            item {
                Text(stringResource(R.string.settings), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
            }
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.skip_short_audio), Modifier.weight(1f))
                        Switch(checked = skipShort, onCheckedChange = {
                            skipShort = it
                            prefs.edit().putBoolean("skip_short", it).apply()
                        })
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.clickable {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        context.startActivity(intent)
                    }.padding(16.dp)) {
                        Text(stringResource(R.string.manage_permission), Modifier.weight(1f))
                        Icon(Icons.Filled.OpenInNew, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Blocked folders
            item {
                Text(stringResource(R.string.blocked_folders), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
            }
            items(blockedFolders) { folder ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.FolderOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(folder.takeLast(40), fontSize = 14.sp)
                        }
                        Icon(Icons.Filled.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable {
                            blockedFolders = blockedFolders - folder
                            prefs.edit().putStringSet("blocked_folders", blockedFolders.toSet()).apply()
                        })
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.clickable { launcher.launch(null) }.padding(16.dp)) {
                        Icon(Icons.Filled.Add, null, tint = Color(0xFF1F6FEB))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.add_blocked_folder), color = Color(0xFF1F6FEB))
                    }
                }
            }
        }
    }

    // Scanning progress dialog
    // v1.5.24：固定宽度（不随日志文字长短忽宽忽窄），日志有新行时自动滚到最底部
    if (showDialog || scanning) {
        val logScroll = rememberScrollState()
        LaunchedEffect(scanLog.size, showDialog) {
            // 新行加入后内容高度要到下一帧的测量阶段才更新，
            // 所以连续盯几帧，一直贴到最底部为止（最多 4 帧，约 66ms）
            repeat(4) {
                withFrameNanos { }
                if (!logScroll.isScrollInProgress && logScroll.value != logScroll.maxValue) {
                    logScroll.scrollTo(logScroll.maxValue)
                }
            }
        }
        Dialog(
            onDismissRequest = { },
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
        ) {
            Surface(
                modifier = Modifier.width(ScanDialogWidth),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp
            ) {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp)) {
                    Text(
                        if (scanning) stringResource(R.string.scanning_dialog) else stringResource(R.string.scan_complete_dialog),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.fillMaxWidth().height(200.dp).verticalScroll(logScroll)
                    ) {
                        Column {
                            scanLog.takeLast(40).forEach {
                                Text(it, fontSize = 11.sp, lineHeight = 15.sp)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = { showDialog = false },
                            enabled = !scanning
                        ) { Text(stringResource(R.string.ok)) }
                    }
                }
            }
        }
    }
}

/** 扫描日志弹窗的固定宽度（不随内容伸缩） */
private val ScanDialogWidth = 300.dp

@Composable
fun PlaceholderScreen(name: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.placeholder_suffix, name), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 设置页：音乐缓存（可自定上限）+ 封面缓存（开关/清空）+ 后台播放保护 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var cacheBytes by remember { mutableStateOf(com.lianglei.nasmusic.player.CacheManager.cacheSizeBytes()) }
    var clearing by remember { mutableStateOf(false) }
    var coverBytes by remember { mutableStateOf(com.lianglei.nasmusic.data.CoverPrefetcher.cacheSizeBytes(context)) }
    var clearingCover by remember { mutableStateOf(false) }
    var limitMb by remember { mutableIntStateOf(com.lianglei.nasmusic.player.CacheManager.limitMb) }
    var showLimitDialog by remember { mutableStateOf(false) }
    var showCoverDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    val themeMode by com.lianglei.nasmusic.data.ThemePrefs.mode.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val coverEnabled by com.lianglei.nasmusic.data.CoverPrefetcher.enabled.collectAsStateWithLifecycle()
    val coverProgress by com.lianglei.nasmusic.data.CoverPrefetcher.progress.collectAsStateWithLifecycle()
    val checkingUpdate by com.lianglei.nasmusic.data.UpdateCenter.checking.collectAsStateWithLifecycle()
    val lyricMatchEnabled by com.lianglei.nasmusic.data.LyricMatchPrefs.enabled.collectAsStateWithLifecycle()

    // 两个缓存的实际占用会随播放 / 后台预取变化，定时刷一次展示值
    LaunchedEffect(Unit) {
        while (true) {
            cacheBytes = com.lianglei.nasmusic.player.CacheManager.cacheSizeBytes()
            coverBytes = com.lianglei.nasmusic.data.CoverPrefetcher.cacheSizeBytes(context)
            kotlinx.coroutines.delay(2_000)
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏：返回 + 标题
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
            Text(stringResource(R.string.settings), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }

        // 外观主题：跟随手机 / 白天 / 夜间（v1.5.30）
        val themeLabelRes = when (themeMode) {
            com.lianglei.nasmusic.data.ThemeMode.LIGHT -> R.string.theme_light
            com.lianglei.nasmusic.data.ThemeMode.DARK -> R.string.theme_dark
            com.lianglei.nasmusic.data.ThemeMode.SYSTEM -> R.string.theme_system
        }
        Row(
            Modifier.fillMaxWidth().clickable { showThemeDialog = true }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Palette, null, tint = Color(0xFF1F6FEB), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.theme_title), fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(themeLabelRes),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
            }
            Icon(Icons.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 音乐缓存：点整行打开「上限设置」弹窗，右侧保留一键清空
        Row(
            Modifier.fillMaxWidth().clickable { showLimitDialog = true }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.DeleteSweep, null, tint = Color(0xFF4CAF50), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.play_cache), fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(
                        R.string.cache_usage,
                        fmtCacheSize(cacheBytes),
                        fmtCacheSize(limitMb.toLong() * 1024L * 1024L)
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
            }
            Button(
                onClick = {
                    clearing = true
                    scope.launch {
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.lianglei.nasmusic.player.CacheManager.clear(context)
                        }
                        cacheBytes = com.lianglei.nasmusic.player.CacheManager.cacheSizeBytes()
                        clearing = false
                    }
                },
                enabled = !clearing && cacheBytes > 0,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF4CAF50)
                ),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(if (clearing) stringResource(R.string.clearing) else stringResource(R.string.clear_cache), fontSize = 13.sp)
            }
        }

        // 封面缓存：点整行打开「打开/关闭此功能」弹窗，右侧一键清空
        Row(
            Modifier.fillMaxWidth().clickable { showCoverDialog = true }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Image, null, tint = Color(0xFF7E57C2), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.cover_prefetch_title), fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                val total = coverProgress.second
                val cached = coverProgress.first
                val desc = if (!coverEnabled) {
                    stringResource(R.string.cover_prefetch_desc_off)
                } else {
                    stringResource(R.string.cover_prefetch_desc_idle, cached, total, fmtCacheSize(coverBytes))
                }
                Text(desc, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            Button(
                onClick = {
                    clearingCover = true
                    scope.launch {
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.lianglei.nasmusic.data.CoverPrefetcher.clearCache(context)
                        }
                        coverBytes = com.lianglei.nasmusic.data.CoverPrefetcher.cacheSizeBytes(context)
                        clearingCover = false
                        if (coverEnabled) com.lianglei.nasmusic.data.CoverPrefetcher.start()
                    }
                },
                enabled = !clearingCover && coverBytes > 0,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF7E57C2)
                ),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(if (clearingCover) stringResource(R.string.clearing) else stringResource(R.string.clear_cache), fontSize = 13.sp)
            }
        }

        // 自动匹配歌词（v1.5.36）：默认开，播放页优先在线匹配逐字歌词；失败自动回退内嵌/同目录歌词
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.MusicNote, null, tint = Color(0xFF00897B), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.lyric_match_title), fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.lyric_match_desc),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
            }
            Switch(
                checked = lyricMatchEnabled,
                onCheckedChange = { enabled ->
                    com.lianglei.nasmusic.data.LyricMatchPrefs.setEnabled(context, enabled)
                }
            )
        }

        // 检查更新（v1.5.17）：查本仓库最新 Release，有更新直接下载 APK
        Row(
            Modifier.fillMaxWidth().clickable {
                if (!checkingUpdate) com.lianglei.nasmusic.data.UpdateCenter.check(context)
            }.padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Refresh, null, tint = Color(0xFFFB8C00), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.update_check_title), fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.update_check_desc, com.lianglei.nasmusic.data.UpdateCenter.currentVersion()),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
            }
            Button(
                onClick = { com.lianglei.nasmusic.data.UpdateCenter.check(context) },
                enabled = !checkingUpdate,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFFB8C00)
                ),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(
                    if (checkingUpdate) stringResource(R.string.update_checking)
                    else stringResource(R.string.update_check),
                    fontSize = 13.sp
                )
            }
        }

        // 后台播放保护：跳转系统电池/后台限制设置（v1.4.88，三星等系统会冻结后台进程导致播放被退出）
        Row(
            Modifier.fillMaxWidth().clickable { openBatterySettings(context) }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.BatteryFull, null, tint = Color(0xFF1F6FEB), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.bg_protect_title), fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                Text(stringResource(R.string.bg_protect_desc), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            Icon(Icons.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    // 音乐缓存上限弹窗：自己输入 MB
    if (showLimitDialog) {
        var input by remember { mutableStateOf(limitMb.toString()) }
        val parsed = input.toIntOrNull()
        val valid = parsed != null && parsed in
                com.lianglei.nasmusic.player.CacheManager.MIN_LIMIT_MB..com.lianglei.nasmusic.player.CacheManager.MAX_LIMIT_MB
        AlertDialog(
            onDismissRequest = { showLimitDialog = false },
            title = { Text(stringResource(R.string.music_cache_limit_title)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { s -> input = s.filter { it.isDigit() }.take(4) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.music_cache_limit_hint)) },
                        isError = input.isNotEmpty() && !valid,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                        )
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(
                            R.string.music_cache_limit_range,
                            com.lianglei.nasmusic.player.CacheManager.MIN_LIMIT_MB,
                            com.lianglei.nasmusic.player.CacheManager.MAX_LIMIT_MB
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = valid,
                    onClick = {
                        val mb = parsed ?: return@TextButton
                        com.lianglei.nasmusic.player.CacheManager.setLimitMb(context, mb)
                        limitMb = com.lianglei.nasmusic.player.CacheManager.limitMb
                        showLimitDialog = false
                        scope.launch {
                            withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.lianglei.nasmusic.player.CacheManager.trimToLimit()
                            }
                            cacheBytes = com.lianglei.nasmusic.player.CacheManager.cacheSizeBytes()
                        }
                    }
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showLimitDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    // 封面缓存功能开关弹窗：只有一个动作按钮，文案随当前状态变
    if (showCoverDialog) {
        AlertDialog(
            onDismissRequest = { showCoverDialog = false },
            title = { Text(stringResource(R.string.cover_prefetch_title)) },
            text = { Text(stringResource(R.string.cover_prefetch_dialog_desc)) },
            confirmButton = {
                TextButton(onClick = {
                    com.lianglei.nasmusic.data.CoverPrefetcher.setEnabled(context, !coverEnabled)
                    showCoverDialog = false
                }) {
                    Text(
                        if (coverEnabled) stringResource(R.string.cover_disable)
                        else stringResource(R.string.cover_enable)
                    )
                }
            }
        )
    }

    // 外观主题弹窗：跟随手机 / 白天 / 夜间（v1.5.30）
    if (showThemeDialog) {
        val themeOptions = listOf(
            com.lianglei.nasmusic.data.ThemeMode.SYSTEM to R.string.theme_system,
            com.lianglei.nasmusic.data.ThemeMode.LIGHT to R.string.theme_light,
            com.lianglei.nasmusic.data.ThemeMode.DARK to R.string.theme_dark
        )
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            title = { Text(stringResource(R.string.theme_dialog_title)) },
            text = {
                Column {
                    themeOptions.forEach { (mode, labelRes) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                com.lianglei.nasmusic.data.ThemePrefs.setMode(mode)
                                showThemeDialog = false
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = themeMode == mode,
                                onClick = {
                                    com.lianglei.nasmusic.data.ThemePrefs.setMode(mode)
                                    showThemeDialog = false
                                }
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(labelRes), fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemeDialog = false }) { Text(stringResource(R.string.ok)) }
            }
        )
    }
}


/** 打开系统「电池 / 后台限制」设置页：优先直达本应用电池设置，失败降级到应用详情页 */
private fun openBatterySettings(context: Context) {
    val pkg = context.packageName
    try {
        // 带包名参数的电池优化页（AOSP Settings$AppBatteryUsageActivity，One UI 显示单应用电池设置，含「不受限制/优化/限制」）
        context.startActivity(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .putExtra("android.intent.extra.PACKAGE_NAME", pkg)
        )
    } catch (e: Exception) {
        try {
            // 兜底：应用详情页（内含「电池」入口）
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            )
        } catch (ignored: Exception) {
        }
    }
}

/** 设置页缓存用量：1GB 以上显示 GB，其余显示 MB（100MB 以上取整，避免数字太长） */
private fun fmtCacheSize(b: Long): String = when {
    b <= 0L -> "0MB"
    b >= 1024L * 1024L * 1024L -> String.format("%.1fGB", b / 1024f / 1024f / 1024f)
    b >= 100L * 1024L * 1024L -> String.format("%.0fMB", b / 1024f / 1024f)
    else -> String.format("%.1fMB", b / 1024f / 1024f)
}

/** 统计页：按播放次数从高到低排列歌曲列表（v1.4.58） */
@Composable
fun StatsScreen(songs: List<Song>, onBack: () -> Unit, onPlay: (List<Song>, Int) -> Unit) {
    // 进入页面时从 StatsStore 读取播放次数并降序排序
    var stats by remember { mutableStateOf(emptyList<Pair<Song, Int>>()) }
    LaunchedEffect(songs) {
        val counts = com.lianglei.nasmusic.data.StatsStore.allCounts()
        stats = songs.filter { (counts[it.id] ?: 0) > 0 }
            .map { it to (counts[it.id] ?: 0) }
            .sortedByDescending { it.second }
    }
    // 统计页当前展示的歌曲顺序（按播放次数），点歌时整份传下去，保证"下一首"就是列表里的下一首
    val shownSongs = remember(stats) { stats.map { it.first } }
    // 背景跟随全局 Scaffold 底色（v1.5.10）：原来铺的米黄 #F5F2EC 与其他页面不一致，统一去掉
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
            Text(stringResource(R.string.stats), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        if (stats.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.stats_no_record), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                item {
                    Text(
                        stringResource(R.string.stats_total, stats.size),
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                    )
                }
                items(stats.size) { i ->
                    val (s, count) = stats[i]
                    Row(
                        Modifier.fillMaxWidth().suppressClickOnRightSwipe { onPlay(shownSongs, i) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.width(28.dp))
                        Spacer(Modifier.width(8.dp))
                        AsyncImage(
                            model = if (s.coverId.isNotEmpty()) com.lianglei.nasmusic.data.FnApi.coverUrl(s.coverId)
                            else "content://media/external/audio/albumart/${s.albumId}",
                            contentDescription = null,
                            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(8.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.title, maxLines = 1, fontSize = 15.sp)
                            Spacer(Modifier.height(3.dp))
                            Text("${s.artist} - ${s.album}", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, fontSize = 12.sp)
                        }
                        // 播放次数徽章
                        Box(
                            Modifier.background(Color(0xFFE8DCC8), RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(stringResource(R.string.count_times, count), color = Color(0xFF8B6F47), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AboutScreen() {
    Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState())) {
        Text("NAS Music Player", fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Spacer(Modifier.height(4.dp))
        Text("Version ${BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Spacer(Modifier.height(20.dp))

        Text(stringResource(R.string.about_title), fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.about_desc),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp
        )
        Spacer(Modifier.height(20.dp))

        Text(stringResource(R.string.open_source_refs), fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.ref_media3), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Text(stringResource(R.string.ref_compose), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Text(stringResource(R.string.ref_coil), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Text(stringResource(R.string.ref_salt), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Text(stringResource(R.string.ref_saltaudio), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Text(stringResource(R.string.ref_fnmusic), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Spacer(Modifier.height(20.dp))

        Text(stringResource(R.string.license_title), fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.license_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
        )
    }
}
