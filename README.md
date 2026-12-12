# Nang AI Translate

**Dịch màn hình thời gian thực, 100 % trên thiết bị — miễn phí, không API, không máy chủ, không tài khoản.**

Real-time on-screen translation for Android that runs entirely on your phone.
No API keys, no subscriptions, no servers, no telemetry. Works offline.

---

## Tải APK

| | |
|---|---|
| **Tải trực tiếp** | **[⬇ NangAITranslate-1.0.0.apk](https://github.com/acc037387-afk/Nang-AI-Translate-/releases/download/v1.0.0/NangAITranslate-1.0.0.apk)** |
| **Trang phát hành** | [Releases · v1.0.0](https://github.com/acc037387-afk/Nang-AI-Translate-/releases/tag/v1.0.0) |
| **Kích thước** | 83.4 MB (đã bao gồm model OCR ngoại tuyến cho 5 hệ chữ) |
| **Yêu cầu** | Android 7.0 (API 24) trở lên · arm64-v8a / armeabi-v7a |
| **Chữ ký** | SHA-256 `5ac216bb9ce1a8c95312277eb0edd6aac6255951428838037737584f4600f8ee` |
| **Quyền** | Nút nổi · Trợ năng · (tuỳ chọn) Chụp màn hình |

Cài đặt: tải APK → mở → cho phép "Cài từ nguồn không xác định" → cài → mở app → bật 2 quyền được yêu cầu.

---

## Vì sao ứng dụng này khác

Hầu hết app dịch màn hình gửi ảnh chụp màn hình của bạn lên máy chủ của họ. Ứng dụng này
không làm vậy. Toàn bộ pipeline — đọc chữ, nhận diện ngôn ngữ, dịch — chạy trong tiến trình
của ứng dụng trên CPU/NPU của điện thoại. Sau khi cài model, bạn có thể bật chế độ máy bay và
mọi thứ vẫn hoạt động.

---

## Kiến trúc

```
┌──────────────────────────────────────────────────────────────────────┐
│  NGUỒN CHỮ (chọn nguồn nhanh nhất có sẵn)                            │
│                                                                      │
│  ① AccessibilityService  ── đọc thẳng cây view, ~5–25 ms, 0 % pin    │
│     • chính xác tuyệt đối, có bounding box từng dòng                 │
│     • dùng được cho app native, Flutter, React Native, WebView       │
│                                                                      │
│  ② MediaProjection + ML Kit OCR ── ~120–250 ms, dự phòng             │
│     • cho game, video, canvas, app không chia sẻ text                 │
│     • FrameDiffer (dHash 64-bit) bỏ qua khung hình không đổi         │
└───────────────────────────────┬──────────────────────────────────────┘
                                ▼
┌──────────────────────────────────────────────────────────────────────┐
│  LÀM SẠCH & GOM DÒNG                                                 │
│  • gộp các fragment cùng dòng theo hình học → câu hoàn chỉnh          │
│  • join thông minh: không chèn space giữa chữ CJK                    │
│  • bỏ node mật khẩu, node vô hình, chính app của mình                │
└───────────────────────────────┬──────────────────────────────────────┘
                                ▼
┌──────────────────────────────────────────────────────────────────────┐
│  DỊCH (3 chế độ)                                                     │
│                                                                      │
│  ⚡ FAST    ML Kit NMT, model bundled trên máy, 40–120 ms/màn hình    │
│  ✨ HYBRID  NMT hiện ngay → Gemma 3 270M tinh chỉnh câu dài           │
│  🧠 SMART   chỉ Gemma 3 270M qua MediaPipe LLM Inference             │
│                                                                      │
│  + TranslationCache 2 tầng (LRU RAM + file) → hit = 0,02 ms          │
│  + LanguageIdentification để tự nhận diện ngôn ngữ nguồn             │
└───────────────────────────────┬──────────────────────────────────────┘
                                ▼
┌──────────────────────────────────────────────────────────────────────┐
│  HIỂN THỊ (overlay window, vẽ 1 pass bằng Canvas)                    │
│  • INLINE: đè bản dịch lên đúng vị trí chữ gốc                       │
│  • CARD:   thẻ nổi, chọn được trên/giữa/dưới                         │
│  • StaticLayout cache, auto-fit cỡ chữ theo khung                    │
└──────────────────────────────────────────────────────────────────────┘
```

### Công nghệ đã chọn và lý do

| Thành phần | Lựa chọn | Lý do |
|---|---|---|
| OCR | **ML Kit Text Recognition v2 (bundled)** | Chạy offline, không cần Google Play Services, không cần API key, model nằm sẵn trong APK. Hỗ trợ Latin (Việt/Anh), Trung, Nhật, Hàn. |
| Dịch nhanh | **ML Kit On-device Translation** | NMT thật (không phải từ điển), ~30 MB/ngôn ngữ, tải 1 lần rồi offline, độ trễ 40–120 ms cho cả màn hình. |
| Dịch theo ngữ cảnh | **Gemma 3 270M IT (int8) + MediaPipe LLM Inference** | Runtime mã nguồn mở (Apache-2.0), model mở, chạy hoàn toàn trên máy. 270M là điểm cân bằng tốt nhất giữa chất lượng và RAM: ~350 MB RAM, không làm máy nóng. |
| Nhận diện ngôn ngữ | **ML Kit Language Identification** | Nhỏ, nhanh, offline. |
| UI | **Jetpack Compose (Material 3)** | Khai báo, không phình APK. |
| Overlay | **WindowManager + Canvas thuần** | Không inflate layout mỗi frame → không tụt FPS. |

---

## Tối ưu hiệu năng

Đây là phần được đầu tư nhiều nhất, vì "dịch màn hình" rất dễ biến thành app làm máy giật.

**Không chụp màn hình khi không cần.** Đường đi mặc định là AccessibilityService: đọc cây view
tốn vài mili-giây và không đụng tới GPU. OCR chỉ chạy khi app kia thực sự không chia sẻ text.

**Đo mức thiết bị rồi tự điều chỉnh.** `DeviceProfile` đọc RAM, số nhân, `isLowRamDevice` và
`memoryClass` để chọn một trong ba mức:

| | LOW (≤ 2 GB) | MID | HIGH (≥ 6 GB, 8 nhân) |
|---|---|---|---|
| Độ phân giải OCR | 900 px | 1280 px | 1600 px |
| Luồng dịch song song | 1 | 2 | 4 |
| Debounce tự động | 1100 ms | 650 ms | 420 ms |
| Khối chữ / lần | 18 | 30 | 44 |
| Dùng LLM | ✗ | ✓ | ✓ |

**Governor theo nhiệt độ và pin.** `PerfGovernor` lắng nghe `ACTION_BATTERY_CHANGED` và
`PowerManager.OnThermalStatusChangedListener`. Máy nóng (≥ MODERATE) hoặc pin ≤ 15 % không sạc
→ tự tụt xuống mức LOW, tắt LLM. Người dùng vẫn có thể ghim mức bằng tay.

**FrameDiffer.** Trước khi OCR, khung hình được thu về 48×48 và băm thành 64 bit; nếu khoảng
cách Hamming < 3 (nhấp nháy con trỏ, đồng hồ) thì bỏ qua. Chi phí ~1,5 ms thay vì ~200 ms.

**Cache hai tầng.** Menu, nút bấm, bong bóng chat lặp lại liên tục. Hit trong RAM ~0,02 ms;
hit trên đĩa ~1 ms. Đây là thứ tạo cảm giác "tức thì" trong sử dụng thật.

**Giải phóng RAM.** LLM tự `close()` sau 90 giây không dùng và ngay khi `onTrimMemory(RUNNING_LOW)`.
Bong bóng và lớp phủ được vẽ bằng một `onDraw` duy nhất, không có view con.

**Không giữ wake lock, không alarm, không dịch vụ nền định kỳ.** Khi tắt nút nổi, service dừng hẳn.

---

## Tương thích

* Android 7.0 → 15 (API 24 → 35), `targetSdk 34`.
* ARM 32-bit và 64-bit. Không cần Google Play Services (model OCR bundled).
* Xử lý riêng cho Android 13+ (notification permission), Android 14
  (`FOREGROUND_SERVICE_MEDIA_PROJECTION`, `specialUse`, đăng ký `MediaProjection.Callback`
  trước khi tạo VirtualDisplay), và thay đổi kích thước khi xoay màn hình.
* Không dùng API bị giới hạn trên ROM Trung Quốc (MIUI/ColorOS/EMUI): chỉ cần bật
  "Hiển thị trên ứng dụng khác" và "Trợ năng" — cả hai đều có sẵn trên mọi ROM.

---

## Quyền riêng tư

* Không có máy chủ. Không có endpoint nào nhận nội dung bạn dịch.
* Không analytics, không crash reporting, không quảng cáo, không SDK bên thứ ba ngoài ML Kit/MediaPipe.
* `allowBackup=false`, `dataExtractionRules` loại trừ toàn bộ dữ liệu ứng dụng.
* Internet **chỉ** dùng để tải gói ngôn ngữ ML Kit và (tuỳ chọn) model Gemma. Sau đó có thể tắt mạng vĩnh viễn.
* AccessibilityService bỏ qua mọi node `isPassword`, bỏ qua cửa sổ bàn phím, và bỏ qua chính ứng dụng này.

---

## Tự build

```bash
# Yêu cầu: JDK 17, Android SDK 34, Gradle 8.7
export ANDROID_HOME=/path/to/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew :app:assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

Keystore phát hành nằm ở `keystore/nang-release.jks` (mật khẩu `nangtranslate`) để bản build
cộng đồng có cùng chữ ký và cập nhật được lên nhau. **Đây là khoá công khai cho bản open-source;
đừng dùng nó cho bản phát hành lên Google Play.**

---

## Cấu trúc mã nguồn

```
app/src/main/java/com/nang/aitranslate/
├── NangApp.kt                     # Application + service locator
├── core/
│   ├── DeviceProfile.kt           # phân mức thiết bị → ngân sách tài nguyên
│   ├── PerfGovernor.kt            # pin / nhiệt độ / tiết kiệm pin → hạ mức
│   └── Notifications.kt
├── capture/
│   ├── TextBlock.kt               # model dữ liệu + tiện ích văn bản
│   ├── AccessibilityTextSource.kt # đọc cây view, gom dòng
│   ├── OcrEngine.kt               # ML Kit OCR đa hệ chữ
│   ├── ScreenCaptureService.kt    # MediaProjection → ImageReader
│   └── FrameDiffer.kt             # dHash bỏ khung hình trùng
├── translate/
│   ├── TranslationEngine.kt       # interface
│   ├── NmtEngine.kt               # ML Kit NMT
│   ├── LlmEngine.kt               # Gemma 3 270M qua MediaPipe
│   ├── ModelDownloader.kt         # tải model 1 lần, có resume
│   ├── TranslationCache.kt        # LRU + đĩa
│   ├── TranslationPipeline.kt     # điều phối, hybrid refine
│   └── Languages.kt               # 56 ngôn ngữ
├── overlay/
│   ├── OverlayService.kt          # foreground service, bong bóng, menu
│   ├── BubbleView.kt              # nút nổi vẽ tay
│   └── TranslationLayerView.kt    # lớp phủ bản dịch
├── service/
│   ├── TranslateAccessibilityService.kt
│   └── QuickTileService.kt        # tile trong Quick Settings
└── ui/
    ├── MainActivity.kt
    ├── HomeScreen.kt
    └── Theme.kt
```

---

## Giấy phép

Mã nguồn: MIT.
ML Kit và MediaPipe: theo giấy phép của Google (Apache-2.0 / điều khoản ML Kit).
Gemma 3: theo Gemma Terms of Use.
