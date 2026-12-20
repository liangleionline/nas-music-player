package com.lianglei.nasmusic.data

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * v1.5.74：fnOS **系统** WebSocket 客户端，只干一件事——把 NAS 上的某个文件删进回收站。
 *
 * 为什么不能走音乐服务：飞牛音乐（`/music/api/v1`）没有任何删除接口，官方 App 自己都不能删源文件。
 * 删除文件是 NAS 系统级操作，走 `ws://<host>:5666/websocket?type=main` 的 `file.rm`。
 *
 * 协议（社区整理 + 第三方客户端实现，文档 https://fnosp.github.io/fnnas-api ）：
 *  1. 连上后发 `util.crypto.getRSAPub` → 拿 PEM 公钥 `pub` 和会话 id `si`；
 *  2. 登录：随机 32B AES key + 16B iv，把 `user.login` 明文加密后包成
 *     `{"req":"encrypted","iv":..,"rsa":RSA(aesKey),"aes":AES(payload)}` 发出；
 *  3. 成功响应里 `secret` 用同一对 key/iv 解密，得到 HMAC 密钥；
 *  4. 之后每个请求都要签名：`Base64(HMAC-SHA256(secret, 紧凑JSON)) + 紧凑JSON` 作为一帧；
 *  5. 删除：`{"req":"file.rm","files":["vol1/1000/..."],"moveToTrashbin":true,...}`；
 *  6. 账号开了两步验证时，登录会返回 `accessToken` 而不是 token/secret，
 *     此时把 6 位验证码用 `user.2fa.loginVerify` 加密提交一次才拿到 secret。
 *
 * 整个类里除 [close] 外都是阻塞调用，必须在 IO 线程上调用。
 */
class FnOsClient private constructor(
    private val wsUrl: String,
    // v1.5.76：日志回调（删除流程把每一步写进 Download/NASMusic/*.log）
    private val logger: ((String) -> Unit)? = null,
) : AutoCloseable {

    /** 登录结果。TwoFactor 表示要用户再补一个 6 位动态验证码。 */
    sealed class LoginOutcome {
        object Success : LoginOutcome()
        data class TwoFactor(val accessToken: String) : LoginOutcome()
        data class SetupRequired(val message: String) : LoginOutcome()
        data class Rejected(val errno: Int, val message: String) : LoginOutcome()
        data class Unreachable(val message: String) : LoginOutcome()
    }

    /** 删除结果。 */
    sealed class DeleteOutcome {
        object Success : DeleteOutcome()
        data class Failed(val errno: Int, val message: String) : DeleteOutcome()
    }

    private val inbox = LinkedBlockingQueue<String>()
    private val openLatch = CountDownLatch(1)
    @Volatile private var openError: String? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var ws: WebSocket? = null

    private var pubPem: String? = null
    private var si: String = ""
    private var aesKey: ByteArray? = null
    private var iv: ByteArray? = null
    private var hmacKey: ByteArray? = null

    /** 登录后在 NAS 上的用户 id / 是否管理员（错误提示里用得到） */
    var uid: Int = 0
        private set
    var admin: Boolean = false
        private set

    /** 主动关闭时不再把 EOF 记成"连接失败"（日志会误导） */
    @Volatile private var closedByUs = false

    /** 打开连接并拿到 RSA 公钥。返回 null 表示成功，否则是给用户看的原因。 */
    fun connect(): String? {
        if (wsUrl.isEmpty()) return "没有可用的 NAS 地址"
        log("连接 $wsUrl")
        val req = Request.Builder().url(wsUrl).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                log("WebSocket 已连接")
                openLatch.countDown()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                log("收 ← ${redact(text)}")
                inbox.offer(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // 连不上多数是端口没开放/不在同一网段/反向代理只透了 /music
                openError = t.message?.take(120) ?: t.javaClass.simpleName
                if (closedByUs) log("连接已按流程关闭")
                else log("WebSocket 失败：${t.javaClass.simpleName}: ${t.message}")
                openLatch.countDown()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                log("WebSocket 关闭 code=$code reason=$reason")
            }
        })
        if (!openLatch.await(8, TimeUnit.SECONDS)) return "连接飞牛系统超时（8 秒）"
        openError?.let { return it }
        // 第一条必须是取公钥（不加密、不签名）
        val reqid = newReqId()
        log("发 → util.crypto.getRSAPub reqid=$reqid")
        if (!sendRaw(JSONObject().put("reqid", reqid).put("req", "util.crypto.getRSAPub").toString())) {
            return "连接已断开，无法发送请求"
        }
        val resp = await(reqid, 8_000) ?: return "飞牛系统没有响应（取公钥超时）"
        val pub = resp.optString("pub", "")
        if (pub.isEmpty()) return "飞牛系统未返回加密公钥，可能版本不兼容"
        pubPem = pub
        si = resp.optString("si", "")
        log("拿到 RSA 公钥（${pub.length} 字符），si=$si")
        return null
    }

    /** 账号密码登录。 */
    fun login(user: String, password: String, stay: Boolean = true): LoginOutcome {
        val pub = pubPem ?: return LoginOutcome.Unreachable("尚未连接飞牛系统")
        val reqid = newReqId()
        val payload = JSONObject().apply {
            put("req", "user.login")
            put("reqid", reqid)
            put("user", user)
            put("password", password)
            put("deviceType", "Browser")
            put("deviceName", "NAS Music Android")
            put("stay", stay)
            put("did", deviceId)
            put("si", si)
        }
        val frame = try {
            encryptPayload(pub, payload)
        } catch (t: Throwable) {
            return LoginOutcome.Unreachable("本地加密失败：${t.message ?: t.javaClass.simpleName}")
        }
        log("发 → user.login（user=$user，密码 ${password.length} 位，AES key 32B / iv 16B / RSA 加密）")
        log("登录报文摘要：iv=${frame.optString("iv").take(8)}… rsa=${frame.optString("rsa").length}B aes=${frame.optString("aes").length}B")
        if (!sendRaw(frame.toString())) return LoginOutcome.Unreachable("连接已断开")
        val resp = await(null, 15_000) ?: return LoginOutcome.Unreachable("登录请求超时")
        return parseLoginResponse(resp)
    }

    /** 两步验证：提交 6 位验证码。 */
    fun verifyTwoFactor(code: String, accessToken: String, trustDevice: Boolean = false): LoginOutcome {
        val pub = pubPem ?: return LoginOutcome.Unreachable("尚未连接飞牛系统")
        val reqid = newReqId()
        val payload = JSONObject().apply {
            put("req", "user.2fa.loginVerify")
            put("reqid", reqid)
            put("code", code)
            put("isTrustedDevice", trustDevice)
            put("accessToken", accessToken)
            put("stay", 1)
            put("deviceType", "Browser")
            put("deviceName", "NAS Music Android")
            put("did", deviceId)
            put("si", si)
        }
        val frame = try {
            encryptPayload(pub, payload)
        } catch (t: Throwable) {
            return LoginOutcome.Unreachable("本地加密失败：${t.message ?: t.javaClass.simpleName}")
        }
        log("发 → user.2fa.loginVerify（code=${code.take(2)}****，trustDevice=$trustDevice）")
        if (!sendRaw(frame.toString())) return LoginOutcome.Unreachable("连接已断开")
        val resp = await(null, 15_000) ?: return LoginOutcome.Unreachable("验证码校验超时")
        return parseLoginResponse(resp)
    }

    /**
     * 删除一个文件（[absPath] 必须是 NAS 上的绝对路径，形如 /vol1/1000/Resources/Media/Music/x.mp3）。
     * 一律进回收站（moveToTrashbin=true）：用户点错还能救回来。
     *
     * 注意 fnOS 的 file.rm 是**异步任务**：受理时只回一条
     * `{"sysNotify":"taskInfo","taskInfo":{"req":"file.rm","reqid":"…","taskId":"…"}}`，
     * 真正的结果不会以 result 形式回来。所以这里受理成功后用 file.ls 核对父目录里
     * 这首歌还在不在，拿它当唯一判据（12 秒内消失=成功）。
     */
    fun removeToTrash(absPath: String): DeleteOutcome {
        val key = hmacKey ?: return DeleteOutcome.Failed(0, "登录状态已失效，请重新登录 NAS 账号")
        val path = absPath.trim().trimStart('/')
        if (path.isEmpty()) return DeleteOutcome.Failed(0, "这首歌没有可用的 NAS 文件路径")
        val dir = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')

        // ⓪ 先确认这个账号真的看得到这首歌：看不到就说明它对目录没权限（或文件已不在），
        //    不能发删除请求，否则 NAS 只回一个没人听的失败帧，界面容易误报成功。
        val visible = waitVisible(key, dir, name, attempts = 3)
        when (visible) {
            true -> log("权限预检：目录「$dir」里能看到「$name」")
            false -> {
                log("权限预检：目录能看到，但里面没有这首歌")
                return DeleteOutcome.Failed(4100, "NAS 该目录里已经找不到这个文件（可能已被删除或改名）")
            }
            null -> {
                log("权限预检：列不出目录「$dir」（errno=${lastLsErrno}），判定当前账号没权限")
                return DeleteOutcome.Failed(
                    if (lastLsErrno != 0) lastLsErrno else 4101,
                    "当前 NAS 账号（uid=$uid${if (admin) "，管理员" else ""}）看不到这首歌所在的目录，" +
                        "没有删除权限。它可能属于别的账号（如管理员），请改用有权限的账号登录后再删。"
                )
            }
        }

        val reqid = newReqId()
        val payload = JSONObject().apply {
            put("req", "file.rm")
            put("reqid", reqid)
            put("files", JSONArray().put(path))
            put("moveToTrashbin", true)
            put("details", JSONObject().apply {
                put("name", name)
                put("count", 1)
            })
        }
        if (!sendSigned(key, payload.toString())) return DeleteOutcome.Failed(0, "连接已断开，请重试")
        log("发 → file.rm files=[$path] moveToTrashbin=true reqid=$reqid")

        // ① 等受理：同步 result，或 sysNotify=taskInfo 的任务号
        var taskId: String? = null
        val ackDeadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < ackDeadline) {
            val frame = pollFrame(ackDeadline - System.currentTimeMillis()) ?: break
            when (val v = classifyRmFrame(frame, reqid)) {
                is RmVerdict.Ok -> {
                    log("file.rm 同步返回成功")
                    return DeleteOutcome.Success
                }
                is RmVerdict.Bad -> {
                    log("file.rm 失败：errno=${v.errno} ${v.message}")
                    return DeleteOutcome.Failed(v.errno, v.message)
                }
                is RmVerdict.Accepted -> {
                    taskId = v.taskId
                    log("file.rm 已受理为后台任务 taskId=「$taskId」")
                    break
                }
                is RmVerdict.Ignore -> Unit
            }
        }
        if (taskId.isNullOrEmpty()) {
            log("15 秒内没拿到删除任务号")
            return DeleteOutcome.Failed(0, "NAS 没有确认这次删除请求（15 秒超时），详见日志")
        }

        // ② 等结果 + 核对：任务受理后服务端还会推一条带同一 reqid 的 succ/fail
        //    （没权限时就是 {"errno":4352,"result":"fail"}），同时盯目录里这首歌是否消失。
        val verifyDeadline = System.currentTimeMillis() + 15_000
        var lastNote = "还没核对上"
        while (System.currentTimeMillis() < verifyDeadline) {
            // 先处理可能已经到达的结果帧（它们不会带 taskInfo，容易被漏掉）
            val frame = pollFrame(400)
            if (frame != null) {
                when (val v = classifyRmFrame(frame, reqid)) {
                    is RmVerdict.Ok -> {
                        log("file.rm 任务完成后返回成功")
                        return DeleteOutcome.Success
                    }
                    is RmVerdict.Bad -> {
                        log("file.rm 任务失败：errno=${v.errno} ${v.message}")
                        return DeleteOutcome.Failed(v.errno, v.message)
                    }
                    else -> Unit
                }
            }
            val nowVisible = waitVisible(key, dir, name, attempts = 1)
            when (nowVisible) {
                false -> {
                    log("核对：目录里已经没有「$name」→ 删除成功")
                    return DeleteOutcome.Success
                }
                true -> lastNote = "文件仍在目录里"
                null -> lastNote = "列不出目录（errno=$lastLsErrno）"
            }
        }
        log("核对超时：$lastNote")
        return DeleteOutcome.Failed(
            if (lastLsErrno != 0) lastLsErrno else 0,
            "NAS 已受理删除任务，但 15 秒后这首歌仍在原目录（$lastNote），请稍后刷新确认"
        )
    }

    /** file.rm 帧分类 */
    private sealed class RmVerdict {
        object Ok : RmVerdict()
        data class Bad(val errno: Int, val message: String) : RmVerdict()
        data class Accepted(val taskId: String) : RmVerdict()
        object Ignore : RmVerdict()
    }

    private fun classifyRmFrame(frame: JSONObject, reqid: String): RmVerdict {
        val info = frame.optJSONObject("taskInfo")
        val infoReqid = info?.optString("reqid", "") ?: ""
        val echoReqid = frame.optString("reqid", "")
        val mine = infoReqid == reqid || echoReqid == reqid
        if (!mine && (infoReqid.isNotEmpty() || echoReqid.isNotEmpty())) {
            log("忽略与本次删除无关的帧：${redact(frame.toString())}")
            return RmVerdict.Ignore
        }
        val result = frame.optString("result", "")
        val errno = frame.optInt("errno", 0)
        val msg = frame.optString("msg", "").ifEmpty { frame.optString("errmsg", "") }
        if (result == "fail" || errno != 0) return RmVerdict.Bad(errno, humanError(errno, msg))
        if (result == "succ") return RmVerdict.Ok
        if (mine && info != null) {
            val id = info.optString("taskId", "")
            if (id.isNotEmpty()) return RmVerdict.Accepted(id)
        }
        log("暂不认识的帧：${redact(frame.toString())}")
        return RmVerdict.Ignore
    }

    /**
     * 这个账号能不能在 [dir] 里看到 [name]。
     * true=看得到；false=目录列出来了但没这个文件；null=列不出目录（多半没权限，或网络问题）。
     * 结果同时把 file.ls 的 errno 记到 [lastLsErrno] 里。
     */
    private fun waitVisible(key: ByteArray, dir: String, name: String, attempts: Int): Boolean? {
        repeat(attempts) {
            val ls = listDir(key, dir)
            if (ls != null) return deepContainsString(ls, name)
            runCatching { Thread.sleep(300) }
        }
        return null
    }

    /** 最近一次 file.ls 的 errno（0 表示没有错误码） */
    private var lastLsErrno: Int = 0

    /** 列一个目录（file.ls 是同步接口）；拿不到可用结果返回 null */
    private fun listDir(key: ByteArray, dir: String, timeoutMs: Long = 4_000): JSONObject? {
        val reqid = newReqId()
        val payload = JSONObject().apply {
            put("req", "file.ls")
            put("reqid", reqid)
            if (dir.isNotEmpty()) put("path", dir)
        }
        if (!sendSigned(key, payload.toString())) return null
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val resp = pollFrame(deadline - System.currentTimeMillis()) ?: return null
            if (resp.optString("sysNotify").isNotEmpty()) continue
            val echo = resp.optString("reqid", "")
            if (echo.isNotEmpty() && echo != reqid) continue
            val result = resp.optString("result", "")
            val errno = resp.optInt("errno", 0)
            // 注意：file.ls 成功时**不带 result 字段**，直接回 {"files":[...],"uver":...,"reqid":...}
            if (result == "fail" || errno != 0) {
                lastLsErrno = errno
                log("file.ls 失败：result=$result errno=$errno")
                return null
            }
            if (!resp.has("files")) {
                log("file.ls 返回里没有 files 字段：${redact(resp.toString())}")
                return null
            }
            lastLsErrno = 0
            return resp
        }
        return null
    }

    /** 递归找 JSON 里有没有这个字符串值（用来判断文件名还在不在目录列表里） */
    private fun deepContainsString(node: Any?, target: String): Boolean {
        if (target.isEmpty()) return true
        return when (node) {
            is JSONObject -> node.keys().asSequence().any { k ->
                val v = node.opt(k)
                if (v is String) v == target else deepContainsString(v, target)
            }
            is JSONArray -> (0 until node.length()).any { i -> deepContainsString(node.opt(i), target) }
            is String -> node == target
            else -> false
        }
    }

    /** 取一条帧（跳过心跳 pong） */
    private fun pollFrame(timeoutMs: Long): JSONObject? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val remain = deadline - System.currentTimeMillis()
            if (remain <= 0) return null
            val msg = inbox.poll(remain, TimeUnit.MILLISECONDS) ?: return null
            if (msg.isBlank()) continue
            val obj = runCatching { JSONObject(msg) }.getOrNull() ?: continue
            if (obj.optString("res") == "pong") continue
            return obj
        }
    }

    override fun close() {
        closedByUs = true
        runCatching { ws?.close(1000, null) }
        runCatching { http.dispatcher.executorService.shutdown() }
        ws = null
    }

    // ---------------------------------------------------------------- 内部实现

    private fun log(msg: String) {
        logger?.invoke(msg)
    }

    /** 日志里抹掉 token/secret/accessToken/pub 这种敏感串，只留形状 */
    private fun redact(body: String): String = runCatching {
        var s = body
        for (k in listOf("token", "secret", "accessToken", "pub")) {
            s = Regex("\"$k\"\\s*:\\s*\"[^\"]*\"").replace(s) { "\"$k\":\"***\"" }
        }
        if (s.length > 600) s.take(600) + "…(截断)" else s
    }.getOrDefault(body.take(200))

    private fun parseLoginResponse(resp: JSONObject): LoginOutcome {
        val result = resp.optString("result", "")
        val token = resp.optString("token", "")
        val secret = resp.optString("secret", "")
        log(
            "登录响应解析：result=$result errno=${resp.optInt("errno", 0)} " +
                "token=${if (token.isEmpty()) "无" else "${token.length}字符"} " +
                "secret=${if (secret.isEmpty()) "无" else "${secret.length}字符"} " +
                "2fa绑定=${resp.optBoolean("isBindTwofaSecret", false)} " +
                "强制2fa=${resp.optBoolean("isTwofaEnforced", false)} " +
                "信任设备=${resp.optBoolean("isTrustedDevice", true)}"
        )
        if (result == "succ" && token.isNotEmpty() && secret.isNotEmpty()) {
            val raw = decryptSecret(secret) ?: run {
                log("secret 解密失败（AES key/iv 对不上）")
                return LoginOutcome.Rejected(0, "无法解密 NAS 返回的签名密钥")
            }
            hmacKey = raw
            uid = resp.optInt("uid", 0)
            admin = resp.optBoolean("admin", false)
            log("登录成功：uid=$uid admin=$admin HMAC key ${raw.size}B")
            return LoginOutcome.Success
        }
        // 账号已绑定两步验证，且当前设备未被信任
        if (result == "succ" && resp.optBoolean("isBindTwofaSecret", false) &&
            !resp.optBoolean("isTrustedDevice", true) && token.isEmpty() && secret.isEmpty()
        ) {
            val at = resp.optString("accessToken", "")
            if (at.isNotEmpty()) return LoginOutcome.TwoFactor(at)
        }
        // 管理员强制两步验证但账号还没绑定：只能去网页端绑定后再来
        if (result == "succ" && resp.optBoolean("isTwofaEnforced", false) &&
            !resp.optBoolean("isBindTwofaSecret", true) && token.isEmpty() && secret.isEmpty()
        ) {
            return LoginOutcome.SetupRequired("该账号被要求开启两步验证，请先在飞牛网页端绑定验证器")
        }
        if (result == "fail") {
            val errno = resp.optInt("errno", 0)
            val msg = resp.optString("msg", "").ifEmpty { resp.optString("errmsg", "") }
            return LoginOutcome.Rejected(errno, humanError(errno, msg))
        }
        return LoginOutcome.Rejected(0, "NAS 返回了无法识别的登录响应")
    }

    /** 随机 AES key + iv 加密 payload；key/iv 留给解密本次响应里的 secret。 */
    private fun encryptPayload(pubPem: String, payload: JSONObject): JSONObject {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val ivBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        aesKey = key
        iv = ivBytes
        val aes = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivBytes))
        }
        val enc = aes.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
            init(Cipher.ENCRYPT_MODE, parseRsaPublicKey(pubPem))
        }.doFinal(key)
        return JSONObject()
            .put("req", "encrypted")
            .put("iv", b64(enc = ivBytes))
            .put("rsa", b64(enc = rsa))
            .put("aes", b64(enc = enc))
    }

    /** secret 用登录时那把 AES key/iv 解密，返回裸字节（就是 HMAC 的 key）。 */
    private fun decryptSecret(secretB64: String): ByteArray? = try {
        decryptSecretBlocking(secretB64)
    } catch (t: Throwable) {
        null
    }

    private fun decryptSecretBlocking(secretB64: String): ByteArray? {
        val key = aesKey ?: return null
        val ivBytes = iv ?: return null
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivBytes))
        }
        return cipher.doFinal(b64dec(secretB64))
    }

    private fun sendSigned(key: ByteArray, json: String): Boolean {
        val sign = try {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
            b64(enc = mac.doFinal(json.toByteArray(Charsets.UTF_8)))
        } catch (t: Throwable) {
            return false
        }
        return sendRaw(sign + json)
    }

    private fun sendRaw(text: String): Boolean = try {
        ws?.send(text) ?: false
    } catch (t: Throwable) {
        false
    }

    /** 等一条响应；[reqid] 不为空时只认这个 reqid（忽略心跳 pong 和迟到的旧响应）。 */
    private fun await(reqid: String?, timeoutMs: Long): JSONObject? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val remain = deadline - System.currentTimeMillis()
            if (remain <= 0) return null
            val msg = inbox.poll(remain, TimeUnit.MILLISECONDS) ?: return null
            if (msg.isBlank()) continue
            val obj = runCatching { JSONObject(msg) }.getOrNull() ?: continue
            if (obj.optString("res") == "pong") continue
            if (reqid != null && obj.has("reqid") && obj.optString("reqid") != reqid) continue
            return obj
        }
    }

    private fun parseRsaPublicKey(pem: String): java.security.PublicKey {
        val body = pem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace("\\n", "")
            .replace("\n", "")
            .replace("\r", "")
            .trim()
        val der = b64dec(body)
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
    }

    companion object {
        /** 一次删除会话用的设备标识（服务端只用来区分"受信设备"，每次新建即可） */
        private val deviceId: String = UUID.randomUUID().toString().replace("-", "").take(16)

        fun open(wsUrl: String, logger: ((String) -> Unit)? = null): FnOsClient =
            FnOsClient(wsUrl, logger)

        private fun newReqId(): String =
            System.currentTimeMillis().toString() + UUID.randomUUID().toString().replace("-", "").take(8)

        private fun b64(enc: ByteArray): String = Base64.encodeToString(enc, Base64.NO_WRAP)
        private fun b64dec(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

        /** errno → 人话。码值来自社区整理的 fnOS 错误表，未知码把原文带出来。 */
        private fun humanError(errno: Int, raw: String): String = when (errno) {
            8192 -> "账号或密码错误"
            4208 -> "登录状态已失效，请重新登录 NAS 账号"
            4352, 4353 -> "权限不足：该 NAS 账号对这首歌曲所在目录没有写权限"
            4100 -> "文件不存在（可能已经在别处被删掉或移动）"
            4101 -> "看不到这个文件/目录（没有访问权限，或路径不存在）"
            4121 -> "文件系统是只读的，无法删除"
            65534 -> "请求签名校验失败（NAS 与 App 的密钥不同步，重试一次通常可恢复）"
            else -> if (raw.isNotEmpty()) "NAS 返回错误 $errno：$raw" else "NAS 返回错误 $errno"
        }
    }
}
