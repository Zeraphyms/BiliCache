package com.bilicache.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bilicache.app.data.cache.DanmakuConfig
import com.bilicache.app.data.cache.DanmakuDensity
import com.bilicache.app.data.cache.DanmakuTextStyle
import com.bilicache.app.ui.theme.BiliPink
import kotlin.math.roundToInt

/**
 * Live-preview translucent danmaku settings panel:
 * - In portrait/standard mode: sleek bottom sheet (keeps upper video completely visible & playing live!)
 * - In landscape fullscreen: sleek right-side drawer (keeps left video completely visible & playing live!)
 */
@Composable
fun DanmakuSettingsOverlay(
    config: DanmakuConfig,
    isPortraitFull: Boolean,
    isLandscapeDrawer: Boolean,
    onConfigChange: (DanmakuConfig) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.25f))
            .clickable(onClick = onDismiss)
    ) {
        if (isLandscapeDrawer) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(340.dp)
                    .clickable(enabled = true, onClick = {}),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.93f),
                shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
                tonalElevation = 6.dp
            ) {
                DanmakuSettingsBody(
                    config = config,
                    isPortraitFull = false,
                    onConfigChange = onConfigChange,
                    onDismiss = onDismiss
                )
            }
        } else {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(if (isPortraitFull) 0.56f else 0.62f)
                    .clickable(enabled = true, onClick = {}),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                tonalElevation = 6.dp
            ) {
                DanmakuSettingsBody(
                    config = config,
                    isPortraitFull = isPortraitFull,
                    onConfigChange = onConfigChange,
                    onDismiss = onDismiss,
                    modifier = Modifier.navigationBarsPadding()
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DanmakuSettingsBody(
    config: DanmakuConfig,
    isPortraitFull: Boolean,
    onConfigChange: (DanmakuConfig) -> Unit,
    onDismiss: () -> Unit,
    allowModeSwitch: Boolean = false,
    modifier: Modifier = Modifier
) {
    var editingPortrait by remember(isPortraitFull) { mutableStateOf(isPortraitFull) }
    val activePortrait = if (allowModeSwitch) editingPortrait else isPortraitFull

    Column(modifier = modifier.fillMaxSize()) {
        // Header with reset button & close
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (activePortrait) "弹幕布局设置（竖屏独立区域）" else "弹幕布局与屏蔽设置",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { onConfigChange(DanmakuConfig.BALANCED) }) {
                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp), tint = BiliPink)
                Spacer(Modifier.width(2.dp))
                Text("默认", fontSize = 12.sp, color = BiliPink)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Close, contentDescription = "关闭")
            }
        }
        HorizontalDivider(thickness = 0.6.dp)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. One-tap Scene Presets
            Text("一键预设方案", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "极简防挡" to DanmakuConfig.MINIMAL,
                    "原版均衡" to DanmakuConfig.BALANCED,
                    "高能狂欢" to DanmakuConfig.CARNIVAL
                ).forEach { (label, preset) ->
                    val selected = config.areaPercent == preset.areaPercent &&
                        config.portraitAreaPercent == preset.portraitAreaPercent &&
                        config.density == preset.density &&
                        config.antiOverlap == preset.antiOverlap &&
                        config.allowTop == preset.allowTop &&
                        config.allowBottom == preset.allowBottom
                    FilterChip(
                        selected = selected,
                        onClick = {
                            // Keep user's blocked keywords intact when switching presets
                            onConfigChange(preset.copy(blockedKeywords = config.blockedKeywords))
                        },
                        label = { Text(label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp)

            // 2. Display Area (independent for Portrait vs Landscape!)
            if (allowModeSwitch) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !editingPortrait,
                        onClick = { editingPortrait = false },
                        label = { Text("常规 / 横屏布局", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                    FilterChip(
                        selected = editingPortrait,
                        onClick = { editingPortrait = true },
                        label = { Text("竖屏全屏布局", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                }
            }
            val activeArea = if (activePortrait) config.portraitAreaPercent else config.areaPercent
            LabeledSliderRow(
                title = if (activePortrait) "竖屏显示区域" else "横屏/常规显示区域",
                valueLabel = "${activeArea}%",
                value = activeArea.toFloat(),
                range = 15f..100f,
                onValueChange = { v ->
                    val pct = (v / 5f).roundToInt() * 5
                    onConfigChange(
                        if (activePortrait) config.copy(portraitAreaPercent = pct.coerceIn(15, 100))
                        else config.copy(areaPercent = pct.coerceIn(15, 100))
                    )
                }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(25 to "1/4屏", 35 to "顶部防挡", 55 to "半屏", 75 to "3/4屏", 100 to "全屏").forEach { (pct, lbl) ->
                    FilterChip(
                        selected = activeArea == pct,
                        onClick = {
                            onConfigChange(
                                if (activePortrait) config.copy(portraitAreaPercent = pct)
                                else config.copy(areaPercent = pct)
                            )
                        },
                        label = { Text(lbl, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                }
            }

            // 3. Top Margin Offset (dodge notch / top controls / faces!)
            val activeTopMargin = if (activePortrait) config.portraitTopMarginPercent else config.topMarginPercent
            val topRangeMax = if (activePortrait) 35f else 30f
            LabeledSliderRow(
                title = if (activePortrait) "竖屏顶部留白" else "顶部留白偏移",
                valueLabel = "${activeTopMargin}%",
                value = activeTopMargin.toFloat(),
                range = 0f..topRangeMax,
                onValueChange = { v ->
                    val pct = v.roundToInt()
                    onConfigChange(
                        if (activePortrait) config.copy(portraitTopMarginPercent = pct.coerceIn(0, 35))
                        else config.copy(topMarginPercent = pct.coerceIn(0, 30))
                    )
                }
            )

            // 4. Font Size, Speed, Alpha
            LabeledSliderRow(
                title = "弹幕字号",
                valueLabel = "${(config.fontScale * 100).roundToInt()}%",
                value = config.fontScale,
                range = 0.65f..1.55f,
                onValueChange = { v -> onConfigChange(config.copy(fontScale = ((v * 20f).roundToInt() / 20f).coerceIn(0.65f, 1.55f))) }
            )

            LabeledSliderRow(
                title = "滚动速度",
                valueLabel = "${String.format("%.1f", config.speedMultiplier)}x",
                value = config.speedMultiplier,
                range = 0.5f..1.8f,
                onValueChange = { v -> onConfigChange(config.copy(speedMultiplier = ((v * 10f).roundToInt() / 10f).coerceIn(0.5f, 1.8f))) }
            )

            LabeledSliderRow(
                title = "不透明度",
                valueLabel = "${(config.alpha * 100).roundToInt()}%",
                value = config.alpha,
                range = 0.2f..1.0f,
                onValueChange = { v -> onConfigChange(config.copy(alpha = ((v * 20f).roundToInt() / 20f).coerceIn(0.2f, 1.0f))) }
            )

            HorizontalDivider(thickness = 0.5.dp)

            // 5. Density & Text Style
            Text("同屏密度 / 行距", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DanmakuDensity.entries.forEach { d ->
                    FilterChip(
                        selected = config.density == d,
                        onClick = { onConfigChange(config.copy(density = d)) },
                        label = { Text(d.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                }
            }

            Text("文字描边样式", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DanmakuTextStyle.entries.forEach { st ->
                    FilterChip(
                        selected = config.textStyle == st,
                        onClick = { onConfigChange(config.copy(textStyle = st)) },
                        label = { Text(st.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp)

            // 6. Anti-overlap & Type Filtering
            Text("防重叠与类型屏蔽", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CompactSwitchRow("智能防重叠（拥挤时自动抽稀，永不叠字）", config.antiOverlap) {
                onConfigChange(config.copy(antiOverlap = it))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = config.allowScroll,
                    onClick = { onConfigChange(config.copy(allowScroll = !config.allowScroll)) },
                    label = { Text("滚动弹幕", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = BiliPink
                    )
                )
                FilterChip(
                    selected = config.allowTop,
                    onClick = { onConfigChange(config.copy(allowTop = !config.allowTop)) },
                    label = { Text("顶部弹幕", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = BiliPink
                    )
                )
                FilterChip(
                    selected = config.allowBottom,
                    onClick = { onConfigChange(config.copy(allowBottom = !config.allowBottom)) },
                    label = { Text("底部弹幕", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = BiliPink
                    )
                )
                FilterChip(
                    selected = config.allowColor,
                    onClick = { onConfigChange(config.copy(allowColor = !config.allowColor)) },
                    label = { Text("彩色弹幕", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = BiliPink
                    )
                )
            }

            // 7. Offline Keyword Filter
            OutlinedTextField(
                value = config.blockedKeywords,
                onValueChange = { onConfigChange(config.copy(blockedKeywords = it)) },
                label = { Text("离线屏蔽词（逗号或空格分隔）", fontSize = 12.sp) },
                placeholder = { Text("例如：剧透,打卡,第一", fontSize = 12.sp) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun LabeledSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = valueLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = BiliPink,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = BiliPink,
                activeTrackColor = BiliPink,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.height(30.dp)
        )
    }
}

@Composable
private fun CompactSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = BiliPink
            )
        )
    }
}
