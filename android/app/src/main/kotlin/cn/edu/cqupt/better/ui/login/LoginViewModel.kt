package cn.edu.cqupt.better.ui.login

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import cn.edu.cqupt.better.data.Account
import cn.edu.cqupt.better.data.ApiError
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.data.SchoolIdentity
import cn.edu.cqupt.better.data.SessionStore
import cn.edu.cqupt.better.data.authenticate
import cn.edu.cqupt.better.data.exchange
import cn.edu.cqupt.better.data.jsonOf
import cn.edu.cqupt.better.data.me
import cn.edu.cqupt.better.data.rename
import cn.edu.cqupt.better.data.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class LoginViewModel(
    val api: CampusApi,
    private val storage: SessionStore,
    private val onSignOut: () -> Unit,
) : ViewModel() {
    val sessionOwner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    var account by mutableStateOf<Account?>(null)
        private set
    var remembered by mutableStateOf(false)
        private set
    var restoring by mutableStateOf(true)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun start(ticket: String?, authError: String?) {
        if (!restoring || busy) return
        perform {
            try {
                var expiredTicket = false
                if (!ticket.isNullOrBlank() || !authError.isNullOrBlank()) {
                    try {
                        exchange(ticket, authError)
                        return@perform
                    } catch (e: Exception) {
                        expiredTicket = e is ApiError && e.status == 401
                        error = e.userMessage()
                    }
                }
                val saved = storage.load()
                if (saved == null) onSignOut()
                else {
                    // The one-time ticket is independent of the saved session.
                    if (expiredTicket) error = "本次授权未完成，已沿用原账号"
                    account = saved
                    remembered = true
                    restoring = false
                    if (saved.cloud) refreshAccount(saved)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = "无法读取本机登录信息，请重新登录"
                onSignOut()
            } finally {
                restoring = false
            }
        }
    }

    fun callback(ticket: String?, authError: String?) {
        if (account != null || busy) return
        perform { exchange(ticket, authError) }
    }

    private suspend fun exchange(ticket: String?, authError: String?) {
        if (!authError.isNullOrBlank() || ticket.isNullOrBlank()) {
            throw ApiError(0, "风梨通行证授权失败，请重新登录")
        }
        enter(api.exchange(ticket), true)
    }

    fun login(unifyId: String, studentNo: String, remember: Boolean) {
        if (unifyId.length != 7 || studentNo.length != 10 || !(unifyId + studentNo).all { it in '0'..'9' }) {
            error = "请填写 7 位统一认证码和 10 位学号"
            return
        }
        perform {
            val next = api.authenticate(SchoolIdentity(unifyId, studentNo), account)
            enter(next, remember || next.cloud)
        }
    }

    fun changeRemember(value: Boolean) = perform {
        val current = account ?: return@perform
        if (!current.cloud) enter(current, value)
    }

    fun changeUsername(name: String, onSaved: () -> Unit) = perform {
        val current = account ?: return@perform
        enter(api.rename(current, name.trim()), true)
        onSaved()
    }

    fun refresh() = perform {
        account?.takeIf { it.cloud }?.let { refreshAccount(it) }
    }

    private suspend fun refreshAccount(saved: Account) {
        try {
            enter(api.me(saved), true)
        } catch (e: ApiError) {
            if (e.status == 401 || e.status == 403) {
                error = e.message ?: "登录已过期，请重新登录"
                leave()
            } else error = e.userMessage()
        } catch (e: Exception) {
            error = e.userMessage()
        }
    }

    private suspend fun enter(next: Account, persist: Boolean) {
        if (next.identity != account?.identity || next.userId != account?.userId) resetSession()
        account = next
        try {
            storage.save(if (persist) next else null)
            remembered = persist
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = "无法更新本机登录信息，重启后可能需要重新登录"
        }
    }

    fun logout() = perform {
        val token = account?.token.orEmpty()
        leave()
        if (token.isNotEmpty()) viewModelScope.launch {
            runCatching { api.cloud("auth/logout", token, jsonOf()) }
        }
    }

    private suspend fun leave() {
        resetSession()
        account = null
        remembered = false
        try { storage.save(null) }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            error = "本机登录信息清除失败，请在系统设置中清除应用数据"
        }
    }

    private fun resetSession() {
        sessionOwner.viewModelStore.clear()
        onSignOut()
    }

    fun message(text: String?) {
        error = text
    }

    private fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try { action() }
            catch (e: Exception) { error = e.userMessage() }
            finally { busy = false }
        }
    }

    override fun onCleared() {
        sessionOwner.viewModelStore.clear()
    }
}
