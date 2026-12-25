package cn.edu.cqupt.better.ui.curriculum

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.edu.cqupt.better.data.CampusApi
import cn.edu.cqupt.better.data.Curriculum
import cn.edu.cqupt.better.data.FreeSlot
import cn.edu.cqupt.better.data.Peer
import cn.edu.cqupt.better.data.ScheduleItem
import cn.edu.cqupt.better.data.campusDate
import cn.edu.cqupt.better.data.periodTimes
import cn.edu.cqupt.better.data.weekNames
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.ErrorBannerSection
import cn.edu.cqupt.better.ui.Modal
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonDefaults
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.glow.mochiPressIndication
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.picker.MochiWheelPicker
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.emphasized

@Composable
internal fun CurriculumPage(
    model: CurriculumModel,
    api: CampusApi,
    token: String,
    active: Boolean,
    openChat: (Peer) -> Unit,
) {
    val data = model.curriculum
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        model.error?.let {
            ErrorBannerSection(error = it, busy = model.busy, onRetry = { model.refresh() })
        }
        if (data != null) key(data.monday) {
            WeekBrowser(data, model, api, token, active, openChat)
        } else if (model.busy) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                MochiActivityIndicator(size = 28.dp)
            }
        }
    }
}

@Composable
private fun WeekBrowser(
    data: Curriculum,
    model: CurriculumModel,
    api: CampusApi,
    token: String,
    active: Boolean,
    openChat: (Peer) -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        while (active) {
            now = System.currentTimeMillis()
            delay(60_000L - now % 60_000L)
        }
    }
    val today = now.campusDate()
    val current = data.currentWeek(now)
    val pager = rememberPagerState(initialPage = current.coerceIn(1, data.maxWeek) - 1) { data.maxWeek }
    val scope = rememberCoroutineScope()
    val week = (pager.currentPage + 1).coerceIn(1, data.maxWeek)
    val jump: (Int) -> Unit = { scope.launch { pager.animateScrollToPage((it - 1).coerceIn(0, data.maxWeek - 1)) } }
    var list by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ScheduleItem?>(null) }
    val all = remember(data, model.todos) { data.withTodos(model.todos) }
    val upcoming = all.firstOrNull { it.date == today && it.endMs > now }
    val colors = MochiTheme.colorScheme

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MochiIconButton(
            onClick = { jump(week - 1) },
            enabled = week > 1,
            size = MochiButtonDefaults.IconSizeSmall,
        ) {
            MochiLucideIcon("chevron-left", size = MochiButtonDefaults.IconGlyphSmall, contentDescription = "上一周")
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(MochiRoundedRectangle(14.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = mochiPressIndication(),
                    onClickLabel = "选择教学周",
                    role = Role.Button,
                    onClick = { picker = true },
                )
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "第 $week 周",
                style = MochiTheme.textStyles.navTitle,
                color = colors.onSurface,
            )
            Text(
                text = "${data.day(week, 1).campusDate("MM.dd")} – ${data.day(week, 7).campusDate("MM.dd")}",
                style = MochiTheme.textStyles.footnote,
                color = colors.onSurfaceVariant,
            )
        }
        MochiIconButton(
            onClick = { jump(week + 1) },
            enabled = week < data.maxWeek,
            size = MochiButtonDefaults.IconSizeSmall,
        ) {
            MochiLucideIcon("chevron-right", size = MochiButtonDefaults.IconGlyphSmall, contentDescription = "下一周")
        }
        MochiButton(
            onClick = { jump(current) },
            style = MochiButtonStyle.Tonal,
            minHeight = 36.dp,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Text("本周")
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.weight(1f, fill = false).widthIn(max = 200.dp)) {
            MochiSegmentedControl(
                selectedIndex = if (list) 1 else 0,
                onSelect = { list = it == 1 },
                items = persistentListOf("周视图", "列表"),
            )
        }
        Text(
            text = today.replace('-', '.'),
            modifier = Modifier.padding(horizontal = 6.dp),
            style = MochiTheme.textStyles.footnote,
            maxLines = 1,
            color = colors.onSurfaceVariant,
        )
    }

    if (upcoming != null) {
        val status = when {
            now < upcoming.startMs -> "下一项"
            upcoming.isTodo -> "进行中"
            else -> "上课中"
        }
        MochiListCard {
            MochiListRow(
                title = upcoming.title,
                subtitle = "${upcoming.timeRange}  ${upcoming.location}".trim(),
                value = status,
                chevron = true,
                onClick = { selected = upcoming },
            )
        }
    } else if (current !in 1..data.maxWeek) {
        Detail("当前日期不在学期内，已显示最近的教学周。")
    }

    HorizontalPager(
        state = pager,
        modifier = Modifier.fillMaxWidth(),
        key = { it },
        beyondViewportPageCount = 1,
        verticalAlignment = Alignment.Top,
        pageSpacing = 12.dp,
        overscrollEffect = null,
    ) { page ->
        val shown = page + 1
        val entries = remember(all, shown) { all.filter { it.week == shown } }
        val dates = remember(data.monday, shown) { (1..7).map { data.day(shown, it) } }
        val select: (ScheduleItem) -> Unit = { selected = it }
        if (list) WeekList(shown, dates, entries, select, model::openSlot)
        else WeekGrid(shown, dates, entries, today, select, model::openSlot)
    }

    if (all.none { it.week == week }) {
        Detail("本周还没有安排。点击空课时添加待办，左右滑动切换教学周。")
    }

    val details = listOfNotNull(
        data.year.takeIf { it.isNotBlank() },
        data.semester.takeIf { it.isNotBlank() }?.let { "第 $it 学期" },
        data.updatedAt.take(10).takeIf { it.isNotBlank() }?.let { "$it 更新" },
        if (data.skipped > 0) "跳过 ${data.skipped} 项无效课程" else null,
    ).joinToString("  ")
    if (details.isNotEmpty()) Detail(details)

    if (picker) {
        var chosen by rememberSaveable { mutableIntStateOf(week) }
        val weekLabels = remember(data.maxWeek) { (1..data.maxWeek).map { "第 $it 周" }.toImmutableList() }
        Modal(
            title = "选择教学周",
            onDismiss = { picker = false },
            confirm = "确定",
            onConfirm = {
                jump(chosen)
                picker = false
            },
        ) {
            MochiWheelPicker(
                items = weekLabels,
                selectedIndex = (chosen - 1).coerceIn(0, data.maxWeek - 1),
                onSelectedIndexChange = { chosen = it + 1 },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    selected?.let { item -> ItemDetails(item, all, model) { selected = null } }
    model.slot?.let { target -> SlotDialog(target, model, api, token, openChat) { model.slot = null } }
}

@Composable
private fun WeekList(
    week: Int,
    dates: List<Long>,
    entries: List<ScheduleItem>,
    select: (ScheduleItem) -> Unit,
    empty: (FreeSlot) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        dates.forEachIndexed { index, date ->
            val day = index + 1
            val events = entries.filter { it.day == day }
            val available = freePeriods(events)
            MochiListSection(header = "${weekNames[index]}  ${date.campusDate("MM 月 dd 日")}") {
                if (events.isEmpty()) {
                    MochiListRow(title = "当天没有安排", enabled = false)
                }
                events.forEach { item ->
                    val isConflict = item.conflict || entries.any(item::overlaps)
                    MochiListRow(
                        title = item.title,
                        subtitle = "${item.timeRange}  ${item.location}".trim(),
                        chevron = true,
                        status = when {
                            item.isTodo -> ({ MochiListStatusChip("待办") })
                            isConflict -> ({ MochiListStatusChip("冲突") })
                            else -> null
                        },
                        onClick = { select(item) },
                    )
                }
                if (available.isNotEmpty()) {
                    MochiListButton(
                        text = "添加待办",
                        onClick = { empty(FreeSlot(date, week, day, available.first(), available)) },
                    )
                }
            }
        }
    }
}

private fun freePeriods(events: List<ScheduleItem>) =
    (1..periodTimes.size).filter { period -> events.none { period in it.periods } }

private val tints = listOf(0xFF82CDA0, 0xFF83B9D2, 0xFFB6A0D2, 0xFFCFB478, 0xFFD49AA7, 0xFF7FC3BD)

@Composable
private fun WeekGrid(
    week: Int,
    dates: List<Long>,
    entries: List<ScheduleItem>,
    today: String,
    select: (ScheduleItem) -> Unit,
    empty: (FreeSlot) -> Unit,
) {
    val count = maxOf(12, entries.maxOfOrNull { it.periods.lastOrNull() ?: 0 } ?: 0)
    val columns = remember(entries) { (1..7).map { day -> entries.filter { it.day == day } } }
    val blocks = remember(columns) { columns.map { day -> groupBlocks(day) } }
    val availableByDay = remember(columns) { columns.map(::freePeriods) }
    val height = maxOf(57, blocks.flatten().maxOfOrNull { 74 * it.items.size / (it.last - it.first + 1) } ?: 0).dp
    val courseAlpha = if (isSystemInDarkTheme()) .26f else .38f
    val colors = MochiTheme.colorScheme
    val line = colors.outlineVariant.copy(alpha = 0.35f)
    val secondary = colors.onSurfaceVariant

    val gridShape = remember { MochiRoundedRectangle(24.dp) }
    val courseShape = remember { MochiRoundedRectangle(10.dp) }
    val todayShape = remember { MochiRoundedRectangle(12.dp) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(gridShape)
            .background(MochiDefaults.groupedContainer()),
    ) {
        Row(Modifier.fillMaxWidth().padding(6.dp)) {
            Column(Modifier.width(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = dates.first().campusDate("M 月"),
                        style = MochiTheme.textStyles.labelSmall,
                        color = secondary,
                    )
                }
                for (period in 1..count) {
                    Column(
                        Modifier.height(height),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "$period",
                            style = MochiTheme.textStyles.labelMedium.emphasized(),
                            color = colors.onSurface,
                        )
                        periodTimes.getOrNull(period - 1)?.let {
                            Text(it.first, style = MochiTheme.textStyles.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp), color = secondary)
                            Text(it.second, style = MochiTheme.textStyles.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp), color = secondary)
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .drawBehind {
                        val headerPx = 48.dp.toPx()
                        val rowPx = height.toPx()
                        val colWidth = size.width / 7f
                        val stroke = 0.5.dp.toPx()
                        for (p in 0 until count) {
                            val y = headerPx + p * rowPx
                            drawLine(line, Offset(0f, y), Offset(size.width, y), stroke)
                        }
                        for (c in 0 until 7) {
                            val x = c * colWidth
                            drawLine(line, Offset(x, headerPx), Offset(x, size.height), stroke)
                        }
                    },
            ) {
                dates.forEachIndexed { index, date ->
                    val isToday = today == date.campusDate()
                    val tint = if (isToday) colors.primary else secondary
                    val available = availableByDay[index]
                    Column(Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .background(
                                    color = if (isToday) colors.primaryContainer.copy(alpha = 0.7f) else Color.Transparent,
                                    shape = todayShape,
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = weekNames[index].last().toString(),
                                style = MochiTheme.textStyles.labelSmall,
                                color = if (isToday) colors.onPrimaryContainer else tint,
                            )
                            Text(
                                text = date.campusDate("dd"),
                                style = MochiTheme.textStyles.labelLarge.emphasized(),
                                color = if (isToday) colors.onPrimaryContainer else colors.onSurface,
                            )
                        }
                        var period = 1
                        while (period <= count) {
                            val start = period
                            val block = blocks[index].find { it.first == start }
                            if (block == null) {
                                val cellModifier = Modifier.fillMaxWidth().height(height)
                                if (start in available) {
                                    Box(
                                        modifier = cellModifier
                                            .clickable(
                                                interactionSource = null,
                                                indication = null,
                                                onClick = { empty(FreeSlot(date, week, index + 1, start, available)) },
                                            )
                                            .semantics { contentDescription = "${weekNames[index]}第 $start 节，空课时" },
                                    )
                                } else {
                                    Box(cellModifier)
                                }
                                period++
                            } else {
                                Column(Modifier.height(height * (block.last - start + 1))) {
                                    block.items.forEach { item ->
                                        val accent = if (item.isTodo) {
                                            Color(0xFFFBBF24)
                                        } else {
                                            Color(
                                                tints[
                                                    item.courseId.ifEmpty { item.title }.hashCode().mod(tints.size),
                                                ],
                                            )
                                        }
                                        val conflict = item.conflict || entries.any(item::overlaps)
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                                .padding(1.5.dp)
                                                .background(accent.copy(alpha = courseAlpha), courseShape)
                                                .clickable(
                                                    interactionSource = null,
                                                    indication = null,
                                                    onClick = { select(item) },
                                                )
                                                .padding(horizontal = 3.dp, vertical = 4.dp),
                                        ) {
                                            Text(
                                                text = item.title,
                                                style = MochiTheme.textStyles.labelSmall.copy(
                                                    fontSize = 11.sp,
                                                    lineHeight = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                                color = colors.onSurface,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (conflict) {
                                                Text(
                                                    text = "冲突",
                                                    color = colors.error,
                                                    style = MochiTheme.textStyles.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                                                )
                                            }
                                            val caption = if (item.isTodo) "待办" else item.location
                                            if (caption.isNotBlank()) {
                                                Text(
                                                    text = caption,
                                                    style = MochiTheme.textStyles.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                                                    maxLines = 3,
                                                    overflow = TextOverflow.Ellipsis,
                                                    color = secondary,
                                                )
                                            }
                                        }
                                    }
                                }
                                period = block.last + 1
                            }
                        }
                    }
                }
            }
        }
    }
}

internal data class Block(val first: Int, val last: Int, val items: List<ScheduleItem>)

internal fun groupBlocks(day: List<ScheduleItem>): List<Block> {
    val blocks = mutableListOf<Block>()
    for (item in day.filter { it.periods.isNotEmpty() }.sortedBy { it.periods.first() }) {
        val last = blocks.lastOrNull()
        if (last != null && item.periods.first() <= last.last) {
            blocks[blocks.lastIndex] = last.copy(last = maxOf(last.last, item.periods.last()), items = last.items + item)
        } else blocks.add(Block(item.periods.first(), item.periods.last(), listOf(item)))
    }
    return blocks
}
