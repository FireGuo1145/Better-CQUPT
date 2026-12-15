package cn.edu.cqupt.better.data

import cn.edu.cqupt.better.BuildConfig
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class ApiError(val status: Int, message: String) : IOException(message)

internal fun Throwable.userMessage(): String = when (this) {
    is CancellationException -> throw this
    is ApiError -> message.orEmpty()
    is SocketTimeoutException -> "请求超时，请稍后重试"
    is IOException -> "连接失败，请检查网络后重试"
    is JSONException -> "服务返回的数据不完整，请稍后重试"
    is IllegalArgumentException -> "输入或返回数据格式不正确"
    else -> "操作失败，请稍后重试"
}

internal fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key).trim()
internal fun JSONObject.objects(key: String) = optJSONArray(key)?.objects().orEmpty()
internal fun JSONArray.objects() = (0 until length()).mapNotNull(::optJSONObject)
internal fun jsonOf(vararg pairs: Pair<String, Any>) = JSONObject(mapOf(*pairs))
internal fun String.characters() = codePointCount(0, length)

/** Routes are fixed in production. An emulator build can point all three to an isolated server. */
internal class CampusApi(testServer: String = BuildConfig.TEST_SERVER) {
    private val cloud = (testServer.ifEmpty { "https://bettercqupt.flweb.cn" } + "/api/").toHttpUrl()
    private val courses = (testServer.ifEmpty { "https://cqupt.ishub.top" } + "/api/curriculum/").toHttpUrl()
    private val schoolLogin = (testServer.ifEmpty { "https://sport.cqupt.edu.cn" } + "/new_wxapp/wxUnifyId/login").toHttpUrl()
    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    // Reuse the pool, but never replay a mutation or a one-time ticket exchange.
    private val writes = client.newBuilder().retryOnConnectionFailure(false).build()

    val origin get() = cloud.toString()
    val loginUrl get() = cloud.newBuilder().addPathSegments("auth/oidc/login")
        .addQueryParameter("redirect_uri", "bettercqupt://auth/callback").build().toString()

    suspend fun cloud(
        path: String,
        token: String,
        body: JSONObject? = null,
        method: String = if (body == null) "GET" else "POST",
        query: Map<String, String> = emptyMap(),
    ): JSONObject {
        val url = cloud.newBuilder().addPathSegments(path).apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(url)
        if (token.isNotEmpty()) request.header("Authorization", "Bearer $token")
        val payload = body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())
        return execute(request.method(method, payload))
    }

    suspend fun directCurriculum(identity: SchoolIdentity): JSONObject = execute(
        Request.Builder().url(courses.newBuilder().addPathSegment(identity.studentNo)
            .addPathSegment("curriculum.json").build()),
    )

    suspend fun verifySchoolIdentity(identity: SchoolIdentity) {
        val url = schoolLogin.newBuilder()
            .addQueryParameter("unifyId", identity.unifyId)
            .addQueryParameter("studentNo", identity.studentNo)
            .build()
        val reply = execute(Request.Builder().url(url))
        val message = reply.text("msg")
        if (message != "请求成功") throw ApiError(0, message.ifEmpty { "校方请求未成功" })
        val data = reply.optJSONObject("data")
        val result = data?.text("msg")
        if (reply.text("code") != "10200" || result != "登录成功" || data.text("token").isBlank()) {
            throw ApiError(0, result?.takeIf { it.isNotBlank() && it != "登录成功" } ?: "校方登录失败，请检查认证码和学号")
        }
    }

    private suspend fun execute(builder: Request.Builder): JSONObject = suspendCancellableCoroutine { next ->
        val request = builder.header("Accept", "application/json").build()
        val transport = if (request.method == "GET") client else writes
        val call = transport.newCall(request)
        next.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = next.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        val content = it.body?.string().orEmpty()
                        if (!it.isSuccessful) {
                            val summary = runCatching { JSONObject(content).text("error") }.getOrNull().orEmpty()
                            throw ApiError(it.code, summary.ifBlank { "服务请求失败（HTTP ${it.code}）" })
                        }
                        if (it.code == 204) JSONObject() else JSONObject(content)
                    }
                    next.resume(result)
                } catch (e: Exception) {
                    next.resumeWithException(e)
                }
            }
        })
    }
}
