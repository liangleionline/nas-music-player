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
class FnOsClient private constructor(private val wsUrl: String) : AutoCloseable {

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

    /** 打开连接并拿到 RSA 公钥。返回 null 表示成功，否则是给用户看的原因。 */
    fun connect(): String? {
        if (wsUrl.isEmpty()) return "没有可用的 NAS 地址"
        val req = Request.Builder().url(wsUrl).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                openLatch.countDown()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                inbox.offer(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // 连不上多数是端口没开放/不在同一网段/反向代理只透了 /music
                openError = t.message?.take(120) ?: t.javaClass.simpleName
                openLatch.countDown()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {}
        })
        if (!openLatch.await(8, TimeUnit.SECONDS)) return "连接飞牛系统超时（8 秒）"
        openError?.let { return it }
        // 第一条必须是取公钥（不加密、不签名）
        val reqid = newReqId()
        if (!sendRaw(JSONObject().put("reqid", reqid).put("req", "util.crypto.getRSAPub").toString())) {
            return "连接已断开，无法发送请求"
        }
        val resp = await(reqid, 8_000) ?: return "飞牛系统没有响应（取公钥超时）"
        val pub = resp.optString("pub", "")
        if (pub.isEmpty()) return "飞牛系统未返回加密公钥，可能版本不兼容"
        pubPem = pub
        si = resp.optString("si", "")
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
        if (!sendRaw(frame.toString())) return LoginOutcome.Unreachable("连接已断开")
        val resp = await(null, 15_000) ?: return LoginOutcome.Unreachable("验证码校验超时")
        return parseLoginResponse(resp)
    }

    /**
     * 删除一个文件（[absPath] 必须是 NAS 上的绝对路径，形如 /vol1/1000/Resources/Media/Music/x.mp3）。
     * 一律进回收站（moveToTrashbin=true）：用户点错还能救回来。
     */
    fun removeToTrash(absPath: String): DeleteOutcome {
        val key = hmacKey ?: return DeleteOutcome.Failed(0, "登录状态已失效，请重新登录 NAS 账号")
        val path = absPath.trim().trimStart('/')
        if (path.isEmpty()) return DeleteOutcome.Failed(0, "这首歌没有可用的 NAS 文件路径")
        val reqid = newReqId()
        val payload = JSONObject().apply {
            put("req", "file.rm")
            put("reqid", reqid)
            put("files", JSONArray().put(path))
            put("moveToTrashbin", true)
            put("details", JSONObject().apply {
                put("name", path.substringAfterLast('/'))
                put("count", 1)
            })
        }
        if (!sendSigned(key, payload.toString())) return DeleteOutcome.Failed(0, "连接已断开，请重试")
        val resp = await(null, 20_000) ?: return DeleteOutcome.Failed(0, "删除请求超时（NAS 没有响应）")
        val result = resp.optString("result", "")
        val errno = resp.optInt("errno", 0)
        val msg = resp.optString("msg", "").ifEmpty { resp.optString("errmsg", "") }
        return if (result == "succ") DeleteOutcome.Success
        else DeleteOutcome.Failed(errno, humanError(errno, msg))
    }

    override fun close() {
        runCatching { ws?.close(1000, null) }
        runCatching { http.dispatcher.executorService.shutdown() }
        ws = null
    }

    // ---------------------------------------------------------------- 内部实现

    private fun parseLoginResponse(resp: JSONObject): LoginOutcome {
        val result = resp.optString("result", "")
        val token = resp.optString("token", "")
        val secret = resp.optString("secret", "")
        if (result == "succ" && token.isNotEmpty() && secret.isNotEmpty()) {
            val raw = decryptSecret(secret) ?: return LoginOutcome.Rejected(0, "无法解密 NAS 返回的签名密钥")
            hmacKey = raw
            uid = resp.optInt("uid", 0)
            admin = resp.optBoolean("admin", false)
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

        fun open(wsUrl: String): FnOsClient = FnOsClient(wsUrl)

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
            4121 -> "文件系统是只读的，无法删除"
            65534 -> "请求签名校验失败（NAS 与 App 的密钥不同步，重试一次通常可恢复）"
            else -> if (raw.isNotEmpty()) "NAS 返回错误 $errno：$raw" else "NAS 返回错误 $errno"
        }
    }
}
