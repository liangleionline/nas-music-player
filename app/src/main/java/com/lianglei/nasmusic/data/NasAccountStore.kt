package com.lianglei.nasmusic.data

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

/**
 * v1.5.74：删除歌曲要用的 **NAS 系统账号**（和飞牛音乐账号是两套）。
 *
 * 存两份：
 *  - [sessionMusicUser]/[sessionMusicPassword]：本次进程里用户登录飞牛音乐时输入的账号密码，
 *    只放内存、不落盘。删除时先拿它试一次——很多人音乐账号就是自己的 NAS 管理员账号，
 *    试通了就不用再让用户输一遍。
 *  - SharedPreferences 里的一份：用户为删除功能专门输过的 NAS 账号，记住它，
 *    以后点删除不用每次重新输入（只存在本机 App 私有目录）。
 */
object NasAccountStore {
    private const val PREFS = "nas_system_account"
    private const val KEY_USER = "user"
    private const val KEY_PWD = "pwd"
    private const val KEY_DEVICE_ID = "device_id"

    private var prefs: SharedPreferences? = null

    @Volatile var sessionMusicUser: String = ""
        private set
    @Volatile var sessionMusicPassword: String = ""
        private set

    fun init(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** 登录飞牛音乐成功后调用（只存内存，进程结束就没了） */
    fun rememberMusicLogin(user: String, password: String) {
        sessionMusicUser = user
        sessionMusicPassword = password
    }

    fun forgetMusicLogin() {
        sessionMusicUser = ""
        sessionMusicPassword = ""
    }

    fun savedUser(): String = prefs?.getString(KEY_USER, "") ?: ""
    fun savedPassword(): String = prefs?.getString(KEY_PWD, "") ?: ""
    fun hasSaved(): Boolean = savedUser().isNotEmpty() && savedPassword().isNotEmpty()

    fun save(user: String, password: String) {
        prefs?.edit()?.putString(KEY_USER, user)?.putString(KEY_PWD, password)?.apply()
    }

    fun clear() {
        prefs?.edit()?.remove(KEY_USER)?.remove(KEY_PWD)?.apply()
    }

    /** 登录框里预填的名字：优先 NAS 账号，其次本次音乐登录名，最后是曲库登录名 */
    fun prefillUser(): String = savedUser().ifEmpty { sessionMusicUser.ifEmpty { SourceManager.fnUsername } }

    /**
     * 本机固定设备号：服务端按它记住“信任本设备”。
     * 只生成一次，之后一直用同一个，否则每次启动都是新设备、每次都要验证码。
     */
    @Synchronized
    fun deviceId(): String {
        val p = prefs ?: return fallbackDeviceId
        val old = p.getString(KEY_DEVICE_ID, "") ?: ""
        if (old.isNotEmpty()) return old
        val fresh = UUID.randomUUID().toString().replace("-", "").take(16)
        p.edit().putString(KEY_DEVICE_ID, fresh).apply()
        return fresh
    }

    private val fallbackDeviceId: String by lazy {
        UUID.randomUUID().toString().replace("-", "").take(16)
    }
}
