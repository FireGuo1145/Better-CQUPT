package cn.edu.cqupt.better.ui

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import cn.edu.cqupt.better.data.Account
import cn.edu.cqupt.better.ui.curriculum.CurriculumModel
import cn.edu.cqupt.better.ui.curriculum.CurriculumPage
import cn.edu.cqupt.better.ui.login.LoginViewModel
import cn.edu.cqupt.better.ui.messages.FriendMenu
import cn.edu.cqupt.better.ui.messages.MailPage
import cn.edu.cqupt.better.ui.messages.MessageModel
import cn.edu.cqupt.better.ui.messages.MessageObserver
import cn.edu.cqupt.better.ui.messages.MessageSubpage
import cn.edu.cqupt.better.ui.messages.messagesPage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.Scaffold

private enum class CampusRoute(val depth: Int) {
    Main(0),
    About(1),
    Requests(1),
    Chat(1),
    GroupInfo(2),
    Members(3),
}

@Composable
internal fun CampusScreen(login: LoginViewModel, account: Account) {
    val context = LocalContext.current.applicationContext as Application
    val schedule = viewModel { CurriculumModel(context, login.api, account) }
    val inbox = viewModel { MessageModel(context, login.api, account) }
    val tabs = Tab.entries
    val pager = rememberPagerState { tabs.size }
    val scope = rememberCoroutineScope()
    val lists = tabs.associateWith { rememberLazyListState() }
    val behaviors = tabs.associateWith { MiuixScrollBehavior() }
    val dragging by pager.interactionSource.collectIsDraggedAsState()
    val page = (if (dragging) pager.currentPage else pager.targetPage).coerceIn(tabs.indices)
    val tab = tabs[page]
    val navigate: (Int) -> Unit = { index ->
        if (index != page) scope.launch(start = CoroutineStart.UNDISPATCHED) { pager.animateScrollToPage(index, animationSpec = tween(260)) }
    }
    val focus = LocalFocusManager.current
    LaunchedEffect(pager, pager.settledPage) {
        focus.clearFocus()
    }

    var startedOnce by remember { mutableStateOf(false) }
    LifecycleStartEffect(schedule, account.cloud) {
        if (startedOnce && account.cloud) schedule.refresh(force = false)
        startedOnce = true
        onStopOrDispose { }
    }

    val busy = when (tab) {
        Tab.Curriculum -> schedule.busy
        Tab.Messages -> inbox.loading
        Tab.Me -> login.busy
    }

    val savedPages = rememberSaveableStateHolder()
    var showAbout by rememberSaveable { mutableStateOf(false) }
    val route = when {
        showAbout -> CampusRoute.About
        inbox.page == MailPage.Requests -> CampusRoute.Requests
        inbox.page == MailPage.Chat -> CampusRoute.Chat
        inbox.page == MailPage.GroupInfo -> CampusRoute.GroupInfo
        inbox.page == MailPage.Members -> CampusRoute.Members
        else -> CampusRoute.Main
    }
    BackHandler(enabled = route == CampusRoute.Main && pager.settledPage > 0) { navigate(0) }
    MessageObserver(inbox, route == CampusRoute.Main && tab == Tab.Messages)

    AnimatedContent(
        targetState = route,
        transitionSpec = { pageTransition(CampusRoute::depth) },
        label = "campus",
    ) { current ->
        when (current) {
            CampusRoute.About -> AboutPage(onBack = { showAbout = false }, active = route == CampusRoute.About)
            CampusRoute.Requests -> MessageSubpage(inbox, MailPage.Requests, active = route == CampusRoute.Requests)
            CampusRoute.Chat -> MessageSubpage(inbox, MailPage.Chat, active = route == CampusRoute.Chat)
            CampusRoute.GroupInfo -> MessageSubpage(inbox, MailPage.GroupInfo, active = route == CampusRoute.GroupInfo)
            CampusRoute.Members -> MessageSubpage(inbox, MailPage.Members, active = route == CampusRoute.Members)
            CampusRoute.Main -> Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                    TopAppBar(
                        title = tab.label, scrollBehavior = behaviors.getValue(tab),
                        actions = {
                            if (tab == Tab.Messages && account.cloud) FriendMenu(inbox)
                            if (tab == Tab.Curriculum || account.cloud) {
                                Crossfade(busy, animationSpec = tween(140), label = "refresh") { running ->
                                    if (running) Box(Modifier.padding(10.dp).size(24.dp)) { CircularProgressIndicator(size = 22.dp) }
                                    else IconAction(CampusIcons.Refresh, "刷新") {
                                        when (tab) {
                                            Tab.Curriculum -> schedule.refresh()
                                            Tab.Messages -> inbox.refresh()
                                            Tab.Me -> login.refresh()
                                        }
                                    }
                                }
                            }
                        },
                    )
                },
                bottomBar = { CampusNavigation(page, navigate) },
            ) { padding ->
                HorizontalPager(
                    pager, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                    beyondViewportPageCount = 1,
                ) { index ->
                    val target = tabs[index]
                    val active = route == CampusRoute.Main && pager.settledPage == index
                    val side = if (target == Tab.Curriculum) 10.dp else 16.dp
                    LazyColumn(
                        state = lists.getValue(target), modifier = Modifier.fillMaxSize().nestedScroll(behaviors.getValue(target).nestedScrollConnection),
                        contentPadding = PaddingValues(start = side, end = side, top = 12.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        login.error?.let { item { Notice(it) } }
                        when (target) {
                            Tab.Curriculum -> item(key = "curriculum") {
                                savedPages.SaveableStateProvider("curriculum") {
                                    CurriculumPage(schedule, login.api, account.token, active, inbox::open)
                                }
                            }
                            Tab.Messages -> messagesPage(inbox, login::logout)
                            Tab.Me -> accountPage(account, login, schedule) { showAbout = true }
                        }
                    }
                }
            }
        }
    }
}
