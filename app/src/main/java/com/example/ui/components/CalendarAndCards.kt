package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.data.CurrentAffairCategory
import com.example.data.DailyRecord
import com.example.data.QaItem
import com.example.data.SyncAndVersionEngine
import com.example.ui.BottomNavTab
import com.example.ui.theme.DisplayOutfitFontFamily
import com.example.ui.theme.AppIcons
import com.example.ui.theme.LocalAppPalette
import com.example.ui.theme.OledBlack
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private val HINDI_MONTHS = listOf(
    "जनवरी", "फरवरी", "मार्च", "अप्रैल", "मई", "जून",
    "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर"
)

private val HINDI_WEEKDAYS = listOf("सो", "मं", "बु", "गु", "शु", "श", "र")

@Composable
fun CategorySwitcherBar(
    selectedCategory: CurrentAffairCategory,
    onSelectCategory: (CurrentAffairCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceCard,
        border = BorderStroke(1.dp, palette.borderSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CategoryPillTab(
                label = CurrentAffairCategory.RAJASTHAN.labelHi,
                selected = selectedCategory == CurrentAffairCategory.RAJASTHAN,
                accentColor = palette.accentRajasthan,
                testTag = "category_tab_rajasthan",
                onClick = { onSelectCategory(CurrentAffairCategory.RAJASTHAN) },
                modifier = Modifier.weight(1f)
            )
            CategoryPillTab(
                label = CurrentAffairCategory.NATIONAL_INTERNATIONAL.labelHi,
                selected = selectedCategory == CurrentAffairCategory.NATIONAL_INTERNATIONAL,
                accentColor = palette.accentNational,
                testTag = "category_tab_national",
                onClick = { onSelectCategory(CurrentAffairCategory.NATIONAL_INTERNATIONAL) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun CategoryPillTab(
    label: String,
    selected: Boolean,
    accentColor: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val bgColor by animateColorAsState(
        targetValue = if (selected) accentColor.copy(alpha = if (palette.isDark) 0.20f else 0.13f) else Color.Transparent,
        label = "cat_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accentColor.copy(alpha = if (palette.isDark) 0.48f else 0.42f) else Color.Transparent,
        label = "cat_border"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) accentColor else palette.textSecondary,
        label = "cat_text"
    )

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = textColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class StripDateItem(
    val dateStr: String,
    val dayNum: Int,
    val month: Int, // 1..12
    val year: Int,
    val weekdayShortHi: String
)

private fun buildScrollableDateRange(centerDateStr: String, daysEachSide: Int = 21): List<StripDateItem> {
    val tz = TimeZone.getTimeZone("Asia/Kolkata")
    val baseCal = Calendar.getInstance(tz).apply {
        val parts = centerDateStr.split("-")
        if (parts.size == 3) {
            val y = parts[0].toIntOrNull()
            val m = parts[1].toIntOrNull()
            val d = parts[2].toIntOrNull()
            if (y != null && m != null && d != null) {
                set(Calendar.YEAR, y)
                set(Calendar.MONTH, (m - 1).coerceIn(0, 11))
                set(Calendar.DAY_OF_MONTH, d.coerceIn(1, 31))
            }
        }
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    val list = ArrayList<StripDateItem>(daysEachSide * 2 + 1)
    for (offset in -daysEachSide..daysEachSide) {
        val c = (baseCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, offset)
        }
        val y = c.get(Calendar.YEAR)
        val m = c.get(Calendar.MONTH) + 1
        val d = c.get(Calendar.DAY_OF_MONTH)
        val weekdayIdx = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Mon=0..Sun=6
        list.add(
            StripDateItem(
                dateStr = String.format(Locale.US, "%04d-%02d-%02d", y, m, d),
                dayNum = d,
                month = m,
                year = y,
                weekdayShortHi = HINDI_WEEKDAYS.getOrElse(weekdayIdx) { "" }
            )
        )
    }
    return list
}

/**
 * Compact 5-visible-date horizontal scrollable strip that keeps the active/selected date
 * centered with scrollable dates on both left and right sides, plus Dual Dot category indicators.
 */
@Composable
fun HorizontalScrollableDateStrip(
    selectedDate: String,
    recordsByDateAndCategory: Map<String, Set<CurrentAffairCategory>>,
    onSelectDate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val todayDate = remember { SyncAndVersionEngine.todayDateIst() }
    val dateItems = remember(todayDate, selectedDate) {
        val defaultRange = buildScrollableDateRange(centerDateStr = todayDate, daysEachSide = 21)
        if (defaultRange.any { it.dateStr == selectedDate }) {
            defaultRange
        } else {
            buildScrollableDateRange(centerDateStr = selectedDate, daysEachSide = 21)
        }
    }
    val selectedIndex = remember(dateItems, selectedDate) {
        dateItems.indexOfFirst { it.dateStr == selectedDate }
            .takeIf { it >= 0 }
            ?: dateItems.indexOfFirst { it.dateStr == todayDate }.coerceAtLeast(0)
    }
    val activeItem = dateItems.getOrNull(selectedIndex)
    val monthYearLabel = if (activeItem != null) {
        "${HINDI_MONTHS.getOrElse(activeItem.month - 1) { "" }} ${activeItem.year}"
    } else {
        ""
    }

    val listState = rememberLazyListState()
    var hasInitializedScroll by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("horizontal_date_strip"),
        shape = RoundedCornerShape(22.dp),
        color = palette.surfaceCard,
        shadowElevation = if (palette.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(1.dp, palette.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            // Compact Top Month-Year + Quick "आज" Jump Pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.CalendarMonth,
                        contentDescription = null,
                        tint = palette.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = monthYearLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (selectedDate != todayDate) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.accentPrimary.copy(alpha = if (palette.isDark) 0.20f else 0.12f),
                        border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.40f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSelectDate(todayDate) }
                            .testTag("jump_today_date_button")
                    ) {
                        Text(
                            text = "आज पर जाएं",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                } else {
                    Text(
                        text = "← स्क्रॉल कर तारीख चुनें →",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 5-Visible-Slot Horizontal Scrollable Date Strip with Active Date Auto-Centered
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val density = LocalDensity.current
                val gapDp = 8.dp
                // Fit exactly 5 date cards across the available viewport width
                val itemWidthDp = ((maxWidth - gapDp * 4) / 5).coerceIn(54.dp, 88.dp)
                val viewportPx = with(density) { maxWidth.roundToPx() }
                val itemWidthPx = with(density) { itemWidthDp.roundToPx() }
                val centerOffsetPx = -((viewportPx - itemWidthPx) / 2).coerceAtLeast(0)

                LaunchedEffect(selectedIndex, centerOffsetPx) {
                    if (!hasInitializedScroll) {
                        listState.scrollToItem(selectedIndex, centerOffsetPx)
                        hasInitializedScroll = true
                    } else {
                        listState.animateScrollToItem(selectedIndex, centerOffsetPx)
                    }
                }

                LazyRow(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gapDp),
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    items(
                        items = dateItems,
                        key = { it.dateStr }
                    ) { item ->
                        val isSelected = item.dateStr == selectedDate
                        val isToday = item.dateStr == todayDate
                        val cats = recordsByDateAndCategory[item.dateStr].orEmpty()
                        val hasRaj = CurrentAffairCategory.RAJASTHAN in cats
                        val hasNat = CurrentAffairCategory.NATIONAL_INTERNATIONAL in cats

                        val bgColor by animateColorAsState(
                            targetValue = when {
                                isSelected -> palette.accentPrimary.copy(alpha = if (palette.isDark) 0.24f else 0.15f)
                                isToday -> palette.surfaceElevated
                                else -> Color.Transparent
                            },
                            label = "strip_bg"
                        )
                        val borderColor by animateColorAsState(
                            targetValue = when {
                                isSelected -> palette.accentPrimary
                                isToday -> palette.accentPrimary.copy(alpha = 0.35f)
                                else -> palette.borderSubtle.copy(alpha = 0.75f)
                            },
                            label = "strip_border"
                        )

                        Column(
                            modifier = Modifier
                                .width(itemWidthDp)
                                .height(74.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(bgColor)
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = borderColor,
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable { onSelectDate(item.dateStr) }
                                .padding(vertical = 7.dp, horizontal = 4.dp)
                                .testTag("calendar_day_${item.dateStr}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isToday) "आज" else item.weekdayShortHi,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    isSelected -> palette.accentPrimary
                                    isToday -> palette.accentPrimary
                                    else -> palette.textMuted
                                },
                                fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )

                            Text(
                                text = item.dayNum.toString(),
                                fontFamily = DisplayOutfitFontFamily,
                                style = if (isSelected) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected || hasRaj || hasNat) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (isSelected) palette.accentPrimary else palette.textPrimary
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.height(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (hasRaj) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(palette.accentRajasthan)
                                    )
                                }
                                if (hasNat) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(palette.accentNational)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Compact Dual-Dot Legend
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDotItem(color = palette.accentRajasthan, label = "राजस्थान करंट अफेयर")
                LegendDotItem(color = palette.accentNational, label = "राष्ट्रीय एवं अंतर्राष्ट्रीय")
            }
        }
    }
}

@Composable
fun MonthlyDualDotCalendar(
    year: Int,
    month: Int, // 1..12
    selectedDate: String,
    recordsByDateAndCategory: Map<String, Set<CurrentAffairCategory>>,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, 1)
    }
    // Monday = 0 .. Sunday = 6
    val firstDayOfWeek = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val totalCells = firstDayOfWeek + daysInMonth
    val rows = (totalCells + 6) / 7

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = palette.surfaceCard,
        shadowElevation = if (palette.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(1.dp, palette.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Month Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.borderSubtle)
                ) {
                    IconButton(
                        onClick = onPrevMonth,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("calendar_prev_month")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "पिछला महीना",
                            tint = palette.textPrimary
                        )
                    }
                }

                Text(
                    text = "${HINDI_MONTHS.getOrElse(month - 1) { "" }} $year",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.borderSubtle)
                ) {
                    IconButton(
                        onClick = onNextMonth,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("calendar_next_month")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "अगला महीना",
                            tint = palette.textPrimary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Weekdays row
            Row(modifier = Modifier.fillMaxWidth()) {
                HINDI_WEEKDAYS.forEach { dayName ->
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Calendar Grid
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in 0 until rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (col in 0 until 7) {
                            val cellIndex = row * 7 + col
                            val dayNum = cellIndex - firstDayOfWeek + 1
                            if (dayNum in 1..daysInMonth) {
                                val dateStr = String.format(Locale.US, "%04d-%02d-%02d", year, month, dayNum)
                                val cats = recordsByDateAndCategory[dateStr].orEmpty()
                                val hasRaj = CurrentAffairCategory.RAJASTHAN in cats
                                val hasNat = CurrentAffairCategory.NATIONAL_INTERNATIONAL in cats
                                val isSelected = selectedDate == dateStr

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (isSelected) palette.accentPrimary.copy(alpha = 0.22f)
                                            else Color.Transparent
                                        )
                                        .border(
                                            width = if (isSelected) 1.25.dp else 0.dp,
                                            color = if (isSelected) palette.accentPrimary else Color.Transparent,
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        .clickable { onSelectDate(dateStr) }
                                        .testTag("calendar_day_$dateStr"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = dayNum.toString(),
                                            fontFamily = DisplayOutfitFontFamily,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected || hasRaj || hasNat) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) palette.accentPrimary else palette.textPrimary
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            modifier = Modifier.height(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (hasRaj) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(5.dp)
                                                        .clip(CircleShape)
                                                        .background(palette.accentRajasthan)
                                                )
                                            }
                                            if (hasNat) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(5.dp)
                                                        .clip(CircleShape)
                                                        .background(palette.accentNational)
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(palette.borderSubtle)
            )
            Spacer(modifier = Modifier.height(8.dp))

            // Legend
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDotItem(color = palette.accentRajasthan, label = "राजस्थान करंट अफेयर")
                LegendDotItem(color = palette.accentNational, label = "राष्ट्रीय एवं अंतर्राष्ट्रीय")
            }
        }
    }
}

@Composable
private fun LegendDotItem(color: Color, label: String) {
    val palette = LocalAppPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textMuted
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DateMetaAndShareCard(
    record: DailyRecord,
    onCopyAllNotes: () -> Unit,
    onCopyAllAndOpenGemini: () -> Unit = {},
    onShareWhatsApp: () -> Unit,
    onResyncDate: () -> Unit = {},
    isSyncing: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val remainingLabel = SyncAndVersionEngine.getRemainingDaysLabel(
        record.createdAtMillis
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.surfaceCard,
        shadowElevation = if (palette.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(1.dp, palette.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "तारीख: ${record.date} (${record.items.size} प्रश्न)",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = palette.accentRajasthan.copy(alpha = if (palette.isDark) 0.16f else 0.12f),
                    border = BorderStroke(1.dp, palette.accentRajasthan.copy(alpha = 0.38f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Schedule,
                            contentDescription = null,
                            tint = palette.accentRajasthan,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = remainingLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentRajasthan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Clean 1-Tap Copy, Copy+Gemini & WhatsApp Bar
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GlassChipButton(
                    label = "पूरा डेटा कॉपी",
                    icon = AppIcons.ContentCopy,
                    highlighted = true,
                    testTag = "copy_all_notes_button",
                    onClick = onCopyAllNotes
                )
                GlassChipButton(
                    label = "कॉपी + Gemini खोलें",
                    icon = AppIcons.AutoAwesome,
                    highlighted = true,
                    accentOverride = palette.accentNational,
                    testTag = "copy_all_and_open_gemini_button",
                    onClick = onCopyAllAndOpenGemini
                )
                GlassChipButton(
                    label = "WhatsApp",
                    icon = Icons.Rounded.Share,
                    highlighted = false,
                    testTag = "share_whatsapp_button",
                    onClick = onShareWhatsApp
                )
                GlassChipButton(
                    label = if (isSyncing) "सिंक हो रहा..." else "री-सिंक",
                    icon = Icons.Rounded.Refresh,
                    highlighted = false,
                    accentOverride = palette.accentNational,
                    testTag = "resync_date_button",
                    onClick = onResyncDate
                )
            }
        }
    }
}

@Composable
fun GlassChipButton(
    label: String,
    icon: ImageVector? = null,
    highlighted: Boolean = false,
    accentOverride: Color? = null,
    testTag: String = "",
    onClick: () -> Unit
) {
    val palette = LocalAppPalette.current
    val accent = accentOverride ?: palette.accentPrimary
    val bgColor = if (highlighted) accent.copy(alpha = if (palette.isDark) 0.20f else 0.12f) else palette.surfaceElevated
    val borderColor = if (highlighted) accent.copy(alpha = if (palette.isDark) 0.45f else 0.36f) else palette.borderSubtle
    val textColor = if (highlighted) accent else palette.textPrimary

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .let { if (testTag.isNotEmpty()) it.testTag(testTag) else it }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = textColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = textColor,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun BinaryThemeTogglePill(
    isWhiteTheme: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "top_theme_toggle_button"
) {
    val palette = LocalAppPalette.current
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(999.dp))
            .clickable(
                role = Role.Switch,
                onClickLabel = if (isWhiteTheme) "Black OLED थीम चालू करें" else "White थीम चालू करें",
                onClick = onToggle
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = palette.surfaceCard,
            border = BorderStroke(1.dp, palette.borderSubtle),
            shadowElevation = if (palette.isDark) 0.dp else 1.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Black OLED swatch dot
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(OledBlack)
                        .border(
                            width = if (!isWhiteTheme) 2.dp else 1.dp,
                            color = if (!isWhiteTheme) palette.accentPrimary else palette.textMuted.copy(alpha = 0.45f),
                            shape = CircleShape
                        )
                )
                // Crisp White swatch dot
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .border(
                            width = if (isWhiteTheme) 2.dp else 1.dp,
                            color = if (isWhiteTheme) palette.accentPrimary else palette.textMuted.copy(alpha = 0.45f),
                            shape = CircleShape
                        )
                )
            }
        }
    }
}

@Composable
fun StudyQaCard(
    item: QaItem,
    onCopyItem: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val cleanFullTitle = item.title.replace("**", "").trim()
    val numberMatch = Regex("^(\\d{1,2})[.)]\\s*(.+)$").find(cleanFullTitle)
    val badgeNum = numberMatch?.groupValues?.get(1)
    val displayTitle = numberMatch?.groupValues?.get(2)?.trim()?.ifBlank { cleanFullTitle } ?: cleanFullTitle
    val cleanAnswer = item.answer.replace("**", "").trim()
    val bulletPoints = extractStructuredNotePoints(item.detail)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.surfaceCard,
        shadowElevation = if (palette.isDark) 0.dp else 1.5.dp,
        border = BorderStroke(1.dp, palette.borderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Structured Note Header: Number Badge + Bold Headline + Copy Chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (badgeNum != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = palette.accentPrimary.copy(alpha = if (palette.isDark) 0.22f else 0.12f),
                            border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.36f)),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Text(
                                text = badgeNum.padStart(2, '0'),
                                fontFamily = DisplayOutfitFontFamily,
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.accentPrimary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.accentPrimary.copy(alpha = if (palette.isDark) 0.16f else 0.11f),
                    border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = if (palette.isDark) 0.40f else 0.34f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onCopyItem)
                        .testTag("copy_item_button_${item.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.ContentCopy,
                            contentDescription = "प्रश्न कॉपी करें",
                            tint = palette.accentPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "कॉपी",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 2. Question with bold key-term emphasis
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = palette.accentPrimary)) {
                        append("प्रश्न: ")
                    }
                    append(
                        buildRichNoteAnnotatedString(
                            raw = item.question,
                            baseColor = palette.textPrimary,
                            boldColor = palette.textPrimary,
                            boldLeadingLabel = false
                        )
                    )
                },
                style = MaterialTheme.typography.bodyLarge
            )

            // 3. Dedicated Emerald Answer Callout Notice Box
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.answerGreen.copy(alpha = if (palette.isDark) 0.14f else 0.09f),
                border = BorderStroke(1.dp, palette.answerGreen.copy(alpha = if (palette.isDark) 0.34f else 0.28f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(22.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(palette.answerGreen)
                    )
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = palette.textPrimary)) {
                                append("उत्तर: ")
                            }
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = palette.answerGreen)) {
                                append(cleanAnswer)
                            }
                        },
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            // 4. Structured Study Notes Box (मुख्य बिंदु एवं तथ्य)
            if (bulletPoints.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(palette.accentPrimary)
                            )
                            Text(
                                text = "मुख्य बिंदु एवं नोट्स",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.accentPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        bulletPoints.forEach { point ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.accentPrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 1.dp)
                                )
                                Text(
                                    text = buildRichNoteAnnotatedString(
                                        raw = point,
                                        baseColor = palette.textSecondary,
                                        boldColor = palette.textPrimary,
                                        boldLeadingLabel = true
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun extractStructuredNotePoints(rawDetail: String): List<String> {
    val normalized = rawDetail
        .replace("\r\n", "\n")
        .replace(Regex("(?<=\\S)\\s+•\\s+"), "\n• ")
        .trim()
    if (normalized.isBlank()) return emptyList()

    val lines = normalized.lines()
        .map { it.trim().replace(Regex("^[•▪▸🔹🔸\\-*]+\\s*"), "").trim() }
        .filter { it.isNotBlank() }

    if (lines.size > 1) return lines

    // If single long paragraph has semicolon-separated facts, keep clean sub-points when meaningful
    val single = lines.first()
    if (single.length > 130 && single.contains("; ")) {
        val parts = single.split("; ").map { it.trim() }.filter { it.length >= 18 }
        if (parts.size >= 2) return parts
    }
    return listOf(single)
}

/**
 * Renders structured study note text with clear bold highlights for:
 * 1) Explicit `**...**` key terms preserved from Gemini
 * 2) Leading sub-headings before `:` (e.g., `धोलावीरा तथ्य:`, `शीर्ष स्थान:`, `विशेष:`)
 * 3) Quoted topic names like `'बेस्ट टूरिज्म विलेज 2026'` or `'माटी धुन'`
 */
private fun buildRichNoteAnnotatedString(
    raw: String,
    baseColor: Color,
    boldColor: Color,
    boldLeadingLabel: Boolean
) = buildAnnotatedString {
    val trimmed = raw
        .trim()
        .replace(Regex("(?<!\\*)\\*([^*\\n]{2,})\\*(?!\\*)"), "$1")
    var remaining = trimmed

    // Auto-bold a concise leading label before ':' (e.g. "धोलावीरा तथ्य: ...")
    if (boldLeadingLabel && !remaining.startsWith("**")) {
        val colonIdx = remaining.indexOf(':')
        if (colonIdx in 2..46 && !remaining.substring(0, colonIdx).contains("।")) {
            val labelPart = remaining.substring(0, colonIdx + 1).replace("**", "")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)) {
                append(labelPart)
            }
            remaining = remaining.substring(colonIdx + 1)
        }
    }

    // Highlight `**...**` spans and single-quoted `'...'` key terms cleanly
    val highlightRegex = Regex("\\*\\*([^*\\n]{2,140})\\*\\*|'([^'\\n]{2,60})'")
    var cursor = 0
    for (match in highlightRegex.findAll(remaining)) {
        if (match.range.first > cursor) {
            withStyle(SpanStyle(color = baseColor)) {
                append(remaining.substring(cursor, match.range.first).replace("**", ""))
            }
        }
        val boldGroup = match.groups[1]?.value
        val quotedGroup = match.groups[2]?.value
        when {
            boldGroup != null -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)) {
                    append(boldGroup)
                }
            }
            quotedGroup != null -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)) {
                    append("'$quotedGroup'")
                }
            }
        }
        cursor = match.range.last + 1
    }

    if (cursor < remaining.length) {
        withStyle(SpanStyle(color = baseColor)) {
            append(remaining.substring(cursor).replace("**", ""))
        }
    }
}

@Composable
fun LiquidGlassBottomNavBar(
    activeTab: BottomNavTab,
    onSelectTab: (BottomNavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val glassBorderBrush = Brush.verticalGradient(
        colors = listOf(palette.glassHighlightBorder, palette.borderSubtle)
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 440.dp)
                .shadow(
                    elevation = if (palette.isDark) 18.dp else 10.dp,
                    shape = RoundedCornerShape(26.dp),
                    ambientColor = Color.Black.copy(alpha = if (palette.isDark) 0.45f else 0.14f),
                    spotColor = Color.Black.copy(alpha = if (palette.isDark) 0.45f else 0.16f)
                )
                .clip(RoundedCornerShape(26.dp))
                .background(palette.glassNavSurface)
                .border(1.dp, glassBorderBrush, RoundedCornerShape(26.dp))
                .padding(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LiquidNavTabItem(
                    label = "मुख्य मेनू",
                    icon = AppIcons.CalendarMonth,
                    selected = activeTab == BottomNavTab.HOME,
                    testTag = "bottom_nav_home",
                    onClick = { onSelectTab(BottomNavTab.HOME) },
                    modifier = Modifier.weight(1f)
                )
                LiquidNavTabItem(
                    label = "सेटिंग्स",
                    icon = if (activeTab == BottomNavTab.SETTINGS) Icons.Rounded.Settings else Icons.Outlined.Settings,
                    selected = activeTab == BottomNavTab.SETTINGS,
                    testTag = "bottom_nav_settings",
                    onClick = { onSelectTab(BottomNavTab.SETTINGS) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun LiquidNavTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val bgColor by animateColorAsState(
        targetValue = if (selected) palette.accentPrimary.copy(alpha = if (palette.isDark) 0.22f else 0.13f) else Color.Transparent,
        label = "nav_tab_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) palette.accentPrimary else palette.textSecondary,
        label = "nav_tab_content"
    )

    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = contentColor,
            fontWeight = FontWeight.Bold
        )
    }
}
