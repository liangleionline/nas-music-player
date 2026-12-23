package com.lianglei.nasmusic.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.ui.screens.TrackInfoSheet

/**
 * v1.6.4：从**任意列表行**打开的「歌曲信息（更多）」面板。
 *
 * 以前这块面板只挂在播放页上（MorphPlayerHost 在封面/标题之后组合），所以想看一眼
 * 某首歌的比特率、文件大小、评论数，必须先把它播起来、点开播放页、再点「更多」——
 * 而列表行右侧那列「⋮」只是个图标，点了什么都不会发生。
 *
 * 现在把面板本体原样复用（[TrackInfoSheet] 本来就只依赖一个 [Song]，与"当前在放哪首"
 * 无关），由首页根 Box 在最上层渲染：点任意一行的「⋮」就把这首歌的面板弹出来，
 * 面板内容、动画、返回键、遮罩、永久删除流程都与播放页里点「更多」完全一致。
 *
 * 面板里的三行跳转：
 *  - 艺术家 / 专辑：面板先收起，再把首页导航到对应详情页（和播放页里的做法一致）；
 *  - 评论：面板收起后打开评论页（播放页内的那层浮层，从列表点进来也能整屏盖上来，
 *    关闭/返回直接回到列表）。
 */
@Composable
internal fun ListSongInfoSheet(
    song: Song?,
    nav: NavHostController?,
    onDismiss: () -> Unit,
) {
    if (song == null) return
    val ctx = LocalContext.current
    TrackInfoSheet(
        song = song,
        ctx = ctx,
        onDismiss = onDismiss,
        // 用 `?.let` 而不是 `if (nav == null) null else {...}`：后者会被 K2 编译器判成
        // "条件永远为真"（和 MorphPlayer 里同款写法一样被误报），这里干脆绕开。
        onOpenArtist = nav?.let { n -> { name: String -> openArtistPage(n, name) } },
        onOpenAlbum = nav?.let { n -> { albumId: Long -> openAlbumPage(n, albumId) } },
        onOpenComments = { qqId, count ->
            PlayerPage.openComments(qqId, song.title, song.artist, count)
        },
    )
}
