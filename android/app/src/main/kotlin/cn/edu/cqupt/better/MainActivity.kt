package cn.edu.cqupt.better

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import ui.feice.mochi.utils.mochiEnableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cn.edu.cqupt.better.data.AndroidSessionStore
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.ui.CampusScreen
import cn.edu.cqupt.better.ui.login.LoginScreen
import cn.edu.cqupt.better.ui.login.LoginViewModel
import cn.edu.cqupt.better.ui.theme.BetterCquptTheme

class MainActivity : ComponentActivity() {
    private val login by viewModels<LoginViewModel> {
        val app = applicationContext
        viewModelFactory {
            initializer {
                val api = CampusApi()
                LoginViewModel(api, AndroidSessionStore(app, api.origin)) {
                    app.setClassReminders(null)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        mochiEnableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) consumeIntent(intent, initial = true)
        else login.start(null, null)
        setContent {
            BetterCquptTheme {
                val account = login.account
                if (account?.identity == null || login.restoring) LoginScreen(login)
                else key(account.userId, account.identity) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides login.sessionOwner) {
                        CampusScreen(login, account)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeIntent(intent, initial = false)
    }

    private fun consumeIntent(incoming: Intent, initial: Boolean) {
        val url = incoming.data?.takeIf {
            incoming.action == Intent.ACTION_VIEW && it.scheme == "bettercqupt" &&
                it.encodedAuthority == "auth" && it.encodedPath == "/callback"
        }
        val ticket = url?.getQueryParameter("ticket")
        val error = url?.getQueryParameter("auth_error")
        // Never replay a consumed one-time ticket on rotation.
        if (url != null) setIntent(Intent(this, MainActivity::class.java))
        if (initial) login.start(ticket, error) else if (url != null) login.callback(ticket, error)
    }

    override fun onResume() {
        super.onResume()
        if (login.account?.identity != null) updateReminders()
    }
}
