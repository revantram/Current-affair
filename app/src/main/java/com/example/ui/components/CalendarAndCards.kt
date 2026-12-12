package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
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
import java.util.Calendar
import java.util.Locale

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
        targetValue = if (selected) accentColor.copy(alpha = 0.20f) else Color.Transparent,
        label = "cat_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accentColor.copy(alpha = 0.48f) else Color.Transparent,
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
                            .size(40.dp)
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
                            .size(40.dp)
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
    onOpenSourceUrl: (String) -> Unit,
    onCopyLink: () -> Unit,
    onCopyAllNotes: () -> Unit,
    onCopyQaOnly: () -> Unit,
    onShareWhatsApp: () -> Unit,
    onCopyGoogleDocs: () -> Unit,
    onCopyMeriTaiyari: () -> Unit,
    onSyncGeminiChat: () -> Unit,
    isSyncing: Boolean,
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
                    color = palette.accentRajasthan.copy(alpha = 0.16f),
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

            // Connected Gemini Share source link row
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, palette.borderSubtle)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = record.videoUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.accentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onOpenSourceUrl(record.videoUrl) }
                            .padding(end = 8.dp)
                    )
                    GlassChipButton(
                        label = "लिंक कॉपी",
                        icon = AppIcons.Link,
                        highlighted = false,
                        testTag = "copy_video_link_button",
                        onClick = onCopyLink
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 1-Tap Copy & Share Bar
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                    label = "केवल प्रश्न-उत्तर कॉपी",
                    icon = AppIcons.Description,
                    highlighted = true,
                    accentOverride = palette.accentNational,
                    testTag = "copy_qa_only_button",
                    onClick = onCopyQaOnly
                )
                GlassChipButton(
                    label = "WhatsApp",
                    icon = Icons.Rounded.Share,
                    highlighted = false,
                    testTag = "share_whatsapp_button",
                    onClick = onShareWhatsApp
                )
                GlassChipButton(
                    label = "Google Docs",
                    icon = AppIcons.Description,
                    highlighted = false,
                    testTag = "copy_google_docs_button",
                    onClick = onCopyGoogleDocs
                )
                GlassChipButton(
                    label = "Meri Taiyari",
                    icon = AppIcons.School,
                    highlighted = false,
                    testTag = "copy_meri_taiyari_button",
                    onClick = onCopyMeriTaiyari
                )
                GlassChipButton(
                    label = if (isSyncing) "सिंक हो रहा..." else "चैट से अपडेट",
                    icon = Icons.Rounded.Refresh,
                    highlighted = false,
                    testTag = "re_extract_record_button",
                    onClick = onSyncGeminiChat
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
    val bgColor = if (highlighted) accent.copy(alpha = 0.20f) else palette.surfaceElevated
    val borderColor = if (highlighted) accent.copy(alpha = 0.45f) else palette.borderSubtle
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
fun StudyQaCard(
    item: QaItem,
    isPinned: Boolean,
    onCopyItem: () -> Unit,
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.surfaceCard,
        border = BorderStroke(1.dp, palette.borderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Line 1: Short Title + 1-Tap Copy & Pin Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.accentPrimary.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, palette.accentPrimary.copy(alpha = 0.40f)),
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

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isPinned) palette.accentRajasthan.copy(alpha = 0.20f) else palette.surfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (isPinned) palette.accentRajasthan else palette.borderSubtle
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onTogglePin)
                            .testTag("pin_button_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isPinned) Icons.Rounded.Star else AppIcons.StarOutline,
                                contentDescription = if (isPinned) "पिन हटाएं" else "पिन करें",
                                tint = if (isPinned) palette.accentRajasthan else palette.textMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (isPinned) "पिन है" else "पिन",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isPinned) palette.accentRajasthan else palette.textMuted,
                                fontWeight = if (isPinned) FontWeight.Bold else FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Line 2: प्रश्न
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = palette.textPrimary)) {
                        append("प्रश्न: ")
                    }
                    withStyle(SpanStyle(color = palette.textPrimary)) {
                        append(item.question)
                    }
                },
                style = MaterialTheme.typography.bodyLarge
            )

            // Line 3: उत्तर (High-contrast emerald highlight)
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = palette.textPrimary)) {
                        append("उत्तर: ")
                    }
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.answerGreen)) {
                        append(item.answer)
                    }
                },
                style = MaterialTheme.typography.bodyLarge
            )

            // Line 4: विवरण
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = palette.textSecondary)) {
                        append("विवरण: ")
                    }
                    withStyle(SpanStyle(color = palette.textSecondary)) {
                        append(item.detail)
                    }
                },
                style = MaterialTheme.typography.bodyMedium
            )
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
                    elevation = 18.dp,
                    shape = RoundedCornerShape(26.dp),
                    ambientColor = Color.Black.copy(alpha = 0.45f),
                    spotColor = Color.Black.copy(alpha = 0.45f)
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
        targetValue = if (selected) palette.accentPrimary.copy(alpha = 0.22f) else Color.Transparent,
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
