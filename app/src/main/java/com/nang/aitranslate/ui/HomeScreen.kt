package com.nang.aitranslate.ui

import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nang.aitranslate.BuildConfig
import com.nang.aitranslate.NangApp
import com.nang.aitranslate.capture.ScreenCaptureService
import com.nang.aitranslate.core.PerfTier
import com.nang.aitranslate.data.CardAnchor
import com.nang.aitranslate.data.EngineMode
import com.nang.aitranslate.data.OverlayStyle
import com.nang.aitranslate.data.Settings
import com.nang.aitranslate.overlay.OverlayService
import com.nang.aitranslate.service.TranslateAccessibilityService
import com.nang.aitranslate.translate.Languages
import com.nang.aitranslate.translate.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    settings: Settings,
    onUpdate: ((Settings) -> Settings) -> Unit,
    onRequestProjection: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlayPermission: () -> Unit,
    onToggleBubble: (Boolean) -> Unit,
    onStopCapture: () -> Unit,
) {
    val ctx = LocalContext.current
    val app = NangApp.instance
    val scope = rememberCoroutineScope()

    var overlayGranted by remember { mutableStateOf(AndroidSettings.canDrawOverlays(ctx)) }
    var accessibilityOn by remember { mutableStateOf(TranslateAccessibilityService.isEnabledInSettings(ctx)) }
    var captureOn by remember { mutableStateOf(ScreenCaptureService.isRunning()) }
    var bubbleOn by remember { mutableStateOf(OverlayService.running) }
    var llmPresent by remember { mutableStateOf(ModelDownloader.isModelPresent(ctx)) }
    var llmSize by remember { mutableStateOf(ModelDownloader.modelSizeBytes(ctx)) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    val status by OverlayService.status.collectAsStateWithLifecycle()
    val latency by OverlayService.lastLatency.collectAsStateWithLifecycle()
    val profile by app.governor.profile.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        while (true) {
            overlayGranted = AndroidSettings.canDrawOverlays(ctx)
            accessibilityOn = TranslateAccessibilityService.isEnabledInSettings(ctx)
            captureOn = ScreenCaptureService.isRunning()
            bubbleOn = OverlayService.running
            delay(900)
        }
    }

    var pickerTarget by remember { mutableStateOf(false) }
    var pickerSource by remember { mutableStateOf(false) }

    if (pickerTarget) {
        LanguagePickerDialog(
            title = "Dịch sang",
            includeAuto = false,
            selected = settings.targetLang,
            onDismiss = { pickerTarget = false },
            onPick = { code -> onUpdate { it.copy(targetLang = code) }; pickerTarget = false },
        )
    }
    if (pickerSource) {
        LanguagePickerDialog(
            title = "Ngôn ngữ nguồn",
            includeAuto = true,
            selected = settings.sourceLang,
            onDismiss = { pickerSource = false },
            onPick = { code -> onUpdate { it.copy(sourceLang = code) }; pickerSource = false },
        )
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
        ) {
            Spacer(Modifier.height(28.dp))
            Header(profile.tier)
            Spacer(Modifier.height(18.dp))

            // ---------------- language pair ----------------
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LanguageChip(
                        label = if (settings.sourceLang == "auto") "🌐 Tự động"
                        else "${Languages.get(settings.sourceLang)?.flag ?: ""} ${Languages.get(settings.sourceLang)?.native ?: settings.sourceLang}",
                        caption = "Nguồn",
                        modifier = Modifier.weight(1f),
                        onClick = { pickerSource = true },
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                val s = settings.sourceLang
                                val t = settings.targetLang
                                if (s != "auto") onUpdate { it.copy(sourceLang = t, targetLang = s) }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, null, tint = NangPink, modifier = Modifier.size(22.dp))
                    }
                    LanguageChip(
                        label = "${Languages.get(settings.targetLang)?.flag ?: ""} ${Languages.get(settings.targetLang)?.native ?: settings.targetLang}",
                        caption = "Đích",
                        modifier = Modifier.weight(1f),
                        onClick = { pickerTarget = true },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---------------- big toggle ----------------
            val ready = overlayGranted
            Button(
                onClick = {
                    if (!overlayGranted) { onOpenOverlayPermission(); return@Button }
                    onToggleBubble(!bubbleOn)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (bubbleOn) NangRose else NangPink,
                    contentColor = if (bubbleOn) Color(0xFF4A1026) else Color(0xFF3A0018),
                ),
            ) {
                Icon(
                    if (bubbleOn) Icons.Rounded.CheckCircle else Icons.Rounded.Translate,
                    null,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (bubbleOn) "Đang bật — chạm để tắt"
                    else if (!ready) "Cấp quyền nổi trên ứng dụng khác"
                    else "Bật nút dịch nổi",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (status != null) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = NangRose,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(status!!, color = NangMuted, fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(18.dp))

            // ---------------- permissions / sources ----------------
            SectionTitle("Nguồn đọc màn hình")
            Card {
                StatusRow(
                    icon = Icons.Rounded.Visibility,
                    title = "Đọc trực tiếp từ ứng dụng",
                    subtitle = if (accessibilityOn)
                        "Đang bật · nhanh nhất, không cần chụp màn hình"
                    else "Chưa bật · bật để dịch tức thì, tốn 0% pin cho OCR",
                    ok = accessibilityOn,
                    actionLabel = if (accessibilityOn) "Mở" else "Bật",
                    onAction = onOpenAccessibility,
                )
                Spacer(Modifier.height(10.dp))
                StatusRow(
                    icon = Icons.Rounded.PhotoCamera,
                    title = "Chụp màn hình + OCR",
                    subtitle = if (captureOn)
                        "Đang chạy · dùng cho game, video, ứng dụng vẽ bằng canvas"
                    else "Tắt · dự phòng khi ứng dụng không chia sẻ chữ",
                    ok = captureOn,
                    actionLabel = if (captureOn) "Tắt" else "Bật",
                    onAction = { if (captureOn) onStopCapture() else onRequestProjection() },
                )
                Spacer(Modifier.height(10.dp))
                StatusRow(
                    icon = Icons.Rounded.Layers,
                    title = "Nút nổi trên màn hình",
                    subtitle = if (overlayGranted) "Đã cấp quyền" else "Cần quyền \"Hiển thị trên ứng dụng khác\"",
                    ok = overlayGranted,
                    actionLabel = if (overlayGranted) "OK" else "Cấp",
                    onAction = { if (!overlayGranted) onOpenOverlayPermission() },
                )
            }

            Spacer(Modifier.height(18.dp))

            // ---------------- engine ----------------
            SectionTitle("Bộ máy dịch")
            Card {
                Segmented(
                    options = listOf(
                        EngineMode.FAST to "⚡ Nhanh",
                        EngineMode.HYBRID to "✨ Kết hợp",
                        EngineMode.SMART to "🧠 AI",
                    ),
                    selected = settings.engineMode,
                    onSelect = { mode -> onUpdate { it.copy(engineMode = mode) } },
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    when (settings.engineMode) {
                        EngineMode.FAST -> "Dịch máy nơ-ron ngay trên máy. Toàn màn hình trong ~50–120 ms, nhẹ pin nhất."
                        EngineMode.HYBRID -> "Hiện bản dịch tức thì bằng NMT, sau đó AI ngoại tuyến tinh chỉnh lại những câu dài để đúng thành ngữ, tiếng lóng và ngữ cảnh."
                        EngineMode.SMART -> "Chỉ dùng AI ngoại tuyến (Gemma 3 270M). Chậm hơn nhưng hiểu ngữ cảnh tốt nhất."
                    },
                    color = NangMuted, fontSize = 12.sp, lineHeight = 17.sp,
                )
                if (settings.engineMode != EngineMode.FAST && !llmPresent) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Chưa cài mô hình AI ngoại tuyến — ứng dụng sẽ tự dùng NMT cho tới khi bạn tải mô hình.",
                        color = NangWarn, fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = NangRose, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Mô hình AI ngoại tuyến (Gemma 3 270M)", color = NangText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            if (llmPresent) "Đã cài · ${"%.0f".format(llmSize / 1024f / 1024f)} MB · chạy 100% trên máy"
                            else "Tuỳ chọn · ~270 MB · tải một lần, dùng mãi mãi không cần mạng",
                            color = NangMuted, fontSize = 11.sp,
                        )
                    }
                    if (downloadProgress == null) {
                        TextButton(onClick = {
                            if (llmPresent) {
                                scope.launch {
                                    withContext(Dispatchers.IO) { ModelDownloader.deleteModel(ctx) }
                                    llmPresent = false; llmSize = 0
                                }
                            } else {
                                downloadError = null
                                scope.launch {
                                    downloadProgress = 0f
                                    runCatching {
                                        ModelDownloader.download(ctx) { p ->
                                            downloadProgress = if (p < 0) null else p
                                        }
                                    }.onSuccess {
                                        llmPresent = true
                                        llmSize = ModelDownloader.modelSizeBytes(ctx)
                                    }.onFailure {
                                        downloadError = it.message ?: "Tải thất bại"
                                    }
                                    downloadProgress = null
                                }
                            }
                        }) {
                            Text(if (llmPresent) "Xoá" else "Tải", color = NangPink, fontSize = 13.sp)
                        }
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NangRose)
                    }
                }
                downloadProgress?.let { p ->
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = NangRose,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("${(p * 100).toInt()}%", color = NangMuted, fontSize = 11.sp)
                }
                downloadError?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = NangDanger, fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(18.dp))

            // ---------------- overlay style ----------------
            SectionTitle("Hiển thị bản dịch")
            Card {
                Segmented(
                    options = listOf(
                        OverlayStyle.INLINE to "🖼 Đè lên chữ gốc",
                        OverlayStyle.CARD to "🃏 Thẻ nổi",
                    ),
                    selected = settings.overlayStyle,
                    onSelect = { st -> onUpdate { it.copy(overlayStyle = st) } },
                )
                if (settings.overlayStyle == OverlayStyle.CARD) {
                    Spacer(Modifier.height(10.dp))
                    Segmented(
                        options = listOf(
                            CardAnchor.TOP to "Trên",
                            CardAnchor.CENTER to "Giữa",
                            CardAnchor.BOTTOM to "Dưới",
                        ),
                        selected = settings.cardAnchor,
                        onSelect = { a -> onUpdate { it.copy(cardAnchor = a) } },
                    )
                }
                Spacer(Modifier.height(14.dp))
                SliderRow(
                    label = "Độ mờ nền",
                    value = settings.overlayOpacity.toFloat(),
                    range = 40f..100f,
                    suffix = "%",
                    onChange = { v -> onUpdate { it.copy(overlayOpacity = v.toInt()) } },
                )
                SliderRow(
                    label = "Cỡ chữ bản dịch",
                    value = settings.textScale.toFloat(),
                    range = 70f..150f,
                    suffix = "%",
                    onChange = { v -> onUpdate { it.copy(textScale = v.toInt()) } },
                )
                SliderRow(
                    label = "Kích thước nút nổi",
                    value = settings.bubbleSizeDp.toFloat(),
                    range = 40f..76f,
                    suffix = "dp",
                    onChange = { v -> onUpdate { it.copy(bubbleSizeDp = v.toInt()) } },
                )
                Spacer(Modifier.height(6.dp))
                ToggleRow(
                    title = "Tự động dịch khi màn hình thay đổi",
                    subtitle = "Tốn thêm pin · tắt nếu máy yếu",
                    checked = settings.autoTranslate,
                    onChange = { v -> onUpdate { it.copy(autoTranslate = v) } },
                )
                ToggleRow(
                    title = "Hiện cả chữ gốc",
                    subtitle = "Chỉ áp dụng cho kiểu thẻ nổi",
                    checked = settings.showOriginal,
                    onChange = { v -> onUpdate { it.copy(showOriginal = v) } },
                )
                ToggleRow(
                    title = "Rung phản hồi",
                    checked = settings.hapticFeedback,
                    onChange = { v -> onUpdate { it.copy(hapticFeedback = v) } },
                )
            }

            Spacer(Modifier.height(18.dp))

            // ---------------- performance ----------------
            SectionTitle("Hiệu năng")
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, null, tint = NangPink, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Thiết bị: ${profile.totalRamMb / 1024} GB RAM · ${profile.cores} nhân · " +
                            "mức ${when (profile.tier) { PerfTier.LOW -> "tiết kiệm"; PerfTier.MID -> "cân bằng"; PerfTier.HIGH -> "cao" }}",
                        color = NangMuted, fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Segmented(
                    options = listOf(
                        "auto" to "Tự động",
                        "LOW" to "Tiết kiệm",
                        "MID" to "Cân bằng",
                        "HIGH" to "Tối đa",
                    ),
                    selected = settings.perfOverride,
                    onSelect = { v ->
                        onUpdate { it.copy(perfOverride = v) }
                        app.governor.setOverride(
                            when (v) { "LOW" -> PerfTier.LOW; "MID" -> PerfTier.MID; "HIGH" -> PerfTier.HIGH; else -> null }
                        )
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Giới hạn hiện tại: ${profile.maxConcurrentTranslations} luồng dịch · " +
                        "OCR ≤ ${"%.1f".format(profile.maxOcrPixels / 1_000_000f)} MP · " +
                        "${profile.maxBlocks} khối/lần",
                    color = NangMuted, fontSize = 11.sp,
                )
            }

            Spacer(Modifier.height(18.dp))

            // ---------------- test ----------------
            TestTranslateCard(settings)

            Spacer(Modifier.height(18.dp))

            // ---------------- privacy ----------------
            Card {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.Lock, null, tint = NangRose, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Riêng tư tuyệt đối", color = NangText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Mọi bước nhận diện và dịch đều chạy trong máy bạn. Ứng dụng không có máy chủ, " +
                                "không tài khoản, không thu thập nội dung bạn dịch. Internet chỉ dùng để tải gói " +
                                "ngôn ngữ và mô hình AI, sau đó có thể tắt mạng hoàn toàn.",
                            color = NangMuted, fontSize = 11.sp, lineHeight = 16.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Nang AI Translate ${BuildConfig.VERSION_NAME} · ${if (latency > 0) "lần dịch gần nhất ${latency} ms" else "sẵn sàng"}",
                color = NangMuted, fontSize = 10.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

// --------------------------------------------------------------------- pieces

@Composable
private fun Header(tier: PerfTier) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            listOf(Color(0xFFFF6FAE), Color(0xFF7A2E55))
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("文", color = NangPink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Nang AI Translate", style = MaterialTheme.typography.headlineSmall, color = NangText)
                Text(
                    "Dịch màn hình thời gian thực · 100% trên máy",
                    color = NangMuted, fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        color = NangMuted,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(NangSurface)
            .border(1.dp, Color(0xFF4A2A3E), RoundedCornerShape(20.dp))
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun StatusRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ok: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (ok) NangRose else NangMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = NangText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = NangMuted, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (ok) Color(0xFF3A2033) else Color(0xFF2A1724))
                .clickable { onAction() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Text(actionLabel, color = if (ok) NangRose else NangPink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun LanguageChip(label: String, caption: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(caption, color = NangMuted, fontSize = 10.sp)
        Spacer(Modifier.height(2.dp))
        Text(label, color = NangText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun <T> Segmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF22131E))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (active) NangPink else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (active) Color.White else NangMuted,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    suffix: String,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Row {
            Text(label, color = NangText, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${value.toInt()}$suffix", color = NangMuted, fontSize = 12.sp)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.height(28.dp),
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = NangText, fontSize = 13.sp)
            if (subtitle != null) Text(subtitle, color = NangMuted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LanguagePickerDialog(
    title: String,
    includeAuto: Boolean,
    selected: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val list = remember(includeAuto) {
        if (includeAuto) listOf(Languages.autoDetect) + Languages.all else Languages.all
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
        title = { Text(title, color = NangText) },
        containerColor = NangSurface,
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(list, key = { it.code }) { lang ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (lang.code == selected) Color(0xFF5C1F3C) else Color.Transparent)
                            .clickable { onPick(lang.code) }
                            .padding(horizontal = 10.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(lang.flag, fontSize = 16.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(lang.native, color = NangText, fontSize = 14.sp)
                            Text(lang.vi, color = NangMuted, fontSize = 10.sp)
                        }
                        if (lang.code == selected) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = NangRose, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun TestTranslateCard(settings: Settings) {
    val app = NangApp.instance
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    SectionTitle("Dịch thử")
    Card {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Nhập hoặc dán văn bản…", color = NangMuted, fontSize = 13.sp) },
            minLines = 2,
            maxLines = 6,
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    if (input.isBlank()) return@Button
                    busy = true; error = null
                    scope.launch {
                        runCatching {
                            app.pipeline.translateText(
                                input,
                                settings.sourceLang,
                                settings.targetLang,
                                settings.engineMode,
                                allowLlm = settings.llmEnabled,
                            )
                        }.onSuccess { output = it }
                            .onFailure { error = it.message ?: "Lỗi" }
                        busy = false
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NangPink),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Icon(Icons.Rounded.Bolt, null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("Dịch", fontSize = 13.sp)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                "${Languages.get(settings.sourceLang)?.native ?: "Tự động"} → ${Languages.get(settings.targetLang)?.native ?: ""}",
                color = NangMuted, fontSize = 11.sp,
            )
        }
        if (output.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF22131E))
                    .padding(12.dp),
            ) {
                Text(output, color = NangRose, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = NangDanger, fontSize = 11.sp)
        }
    }
}
