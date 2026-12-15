package cn.edu.cqupt.better.ui.curriculum

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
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
import cn.edu.cqupt.better.ui.ActionButton
import cn.edu.cqupt.better.ui.ActionRow
import cn.edu.cqupt.better.ui.CampusIcons
import cn.edu.cqupt.better.ui.Detail
import cn.edu.cqupt.better.ui.IconAction
import cn.edu.cqupt.better.ui.Modal
import cn.edu.cqupt.better.ui.Notice
import cn.edu.cqupt.better.ui.Panel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.NumberPickerDefaults
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun CurriculumPage(
    model: CurriculumModel, api: CampusApi, token: String, active: Boolean, openChat: (Peer) -> Unit,
) {
    val data = model.curriculum
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        model.error?.let {
            Panel {
                Notice(it)
                ActionButton("重新加载", enabled = !model.busy) { model.refresh() }
            }
        }
        if (data != null) key(data.monday) {
            WeekBrowser(data, model, api, token, active, openChat)
        } else if (model.busy) {
            Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun WeekBrowser(
    data: Curriculum, model: CurriculumModel, api: CampusApi, token: String, active: Boolean, openChat: (Peer) -> Unit,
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
    val week = pager.currentPage + 1
    val jump: (Int) -> Unit = { scope.launch { pager.animateScrollToPage((it - 1).coerceIn(0, data.maxWeek - 1)) } }
    var list by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ScheduleItem?>(null) }
    val all = remember(data, model.todos) { data.withTodos(model.todos) }
    val upcoming = all.firstOrNull { it.date == today && it.endMs > now }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconAction(CampusIcons.Back, "上一周", week > 1) { jump(week - 1) }
        BasicComponent(
            modifier = Modifier.weight(1f), insideMargin = PaddingValues(0.dp),
            onClick = { picker = true }, onClickLabel = "选择教学周",
        ) {
            Text("第 $week 周 ▾", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "${data.day(week, 1).campusDate("MM.dd")} – ${data.day(week, 7).campusDate("MM.dd")}",
                Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        IconAction(CampusIcons.Forward, "下一周", week < data.maxWeek) { jump(week + 1) }
        ActionButton("本周", height = 44.dp) { jump(current) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.weight(1f, fill = false).widthIn(max = 208.dp)) {
            TabRow(
                tabs = listOf("周视图", "列表"), selectedTabIndex = if (list) 1 else 0,
                onTabSelected = { list = it == 1 }, minWidth = 64.dp,
            )
        }
        Text(
            today.replace('-', '.'), Modifier.padding(horizontal = 8.dp),
            fontSize = 13.sp, maxLines = 1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
    if (upcoming != null) {
        Panel(padding = 12.dp) {
            val status = when {
                now < upcoming.startMs -> "今日下一项"
                upcoming.isTodo -> "正在进行"
                else -> "正在上课"
            }
            ActionRow("$status · ${upcoming.title}", "${upcoming.timeRange}  ${upcoming.location}") { selected = upcoming }
        }
    } else if (current !in 1..data.maxWeek) {
        Detail("当前日期不在学期内，已显示最近的教学周。")
    }

    HorizontalPager(
        state = pager, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, pageSpacing = 16.dp,
    ) { page ->
        val shown = page + 1
        val entries = remember(all, shown) { all.filter { it.week == shown } }
        val dates = remember(data.monday, shown) { (1..7).map { data.day(shown, it) } }
        val select: (ScheduleItem) -> Unit = { selected = it }
        if (list) WeekList(shown, dates, entries, select, model::openSlot)
        else WeekGrid(shown, dates, entries, today, select, model::openSlot)
    }
    if (all.none { it.week == week }) Detail("本周还没有安排。点击空课时添加待办，左右滑动切换教学周。")
    val details = listOf(data.year, data.semester.takeIf { it.isNotBlank() }?.let { "第 $it 学期" },
        data.updatedAt.take(10).takeIf { it.isNotBlank() }?.let { "$it 更新" },
        if (data.skipped > 0) "跳过 ${data.skipped} 项无效课程" else null)
        .filterNot { it.isNullOrBlank() }.joinToString("  ·  ")
    if (details.isNotEmpty()) Detail(details)

    if (picker) {
        var chosen by rememberSaveable { mutableIntStateOf(week) }
        Modal("选择教学周", { picker = false }, "确定", { jump(chosen); picker = false }) {
            NumberPicker(
                chosen, { chosen = it }, Modifier.fillMaxWidth(), range = 1..data.maxWeek,
                label = { "第 $it 周" }, wrapAround = false, itemHeight = 42.dp, visibleItemCount = 5,
                textStyle = MiuixTheme.textStyles.title1.copy(fontSize = 19.sp),
                colors = NumberPickerDefaults.colors(
                    selectedTextColor = MiuixTheme.colorScheme.primary,
                    unselectedTextColor = MiuixTheme.colorScheme.onSurface,
                ),
            )
        }
    }
    selected?.let { item -> ItemDetails(item, all, model) { selected = null } }
    model.slot?.let { target -> SlotDialog(target, model, api, token, openChat) { model.slot = null } }
}

@Composable
private fun WeekList(
    week: Int, dates: List<Long>, entries: List<ScheduleItem>,
    select: (ScheduleItem) -> Unit, empty: (FreeSlot) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        dates.forEachIndexed { index, date ->
            val day = index + 1
            val events = entries.filter { it.day == day }
            val available = freePeriods(events)
            Panel("${weekNames[index]}  ${date.campusDate("MM 月 dd 日")}") {
                if (events.isEmpty()) Detail("当天没有安排")
                events.forEach { item ->
                    val tag = if (item.isTodo) "待办 · " else if (item.conflict || entries.any(item::overlaps)) "冲突 · " else ""
                    ActionRow("$tag${item.title}", "${item.timeRange}  ${item.location}") { select(item) }
                }
                if (available.isNotEmpty()) ActionButton("添加待办", Modifier.fillMaxWidth(), height = 44.dp) {
                    empty(FreeSlot(date, week, day, available.first(), available))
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
    week: Int, dates: List<Long>, entries: List<ScheduleItem>, today: String,
    select: (ScheduleItem) -> Unit, empty: (FreeSlot) -> Unit,
) {
    val count = maxOf(12, entries.maxOfOrNull { it.periods.last() } ?: 0)
    val columns = remember(entries) { (1..7).map { day -> entries.filter { it.day == day } } }
    val blocks = remember(columns) { columns.map { day -> groupBlocks(day) } }
    val height = maxOf(57, blocks.flatten().maxOfOrNull { 74 * it.items.size / (it.last - it.first + 1) } ?: 0).dp
    val courseAlpha = if (isSystemInDarkTheme()) .24f else .40f
    val line = MiuixTheme.colorScheme.onSurface.copy(alpha = .075f)
    val secondary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Panel(padding = 5.dp) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.width(36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    Text(dates.first().campusDate("M 月"), fontSize = 11.sp, color = secondary)
                }
                for (period in 1..count) {
                    Column(Modifier.height(height), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(period.toString(), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        periodTimes.getOrNull(period - 1)?.let {
                            Text(it.first, fontSize = 9.sp, color = secondary)
                            Text(it.second, fontSize = 9.sp, color = secondary)
                        }
                    }
                }
            }
            dates.forEachIndexed { index, date ->
                val isToday = today == date.campusDate()
                val tint = if (isToday) MiuixTheme.colorScheme.primary else secondary
                val available = freePeriods(columns[index])
                Column(Modifier.weight(1f)) {
                    Column(
                        Modifier.fillMaxWidth().height(48.dp)
                            .background(tint.copy(alpha = if (isToday) .12f else 0f), RoundedCornerShape(12.dp)),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Text(weekNames[index].last().toString(), fontSize = 11.sp, color = tint)
                        Text(date.campusDate("dd"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = tint)
                    }
                    var period = 1
                    while (period <= count) {
                        val start = period
                        val block = blocks[index].find { it.first == start }
                        if (block == null) {
                            val cell = Modifier.fillMaxWidth().height(height).border(.5.dp, line)
                            if (start in available) {
                                Card(
                                    modifier = cell.semantics { contentDescription = "${weekNames[index]}第 $start 节，空课时" },
                                    cornerRadius = 0.dp, insideMargin = PaddingValues(0.dp),
                                    colors = CardDefaults.defaultColors(color = Color.Transparent),
                                    onClick = { empty(FreeSlot(date, week, index + 1, start, available)) },
                                ) {}
                            } else Box(cell)
                            period++
                        } else {
                            Column(Modifier.height(height * (block.last - start + 1))) {
                                block.items.forEach { item ->
                                    val accent = if (item.isTodo) Color(0xFFFBBF24) else Color(tints[
                                        item.courseId.ifEmpty { item.title }.hashCode().mod(tints.size)
                                    ])
                                    val conflict = item.conflict || entries.any(item::overlaps)
                                    Card(
                                        modifier = Modifier.weight(1f).fillMaxWidth().padding(1.dp),
                                        cornerRadius = 9.dp, insideMargin = PaddingValues(horizontal = 3.dp, vertical = 4.dp),
                                        colors = CardDefaults.defaultColors(color = accent.copy(alpha = courseAlpha)),
                                        onClick = { select(item) },
                                    ) {
                                        Text(item.title, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.SemiBold)
                                        if (conflict) Text("冲突", color = MiuixTheme.colorScheme.error, fontSize = 10.sp)
                                        val caption = if (item.isTodo) "待办" else item.location
                                        if (caption.isNotBlank()) Text(caption, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 3,
                                            overflow = TextOverflow.Ellipsis, color = secondary)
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

internal data class Block(val first: Int, val last: Int, val items: List<ScheduleItem>)

internal fun groupBlocks(day: List<ScheduleItem>): List<Block> {
    val blocks = mutableListOf<Block>()
    for (item in day.sortedBy { it.periods.first() }) {
        val last = blocks.lastOrNull()
        if (last != null && item.periods.first() <= last.last) {
            blocks[blocks.lastIndex] = last.copy(last = maxOf(last.last, item.periods.last()), items = last.items + item)
        } else blocks.add(Block(item.periods.first(), item.periods.last(), listOf(item)))
    }
    return blocks
}
