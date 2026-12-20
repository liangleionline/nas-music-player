package com.lianglei.nasmusic.ui.screens

import android.app.Activity
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lianglei.nasmusic.R
import com.lianglei.nasmusic.data.DeleteLogger
import com.lianglei.nasmusic.data.FnOsClient
import com.lianglei.nasmusic.data.LibraryAutoRefresh
import com.lianglei.nasmusic.data.NasAccountStore
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.data.SongDeleter
import kotlinx.coroutines.launch

/** 删除流程当前停在哪一步 */
private sealed interface DeleteStep {
    object Idle : DeleteStep
    object ConfirmNas : DeleteStep
    object ConfirmLocal : DeleteStep
    object NasLogin : DeleteStep
    data class TwoFactor(val accessToken: String) : DeleteStep
    object Busy : DeleteStep
    object Error : DeleteStep
    object RefreshBlocked : DeleteStep
}

/**
 * v1.5.74：「歌曲信息（更多）」面板最下面的红底白字【永久删除】按钮 + 整套确认/登录/提示弹窗。
 *
 * 流程：
 *  点按钮 → （若正在全量更新曲库：弹进度框挡住，实时显示 xxx/xxx 首）
 *          → 最终确认框
 *          → 先拿"当前登录的飞牛账号"试连 fnOS；不行就弹 NAS 账号登录框（支持两步验证）
 *          → 成功：toast「已将歌曲置于回收站」+ 本地曲库/缓存/队列/歌词同步清掉
 *          → 失败：按错误码给具体原因（权限不足 / 网络故障 / 文件不存在…）
 *
 * 本地音源：Android 9 及以下先用我们自己的确认框，Android 10+ 直接拉起系统删除确认框
 * （用户要求"系统自带弹窗我们就不弹了"）。
 */
@Composable
internal fun SongDeleteSection(song: Song, ctx: Context, onDeleted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember(song.id) { mutableStateOf<DeleteStep>(DeleteStep.Idle) }
    var errorText by remember(song.id) { mutableStateOf("") }
    /** 失败时的 errno，用来决定是不是要引导"换个有权限的账号" */
    var errorErrno by remember(song.id) { mutableStateOf(0) }
    var busyText by remember(song.id) { mutableStateOf("") }
    var loginUser by remember(song.id) { mutableStateOf(NasAccountStore.prefillUser()) }
    var loginPwd by remember(song.id) { mutableStateOf("") }
    var loginError by remember(song.id) { mutableStateOf("") }
    var twofaCode by remember(song.id) { mutableStateOf("") }
    var twofaError by remember(song.id) { mutableStateOf("") }
    var twofaToken by remember(song.id) { mutableStateOf("") }
    var session by remember(song.id) { mutableStateOf<FnOsClient?>(null) }

    // 面板/页面销毁时把这条 WebSocket 关掉，别留在后台
    DisposableEffect(song.id) {
        onDispose { runCatching { session?.close() } }
    }

    val systemDeleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        DeleteLogger.log("local", "系统删除确认框返回：resultCode=${result.resultCode}（RESULT_OK=${Activity.RESULT_OK}）")
        if (result.resultCode == Activity.RESULT_OK) {
            // 系统已经删掉了文件，这里只需要把 App 内的痕迹清掉
            SongDeleter.cleanupAfterDelete(ctx, song)
            Toast.makeText(ctx, ctx.getString(R.string.delete_success_local), Toast.LENGTH_LONG).show()
            step = DeleteStep.Idle
            onDeleted()
        } else {
            DeleteLogger.log("local", "用户取消或系统未删除")
            step = DeleteStep.Idle
            Toast.makeText(ctx, ctx.getString(R.string.delete_canceled), Toast.LENGTH_SHORT).show()
        }
    }

    fun closeSession() {
        runCatching { session?.close() }
        session = null
    }

    fun finishNasSuccess() {
        closeSession()
        DeleteLogger.log("ui", "开始同步 App 内数据（曲库/队列/缓存/歌词）")
        SongDeleter.cleanupAfterDelete(ctx, song)
        DeleteLogger.log("ui", "流程结束（成功）")
        DeleteLogger.finish()
        Toast.makeText(ctx, ctx.getString(R.string.delete_success_nas), Toast.LENGTH_LONG).show()
        step = DeleteStep.Idle
        onDeleted()
    }

    fun launchSystemDelete() {
        val uri = SongDeleter.localUri(song)
        DeleteLogger.log("local", "拉起系统删除流程 uri=$uri SDK=${Build.VERSION.SDK_INT}")
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val pi = MediaStore.createDeleteRequest(ctx.contentResolver, listOf(uri))
                systemDeleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                DeleteLogger.log("local", "已拉起 MediaStore.createDeleteRequest 系统确认框")
            } catch (t: Throwable) {
                DeleteLogger.log("local", "拉起系统删除确认失败：${t.javaClass.simpleName}: ${t.message}")
                errorText = "拉起系统删除确认失败：${t.message ?: t.javaClass.simpleName}"
                step = DeleteStep.Error
            }
            return
        }
        // Android 10：直接删，被拦下来就交给系统的 RecoverableSecurityException 确认框
        try {
            val n = ctx.contentResolver.delete(uri, null, null)
            if (n > 0) {
                SongDeleter.cleanupAfterDelete(ctx, song)
                Toast.makeText(ctx, ctx.getString(R.string.delete_success_local), Toast.LENGTH_LONG).show()
                step = DeleteStep.Idle
                onDeleted()
            } else {
                // 删不到（索引里已经没有）：当作已删除，清掉本地痕迹
                SongDeleter.cleanupAfterDelete(ctx, song)
                Toast.makeText(ctx, ctx.getString(R.string.delete_success_local), Toast.LENGTH_LONG).show()
                step = DeleteStep.Idle
                onDeleted()
            }
        } catch (se: SecurityException) {
            val rse = if (Build.VERSION.SDK_INT >= 29) se as? android.app.RecoverableSecurityException else null
            val action: IntentSender? = rse?.userAction?.actionIntent?.intentSender
            if (action != null) {
                systemDeleteLauncher.launch(IntentSenderRequest.Builder(action).build())
            } else {
                errorText = "系统不允许删除这个文件：${se.message ?: "没有写权限"}"
                step = DeleteStep.Error
            }
        } catch (t: Throwable) {
            errorText = "删除本地文件失败：${t.message ?: t.javaClass.simpleName}"
            step = DeleteStep.Error
        }
    }

    fun startDelete() {
        // 每次点按钮开一个新日志文件：Download/NASMusic/delete-yyyyMMdd-HHmmss.log
        errorErrno = 0
        val logPath = DeleteLogger.start(ctx)
        DeleteLogger.log("ui", "点击【永久删除】id=${song.id} 标题「${song.title}」艺术家「${song.artist}」")
        DeleteLogger.log("ui", "专辑「${song.album}」目录「${song.folder}」")
        DeleteLogger.log("ui", "data=「${song.data}」")
        DeleteLogger.log("ui", "nasPath=「${song.nasPath}」 mediaUri=${song.mediaUri}")
        DeleteLogger.log("ui", "判断音源：isNasSong=${SongDeleter.isNasSong(song)} 曲库刷新中=${LibraryAutoRefresh.isRunning()}")
        DeleteLogger.log("ui", "日志文件：${logPath ?: "（创建失败，只能看 logcat）"}")
        busyText = ctx.getString(R.string.delete_busy)
        if (LibraryAutoRefresh.isRunning()) {
            DeleteLogger.log("ui", "曲库正在全量更新，先拦住删除")
            step = DeleteStep.RefreshBlocked
            return
        }
        if (SongDeleter.isNasSong(song)) {
            DeleteLogger.log("ui", "NAS 歌曲 → 弹确认框")
            step = DeleteStep.ConfirmNas
        } else {
            if (SongDeleter.localNeedsOwnConfirm()) {
                DeleteLogger.log("ui", "本地歌曲（Android ${Build.VERSION.SDK_INT}<29）→ 自己的确认框")
                step = DeleteStep.ConfirmLocal
            } else {
                DeleteLogger.log("ui", "本地歌曲 → 拉起系统删除确认框")
                launchSystemDelete()
            }
        }
    }

    fun doRemoveNow(client: FnOsClient) {
        scope.launch {
            // 1) 定位文件真实路径（老缓存要现查一次，查到会回填缓存）
            DeleteLogger.log("ui", "开始定位 NAS 上的真实文件路径")
            val path = runCatching { SongDeleter.resolveNasPath(song) }
                .onFailure { DeleteLogger.log("ui", "定位路径抛异常：${it.javaClass.simpleName}: ${it.message}") }
                .getOrNull()
            if (path == null) {
                DeleteLogger.log("ui", "拿不到可删除路径，终止（未向 NAS 发删除请求）")
                closeSession()
                errorText = ctx.getString(R.string.delete_no_path)
                step = DeleteStep.Error
                return@launch
            }
            busyText = ctx.getString(R.string.delete_busy)
            // 2) 交给 fnOS：file.rm + moveToTrashbin=true（进回收站，可找回）
            when (val r = SongDeleter.removeToTrash(client, path)) {
                is FnOsClient.DeleteOutcome.Success -> {
                    DeleteLogger.log("ui", "NAS 删除成功，开始清理本地")
                    finishNasSuccess()
                }
                is FnOsClient.DeleteOutcome.Failed -> {
                    DeleteLogger.log("ui", "NAS 删除失败，弹错误框：errno=${r.errno} ${r.message}")
                    closeSession()
                    errorText = r.message
                    errorErrno = r.errno
                    // 权限类失败：把记住的账号清掉，下次别再用同一个人硬试
                    if (r.errno == 4352 || r.errno == 4353 || r.errno == 4101) {
                        DeleteLogger.log("ui", "权限不足，清除已保存的 NAS 账号，改为提示换账号")
                        NasAccountStore.clear()
                    }
                    step = DeleteStep.Error
                }
            }
        }
    }

    fun openSessionThenLogin(user: String, pwd: String, userInitiated: Boolean) {
        DeleteLogger.log("ui", "打开 fnOS 会话并登录（用户手动输入=$userInitiated，账号=「$user」）")
        busyText = ctx.getString(R.string.delete_busy)
        step = DeleteStep.Busy
        scope.launch {
            val (client, err) = SongDeleter.openSession()
            if (client == null) {
                DeleteLogger.log("ui", "连不上 fnOS：${err ?: "未知原因"}")
                closeSession()
                errorText = err ?: "连不上飞牛系统"
                step = DeleteStep.Error
                return@launch
            }
            closeSession()
            session = client
            when (val out = SongDeleter.login(client, user, pwd)) {
                is FnOsClient.LoginOutcome.Success -> {
                    if (userInitiated) NasAccountStore.save(user, pwd)
                    doRemoveNow(client)
                }
                is FnOsClient.LoginOutcome.TwoFactor -> {
                    DeleteLogger.log("ui", "需要两步验证，弹验证码框")
                    twofaToken = out.accessToken
                    twofaCode = ""
                    twofaError = ""
                    step = DeleteStep.TwoFactor(out.accessToken)
                }
                is FnOsClient.LoginOutcome.SetupRequired -> {
                    DeleteLogger.log("ui", "账号被强制两步验证但未绑定：${out.message}")
                    closeSession()
                    errorText = out.message
                    step = DeleteStep.Error
                }
                is FnOsClient.LoginOutcome.Rejected -> {
                    DeleteLogger.log("ui", "登录被拒（errno=${out.errno}）：${out.message}")
                    closeSession()
                    if (!userInitiated) {
                        // 自动拿飞牛音乐账号试的 → 失败就引导用户填 NAS 账号
                        loginUser = NasAccountStore.prefillUser()
                        loginPwd = ""
                        loginError = ctx.getString(R.string.delete_login_required) +
                                "\n（" + out.message + "）"
                        step = DeleteStep.NasLogin
                    } else {
                        loginPwd = ""
                        loginError = out.message
                        step = DeleteStep.NasLogin
                    }
                }
                is FnOsClient.LoginOutcome.Unreachable -> {
                    DeleteLogger.log("ui", "登录请求不可达：${out.message}")
                    closeSession()
                    errorText = out.message
                    step = DeleteStep.Error
                }
            }
        }
    }

    fun beginNasDelete() {
        // 先用记住的 NAS 账号，其次用本次登录飞牛音乐的账号，都没有就直接让用户输
        if (NasAccountStore.hasSaved()) {
            DeleteLogger.log("ui", "使用保存过的 NAS 系统账号：${NasAccountStore.savedUser()}")
            openSessionThenLogin(NasAccountStore.savedUser(), NasAccountStore.savedPassword(), false)
        } else if (NasAccountStore.sessionMusicPassword.isNotEmpty()) {
            DeleteLogger.log("ui", "试用本次飞牛音乐登录账号：${NasAccountStore.sessionMusicUser}")
            openSessionThenLogin(
                NasAccountStore.sessionMusicUser.ifEmpty { loginUser },
                NasAccountStore.sessionMusicPassword,
                false
            )
        } else {
            DeleteLogger.log("ui", "没有可用 NAS 账号，直接弹账号密码框")
            loginUser = NasAccountStore.prefillUser()
            loginPwd = ""
            loginError = ctx.getString(R.string.delete_login_required)
            step = DeleteStep.NasLogin
        }
    }

    // ---------------------------------------------------------------- 按钮本体

    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(Color(0xFFE0463F), RoundedCornerShape(10.dp))
                .clickable { startDelete() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                stringResource(R.string.delete_song_btn),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.delete_song_hint),
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 11.sp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
    }

    // ---------------------------------------------------------------- 弹窗

    when (val s = step) {
        is DeleteStep.ConfirmNas -> AlertDialog(
            onDismissRequest = { step = DeleteStep.Idle },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_nas, song.title)) },
            confirmButton = {
                TextButton(onClick = {
                    DeleteLogger.log("ui", "用户在 NAS 删除确认框点了【永久删除】")
                    beginNasDelete()
                }) {
                    Text(stringResource(R.string.delete_song_btn), color = Color(0xFFE0463F))
                }
            },
            dismissButton = {
                TextButton(onClick = { step = DeleteStep.Idle }) { Text(stringResource(R.string.cancel)) }
            }
        )

        is DeleteStep.ConfirmLocal -> AlertDialog(
            onDismissRequest = { step = DeleteStep.Idle },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_local, song.title)) },
            confirmButton = {
                TextButton(onClick = {
                    step = DeleteStep.Idle
                    val ok = SongDeleter.deleteLocalDirect(ctx, song)
                    if (ok) {
                        SongDeleter.cleanupAfterDelete(ctx, song)
                        Toast.makeText(ctx, ctx.getString(R.string.delete_success_local), Toast.LENGTH_LONG).show()
                        onDeleted()
                    } else {
                        errorText = "本机删除失败：文件仍存在（可能没有写权限）"
                        step = DeleteStep.Error
                    }
                }) {
                    Text(stringResource(R.string.delete_song_btn), color = Color(0xFFE0463F))
                }
            },
            dismissButton = {
                TextButton(onClick = { step = DeleteStep.Idle }) { Text(stringResource(R.string.cancel)) }
            }
        )

        is DeleteStep.NasLogin -> AlertDialog(
            onDismissRequest = { step = DeleteStep.Idle },
            title = { Text(stringResource(R.string.delete_nas_login_title)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.delete_nas_login_msg),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (loginError.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(loginError, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = loginUser,
                        onValueChange = { loginUser = it },
                        label = { Text(stringResource(R.string.delete_nas_user)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = loginPwd,
                        onValueChange = { loginPwd = it },
                        label = { Text(stringResource(R.string.delete_nas_pwd)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = loginUser.isNotBlank() && loginPwd.isNotBlank(),
                    onClick = { openSessionThenLogin(loginUser.trim(), loginPwd, true) }
                ) {
                    Text(stringResource(R.string.delete_song_btn), color = Color(0xFFE0463F))
                }
            },
            dismissButton = {
                TextButton(onClick = { step = DeleteStep.Idle }) { Text(stringResource(R.string.cancel)) }
            }
        )

        is DeleteStep.TwoFactor -> AlertDialog(
            onDismissRequest = { step = DeleteStep.Idle },
            title = { Text(stringResource(R.string.delete_twofa_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.delete_twofa_msg), fontSize = 12.sp)
                    if (twofaError.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(twofaError, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = twofaCode,
                        onValueChange = { v -> twofaCode = v.filter { it.isDigit() }.take(6) },
                        label = { Text(stringResource(R.string.delete_twofa_code)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = twofaCode.length == 6,
                    onClick = {
                        val client = session
                        if (client == null) {
                            twofaError = "会话已失效，请重新登录"
                            return@TextButton
                        }
                        busyText = ctx.getString(R.string.delete_busy)
                        step = DeleteStep.Busy
                        scope.launch {
                            when (val out = SongDeleter.verifyTwoFactor(client, twofaCode, s.accessToken)) {
                                is FnOsClient.LoginOutcome.Success -> {
                                    NasAccountStore.save(loginUser.trim(), loginPwd)
                                    doRemoveNow(client)
                                }
                                is FnOsClient.LoginOutcome.Rejected -> {
                                    twofaError = out.message
                                    twofaCode = ""
                                    step = DeleteStep.TwoFactor(s.accessToken)
                                }
                                else -> {
                                    twofaError = "验证失败，请重试"
                                    step = DeleteStep.TwoFactor(s.accessToken)
                                }
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.delete_verify), color = Color(0xFFE0463F))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    closeSession()
                    step = DeleteStep.Idle
                }) { Text(stringResource(R.string.cancel)) }
            }
        )

        is DeleteStep.Busy -> AlertDialog(
            onDismissRequest = { },
            title = { Text(busyText) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.delete_busy), fontSize = 13.sp)
                }
            },
            confirmButton = {}
        )

        is DeleteStep.Error -> {
            val needsRelogin = errorErrno == 4352 || errorErrno == 4353 || errorErrno == 4101
            AlertDialog(
                onDismissRequest = { step = DeleteStep.Idle },
                title = { Text(stringResource(R.string.delete_failed_title)) },
                text = {
                    Column {
                        Text(errorText)
                        val logPath = DeleteLogger.currentDisplayPath
                        if (logPath != null) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "详细日志：$logPath",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                confirmButton = {
                    if (needsRelogin) {
                        TextButton(onClick = {
                            DeleteLogger.log("ui", "权限不足 → 用户选择换一个有权限的 NAS 账号")
                            NasAccountStore.clear()
                            loginUser = NasAccountStore.prefillUser()
                            loginPwd = ""
                            loginError = "上一账号没有删除权限，请输入有权限的账号（如 NAS 管理员）"
                            errorErrno = 0
                            step = DeleteStep.NasLogin
                        }) { Text("换个账号") }
                    } else {
                        TextButton(onClick = {
                            DeleteLogger.log("ui", "关闭失败提示，本轮日志收尾")
                            DeleteLogger.finish()
                            step = DeleteStep.Idle
                        }) { Text(stringResource(R.string.ok)) }
                    }
                },
                dismissButton = if (needsRelogin) {
                    {
                        TextButton(onClick = {
                            DeleteLogger.finish()
                            errorErrno = 0
                            step = DeleteStep.Idle
                        }) { Text(stringResource(R.string.cancel)) }
                    }
                } else null
            )
        }

        is DeleteStep.RefreshBlocked -> {
            // 实时进度：和"扫描音乐"那个对话框一个感觉，数字一路往上跳
            val running by LibraryAutoRefresh.running.collectAsState()
            val loaded by LibraryAutoRefresh.loaded.collectAsState()
            val total by LibraryAutoRefresh.total.collectAsState()
            val progressText by LibraryAutoRefresh.progressText.collectAsState()
            val frac = if (total > 0) (loaded.toFloat() / total).coerceIn(0f, 1f) else 0f
            AlertDialog(
                onDismissRequest = { if (!running) step = DeleteStep.Idle },
                title = { Text(stringResource(R.string.refresh_busy_title)) },
                text = {
                    Column {
                        Text(stringResource(R.string.refresh_busy_text, loaded, total), fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        if (progressText.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                progressText,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { step = DeleteStep.Idle }, enabled = !running) {
                        Text(if (running) stringResource(R.string.refresh_busy_wait) else stringResource(R.string.close))
                    }
                }
            )
        }

        is DeleteStep.Idle -> Unit
    }
}
