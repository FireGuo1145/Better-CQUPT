package cn.edu.cqupt.better.ui

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import cn.edu.cqupt.better.data.Account
import cn.edu.cqupt.better.ui.curriculum.CurriculumModel
import cn.edu.cqupt.better.ui.curriculum.CurriculumPage
import cn.edu.cqupt.better.ui.login.LoginViewModel
import cn.edu.cqupt.better.ui.messages.MailPage
import cn.edu.cqupt.better.ui.messages.MessageModel
import cn.edu.cqupt.better.ui.messages.MessageObserver
import cn.edu.cqupt.better.ui.messages.MessageSubpage
import cn.edu.cqupt.better.ui.messages.MessagesTopBarActions
import cn.edu.cqupt.better.ui.messages.messagesPage
import ui.feice.mochi.basic.MochiTabBarDefaults
import ui.feice.mochi.navigation.MochiCompactTitleScaffold
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.navigation.MochiNavDisplay
import ui.feice.mochi.navigation.MochiTabScaffold
import ui.feice.mochi.navigation.MochiTabScaffoldState
import ui.feice.mochi.navigation.rememberMochiTabScaffoldState
import ui.feice.mochi.utils.MochiHapticProfile

private enum class CampusRoute {
    Main,
    About,
    Licenses,
    Requests,
    Chat,
    GroupInfo,
    Members,
}

@Composable
internal fun CampusScreen(login: LoginViewModel, account: Account) {
    val context = LocalContext.current.applicationContext as Application
    val view = LocalView.current
    val density = LocalDensity.current
    val schedule = viewModel { CurriculumModel(context, login.api, account) }
    val inbox = viewModel { MessageModel(context, login.api, account) }
    val tabState = rememberMochiTabScaffoldState()

    var startedOnce by remember { mutableStateOf(false) }
    LifecycleStartEffect(schedule, account.cloud) {
        if (startedOnce && account.cloud) schedule.refresh(force = false)
        startedOnce = true
        onStopOrDispose { }
    }

    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }

    val backStack = remember(showAbout, showLicenses, inbox.page) {
        when {
            showLicenses -> listOf(CampusRoute.Main, CampusRoute.About, CampusRoute.Licenses)
            showAbout -> listOf(CampusRoute.Main, CampusRoute.About)
            inbox.page == MailPage.Requests -> listOf(CampusRoute.Main, CampusRoute.Requests)
            inbox.page == MailPage.Chat -> listOf(CampusRoute.Main, CampusRoute.Chat)
            inbox.page == MailPage.GroupInfo -> listOf(CampusRoute.Main, CampusRoute.Chat, CampusRoute.GroupInfo)
            inbox.page == MailPage.Members -> listOf(CampusRoute.Main, CampusRoute.Chat, CampusRoute.GroupInfo, CampusRoute.Members)
            else -> listOf(CampusRoute.Main)
        }
    }

    val currentRoute = backStack.last()
    TabLifecycleBridge(
        tabState = tabState,
        onMain = currentRoute == CampusRoute.Main,
        inbox = inbox,
    )

    val pendingCount = if (account.cloud) inbox.contacts.incoming.size else 0
    val tabItems = remember(pendingCount) { campusTabItems(pendingCount) }
    val tabBarBehavior = remember {
        MochiTabBarDefaults.behavior(hapticProfile = MochiHapticProfile.Off)
    }

    // Track drag-scrubbing across bottom tab bar slots without consuming pointer events,
    // so dragging between tabs produces a subtle tick on every slot crossing.
    val tabDragHapticModifier = Modifier.pointerInput(tabItems.size, view) {
        val barZonePx = with(density) { 120.dp.toPx() }
        val barIdealWidthPx = with(density) { (92.dp * tabItems.size).toPx() }
        val barSidePaddingPx = with(density) { 20.dp.toPx() }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.y < size.height - barZonePx) return@awaitEachGesture
            val barWidth = minOf(size.width - barSidePaddingPx * 2f, barIdealWidthPx).coerceAtLeast(1f)
            val barLeft = (size.width - barWidth) / 2f
            if (down.position.x < barLeft || down.position.x > barLeft + barWidth) return@awaitEachGesture

            fun slotAt(x: Float): Int =
                (((x - barLeft) / barWidth) * tabItems.size).toInt().coerceIn(0, tabItems.lastIndex)

            var lastSlot = slotAt(down.position.x)
            var dragged = false
            val touchSlop = viewConfiguration.touchSlop
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (!dragged && (change.position - down.position).getDistance() > touchSlop) {
                    dragged = true
                }
                if (dragged) {
                    val slot = slotAt(change.position.x)
                    if (slot != lastSlot) {
                        lastSlot = slot
                        performSubtleTabHaptic(context, view)
                    }
                }
            }
        }
    }

    MochiNavDisplay(
        backStack = backStack,
        onBack = {
            when {
                showLicenses -> showLicenses = false
                showAbout -> showAbout = false
                inbox.page != MailPage.Inbox && !inbox.busy -> inbox.back()
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { route ->
        when (route) {
            CampusRoute.About -> AboutPage(onLicenses = { showLicenses = true })
            CampusRoute.Licenses -> LicensesPage()
            CampusRoute.Requests -> MessageSubpage(inbox, MailPage.Requests, active = currentRoute == CampusRoute.Requests)
            CampusRoute.Chat -> MessageSubpage(inbox, MailPage.Chat, active = currentRoute == CampusRoute.Chat)
            CampusRoute.GroupInfo -> MessageSubpage(inbox, MailPage.GroupInfo, active = currentRoute == CampusRoute.GroupInfo)
            CampusRoute.Members -> MessageSubpage(inbox, MailPage.Members, active = currentRoute == CampusRoute.Members)
            CampusRoute.Main -> MochiTabScaffold(
                items = tabItems,
                modifier = tabDragHapticModifier,
                state = tabState,
                behavior = tabBarBehavior,
                onSelect = { performSubtleTabHaptic(context, view) },
                swipeBetweenTabs = false,
                collapseOnScroll = true,
            ) { index ->
                when (Tab.entries[index]) {
                    Tab.Curriculum -> MochiCompactTitleScaffold(
                        title = Tab.Curriculum.label,
                        actions = {
                            RefreshBarAction(busy = schedule.busy, navId = "campus.refresh") {
                                schedule.refresh()
                            }
                        },
                    ) {
                        login.error?.let { Notice(it) }
                        CurriculumPage(
                            model = schedule,
                            api = login.api,
                            token = account.token,
                            active = currentRoute == CampusRoute.Main,
                            openChat = inbox::open,
                        )
                    }

                    Tab.Messages -> MochiLazyCompactTitleScaffold(
                        title = Tab.Messages.label,
                        actions = {
                            if (account.cloud) {
                                MessagesTopBarActions(model = inbox)
                            }
                        },
                    ) {
                        login.error?.let { item(key = "login-error") { Notice(it) } }
                        messagesPage(inbox, login::logout)
                    }

                    Tab.Me -> MochiLazyCompactTitleScaffold(
                        title = Tab.Me.label,
                        actions = {
                            if (account.cloud) {
                                RefreshBarAction(busy = login.busy, navId = "campus.refresh") {
                                    login.refresh()
                                }
                            }
                        },
                    ) {
                        login.error?.let { item(key = "login-error") { Notice(it) } }
                        accountPage(account, login, schedule) { showAbout = true }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabLifecycleBridge(
    tabState: MochiTabScaffoldState,
    onMain: Boolean,
    inbox: MessageModel,
) {
    val focus = LocalFocusManager.current
    val selected = tabState.selectedIndex
    LaunchedEffect(selected) {
        focus.clearFocus()
    }
    BackHandler(enabled = onMain && selected > 0) {
        tabState.select(0)
    }
    val onMessages = onMain && Tab.entries.getOrNull(selected) == Tab.Messages
    MessageObserver(inbox, onMessages)
}
