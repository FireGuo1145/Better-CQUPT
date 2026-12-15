package cn.edu.cqupt.better

import cn.edu.cqupt.better.data.Account
import cn.edu.cqupt.better.data.ApiError
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.data.SchoolIdentity
import cn.edu.cqupt.better.data.SessionCipher
import cn.edu.cqupt.better.data.SessionStore
import cn.edu.cqupt.better.data.authenticate
import cn.edu.cqupt.better.data.jsonOf
import cn.edu.cqupt.better.ui.login.LoginViewModel
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionTest {
    private val server = MockWebServer()
    private val identity = SchoolIdentity("0000123", "0012345678")
    private val cloud = Account(identity, "acct-1", "同学", token = "cloud-token")
    private var stored: Account? = null
    private var failDelete = false
    private var cleared = 0
    private lateinit var api: CampusApi
    private lateinit var login: LoginViewModel

    @Before fun setup() {
        server.start()
        Dispatchers.setMain(Dispatchers.Unconfined)
        api = CampusApi(server.url("/").toString().trimEnd('/'))
        login = LoginViewModel(api, object : SessionStore {
            override suspend fun load() = stored
            override suspend fun save(account: Account?) {
                if (account == null && failDelete) throw IOException("disk unavailable")
                stored = account
            }
        }) { cleared++ }
    }

    @After fun teardown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun respond(body: String = "{}", status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    }

    private fun request() = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))

    private suspend fun settle() = withTimeout(5_000) { while (login.busy) delay(5) }

    @Test fun encryptedSessionBindsToServerAndAuthenticatesData() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val bytes = SessionCipher.encrypt(cloud, key, api.origin)
        assertEquals(cloud, SessionCipher.decrypt(bytes, key, api.origin))
        assertFalse(String(bytes).contains(cloud.token))
        assertNotEquals(bytes.toList(), SessionCipher.encrypt(cloud, key, api.origin).toList())
        assertThrows(AEADBadTagException::class.java) { SessionCipher.decrypt(bytes, key, "other") }
        bytes[bytes.lastIndex] = (bytes.last() + 1).toByte()
        assertThrows(AEADBadTagException::class.java) { SessionCipher.decrypt(bytes, key, api.origin) }
    }

    @Test fun directLoginRequiresTokenAndDiscardsIt() = runBlocking {
        respond("""{"msg":"请求成功","code":10200,"data":{"msg":"登录成功"}}""")
        assertTrue(runCatching { api.authenticate(identity, null) }.exceptionOrNull() is ApiError)
        respond("""{"msg":"请求成功","code":10200,"data":{"msg":"登录成功","token":"discard-me"}}""")
        val direct = api.authenticate(identity, null)
        assertEquals(Account(identity), direct)
        assertFalse(direct.toJson().toString().contains("discard-me"))
        val saved = direct.toJson()
        assertEquals(direct, Account.fromJson(saved))
        val restored = Account.fromJson(saved.put("schoolToken", "old"))
        assertEquals(direct, restored)
        assertFalse(restored.toJson().has("schoolToken"))
    }

    @Test fun schoolVerificationPrecedesBindingAndPreservesLeadingZeros() = runBlocking {
        val unbound = cloud.copy(identity = null)
        respond("""{"msg":"请求成功","code":10200,"data":{"msg":"认证失败","token":"invalid"}}""")
        assertTrue(runCatching { api.authenticate(identity, unbound) }.exceptionOrNull() is ApiError)
        assertEquals(1, server.requestCount)
        request()
        respond("""{"msg":"请求成功","code":10200,"data":{"msg":"登录成功","token":"school-token"}}""")
        respond(jsonOf("user" to cloud.toJson()).toString())
        assertEquals(cloud, api.authenticate(identity, unbound))
        val verify = request()
        assertEquals("/new_wxapp/wxUnifyId/login?unifyId=0000123&studentNo=0012345678", verify.path)
        assertNull(verify.getHeader("Authorization"))
        val bind = request()
        assertEquals("/api/user/bind", bind.path)
        assertNull(bind.getHeader("token"))
        assertEquals("Bearer cloud-token", bind.getHeader("Authorization"))
        assertEquals("0012345678", JSONObject(bind.body.readUtf8()).getString("studentNo"))
    }

    @Test fun coldCallbackIsRedeemedOnceAndDoesNotOverwriteWithStoredAccount() = runBlocking {
        stored = Account(identity)
        respond(jsonOf("user" to cloud.toJson(), "token" to cloud.token).toString())
        login.start("opaque", null)
        login.start("opaque", null)
        settle()
        login.callback("opaque", null)
        login.start(null, null)
        assertEquals(1, server.requestCount)
        assertEquals("/api/auth/exchange", request().path)
        assertEquals(cloud, login.account)
        assertEquals(login.account, stored)
        assertFalse(login.restoring)
    }

    @Test fun expiredTicketDoesNotMarkTheRestoredSessionAsExpired() = runBlocking {
        stored = cloud
        respond("""{"error":"登录凭据已过期，请重新登录"}""", 401)
        respond(jsonOf("user" to cloud.toJson()).toString())
        login.start("expired", null)
        settle()
        assertEquals(cloud, login.account)
        assertEquals("本次授权未完成，已沿用原账号", login.error)
    }

    @Test fun expiredSessionOverridesTheFailedCallbackFallback() = runBlocking {
        stored = cloud
        respond("""{"error":"登录凭据已过期"}""", 401)
        respond("""{"error":"原账号登录已失效"}""", 401)
        login.start("expired", null)
        settle()
        assertNull(login.account)
        assertNull(stored)
        assertEquals("原账号登录已失效", login.error)
    }

    @Test fun expiredTicketRestoresPreviousSessionAndTransientErrorsKeepIt() = runBlocking {
        stored = cloud
        respond("""{"error":"凭据已过期"}""", 401)
        respond(status = 503)
        login.start("expired", null)
        settle()
        assertEquals("/api/auth/exchange", request().path)
        assertEquals("/api/user/me", request().path)
        assertEquals(cloud, login.account)
        assertEquals(cloud, stored)
        assertTrue(login.remembered)
        assertTrue(login.error.orEmpty().contains("503"))
        assertEquals(0, cleared)
    }

    @Test fun forbiddenRefreshClearsTheSession() = runBlocking {
        stored = cloud
        respond(jsonOf("user" to cloud.toJson()).toString())
        login.start(null, null)
        settle()
        request()
        respond(status = 403)
        login.refresh()
        settle()
        assertEquals("/api/user/me", request().path)
        assertEquals(1, cleared)
        assertNull(login.account)
        assertNull(stored)
    }

    @Test fun localClearFailureStillRevokesServerSession() = runBlocking {
        stored = cloud
        respond(jsonOf("user" to cloud.toJson()).toString())
        login.start(null, null)
        settle()
        request()
        failDelete = true
        respond()
        login.logout()
        settle()
        val logout = request()
        assertEquals("/api/auth/logout", logout.path)
        assertEquals("POST", logout.method)
        assertEquals("Bearer cloud-token", logout.getHeader("Authorization"))
        assertNull(login.account)
        assertEquals(1, cleared)
        assertTrue(login.error.orEmpty().contains("清除失败"))
    }
}
