# Nang AI Translate

**Dịch màn hình thời gian thực, 100 % trên thiết bị — miễn phí, không API, không máy chủ, không tài khoản.**

Real-time on-screen translation for Android that runs entirely on your phone.
No API keys, no subscriptions, no servers, no telemetry. Works offline.

---

## Tải APK

| | |
|---|---|
| **Tải trực tiếp** | **[⬇ NangAITranslate-1.7.2.apk](https://github.com/acc037387-afk/Nang-AI-Translate-/releases/download/v1.7.2/NangAITranslate-1.7.2.apk)** |
| **Trang phát hành** | [Releases · v1.7.2](https://github.com/acc037387-afk/Nang-AI-Translate-/releases/tag/v1.7.2) |
| **Phiên bản** | 1.7.2 (versionCode 12) — **Hết chữ gốc lộ ra dưới bản dịch** |
| **Kích thước** | 84.0 MB (đã bao gồm model OCR ngoại tuyến cho 5 hệ chữ) |
| **Yêu cầu** | Android 7.0 (API 24) trở lên · arm64-v8a / armeabi-v7a |
| **Chữ ký** | SHA-256 `d14189dc05e51681546b418aa307be19027ee1406aa3a1899068fec4b4e60db4` |
| **Quyền** | Nút nổi · Trợ năng · (tuỳ chọn) Chụp màn hình |

Cài đặt: tải APK → mở → cho phép "Cài từ nguồn không xác định" → cài → mở app → bật 2 quyền được yêu cầu.

---

## Vì sao ứng dụng này khác

Hầu hết app dịch màn hình gửi ảnh chụp màn hình của bạn lên máy chủ của họ. Ứng dụng này
không làm vậy. Toàn bộ pipeline — đọc chữ, nhận diện ngôn ngữ, dịch — chạy trong tiến trình
của ứng dụng trên CPU/NPU của điện thoại. Sau khi cài model, bạn có thể bật chế độ máy bay và
mọi thứ vẫn hoạt động.

---

## Nhật ký thay đổi

### v1.7.2 — Hết chữ gốc lộ ra dưới bản dịch

Bản này sửa đúng cái mày chụp ảnh gửi: **chữ tiếng Anh vẫn còn nằm dưới, chữ tiếng Việt
đè lên trên, và cái hộp nền thì lệch màu với trang.**

**1. Chữ gốc không bị xoá hết — vì vùng xoá bị cắt bởi khối bên dưới**

`limitBottom` là "đỉnh của khối kế tiếp, trừ 1.5 dp". Nhưng hai khối OCR trong cùng một cột
**có thể chồng lên nhau theo chiều dọc** — chuyện này xảy ra liên tục khi ML Kit tách một
đoạn văn thành nhiều dòng. Khi đó `limitBottom` nằm **phía trên** đáy của chính khối đang vẽ.

Và vùng xoá thì dùng chính `limitBottom` đó để cắt đáy:

```kotlin
val b = min(max(p.src.bottom, p.bottom) + bleed, p.limitBottom)
```

Nên phần đuôi của mỗi dòng tiếng Anh **không bao giờ được xoá**. Bản dịch nằm trên, tiếng Anh
lòi ra dưới. Đó chính xác là "chữ dịch trùng chữ gốc".

Sửa: vùng xoá có biên riêng là `eraseBottom = max(đáy khối gốc, đáy panel) + 2.5 dp`, **không
bao giờ bị cắt bởi khối bên dưới**. Panel thì vẫn được phép co lại cho vừa chỗ — nhưng chữ gốc
thì luôn bị xoá hết. Và `limitBottom` giờ không bao giờ nằm trên đáy khối gốc.

**2. Hộp nền trắng trên trang kem — ngưỡng so màu quá chặt**

Trang này nền kem `#FDF8F2`, còn hộp vẽ ra là trắng `#FFFFFF`. Chênh lệch kênh xanh là **13**.
Ngưỡng cũ là **10**, nên phép so "màu này có phải màu trang không" trả về **không** → vẽ nguyên
một tấm trắng lên trang kem. Đó là cái hộp mày thấy.

Nới lên **22** (vẫn đủ chặt để không làm bẹt một tấm card màu hay banner tối về màu trang).

**3. Bỏ hẳn việc vẽ chữ gốc bên trong panel**

`drawInline` có vẽ chữ gốc màu xám (alpha 105) ở `p.bottom - ol.height`, tức là **cùng chỗ**
với bản dịch. Hễ bản dịch lấp đầy panel — gần như mọi lúc — là hai thứ chữ nằm chồng lên nhau.
Đã bỏ. Ở chế độ INLINE, bản dịch **thay thế** chữ gốc; đó là toàn bộ mục đích của chế độ này.

Kéo theo: khoảng giữ chỗ cho chữ gốc (`origH`) giờ là khoảng trống chết, làm panel cao vô ích
rồi ép chữ nhỏ lại. Đã bỏ luôn.

---

**Tải về:** `NangAITranslate-1.7.2.apk` · versionCode 12 · 84 MB
**SHA-256:** `d14189dc05e51681546b418aa307be19027ee1406aa3a1899068fec4b4e60db4`

### v1.7.1 — Sửa theo số đo, không sửa mò

Bản này không thêm tính năng gì. Nó chỉ sửa ba con số trong phần vẽ chữ, và một bảng
từ điển đang tự bóp méo tiếng Việt. Mọi con số dưới đây đều đo được, không phải phỏng đoán.

**1. Chữ luôn nhỏ hơn bản gốc 10% — đã sửa**

Một dòng chữ trong `StaticLayout` với `setLineSpacing(0f, 1.16f)` cao đúng **1.357 lần**
cỡ chữ. Nghĩa là muốn lấy lại cỡ chữ gốc từ chiều cao dòng, phải chia cho 1.357, tức nhân
**0.737**. Code cũ nhân **0.66** → mọi bản dịch nhỏ hơn chữ nó thay thế đúng 10%.

Đo trên màn 1080×2400 @2.75x, khối có chiều cao dòng 14.5 dp:

| | cỡ chữ render |
|---|---|
| code cũ (0.66) | 9.6 dp |
| code mới (0.737) | **10.7 dp** ← đúng bằng chữ gốc |

**2. Chữ nhỏ bị phình lên rồi bị cắt — đã sửa**

"Sàn cỡ chữ 9.5 dp" không phải là sàn, nó là **mục tiêu**. Bất kỳ chữ nào nhỏ hơn 9.5 dp
đều bị kéo lên 9.5 dp, rồi không còn vừa khung của chính nó nên bị cắt cụt.

Đo được: một caption cao 26 px là chữ **6.0 dp**, bị ép lên 9.5 dp → **cao hơn 36%** so với
khung. Đó chính là "chữ nhỏ không đọc được".

Sàn hạ xuống **6.0 dp** và không còn ép chữ nhỏ phình lên nữa. Chữ nhỏ giờ vẽ đúng cỡ
của nó — tức là đọc được y như đọc chính trang gốc.

**3. Panel bị cắt chữ: 2 → 0**

Mô phỏng lại toàn bộ `layoutPass()` bằng Python với font metrics thật (DejaVuSans qua PIL),
chạy 4 kịch bản (bài báo dày đặc, danh sách cài đặt, hai cột + bảng, caption 11 px):

| kịch bản | cỡ chữ cũ (dp) | cỡ chữ mới (dp) | panel bị cắt |
|---|---|---|---|
| bài báo dày đặc | 9.5, 9.5, 9.5, 9.5, 9.5, 11.0 | 6.0, 6.0, 9.1, 9.1, 9.1, 12.3 | 2 → **0** |
| danh sách cài đặt | 9.6 × 15 | 10.7 × 15 | 0 → **0** |
| hai cột + bảng | 9.5 × 9 | 9.1 × 9 | 0 → **0** |
| caption 11 px | 9.5 × 14 | 7.0 × 14 | 0 → **0** |

Trước: **23/38 panel bị ghim ở sàn 9.5 dp**, nghĩa là một caption 6 dp và một tiêu đề 14 dp
vẽ ra **cùng một cỡ**. Sau: không panel nào bị ghim, và cỡ chữ giờ thay đổi theo đúng
phân cấp của trang.

**4. Không gian cho bản dịch: 2.4× → 3.2×**

Tiếng Việt dài hơn tiếng Anh 15–25%. Khối tiếng Anh 2 dòng dịch ra tiếng Việt cần dòng thứ
ba, mà trước đây chỉ được cấp 2.4 lần chiều cao gốc nên phải thu chữ nhỏ lại cho vừa.
Nới lên 3.2 lần.

**5. Bảng "sửa lỗi tiếng Việt" đang tự tạo lỗi mới — đã xoá 7 luật**

`Terminology.VI_FIXES` có những luật như:

```
"xâm lược"                  → "xâm nhập"
"triệu tập"                 → "đi kèm"
"một chút ổn định"          → "ổn định"
"tỷ lệ khung hình thực tế"  → "tốc độ khung hình thực tế"
"sửa chữa thông qua"        → "tinh chỉnh thông qua"
```

Vế trái của **tất cả** những luật này đều là tiếng Việt đúng, có nghĩa riêng: *xâm lược* là
invasion, *triệu tập* là to summon. Chúng được thêm vào để vá đúng một trang web, nhưng lại
chạy trên **mọi** màn hình — hễ gặp chữ "triệu tập" là đổi thành "đi kèm", kể cả khi câu
gốc nói về việc triệu tập một cuộc họp.

Đã xoá 7 luật đó. Luật còn lại chỉ thuộc hai loại an toàn:

- **Không phải từ tiếng Việt**: `gamé`, `operatés`, `pécording`, `smoothnsss`, `nốt cổ chai`,
  `hen chơi`, `cột (ôi`, `thông đố`, `độc khung kết`, `pendơer`, `vulkơn`. Không ai viết ra
  những chuỗi này, nên thay đi chỉ có lợi.
- **Tiếng Anh lọt vào câu Việt**: `operates`, `timestamps`. Dịch chúng ra là đúng.

Quy tắc từ giờ: **một luật chỉ được nằm trong bảng nếu vế trái của nó không phải tiếng Việt
đúng.**

---

**Tải về:** `NangAITranslate-1.7.1.apk` · versionCode 11 · 84 MB
**SHA-256:** `67d2a21fdbfd28322903f5d3d9ebbce2148ffd5fb60a3c74fcf6ac3cf59c40ae`

### v1.7.0 — Đọc chữ và dịch làm lại từ gốc

Bản này không phải chỉnh màu hay chỉnh khung. Toàn bộ đường đi của chữ — từ lúc chụp màn hình, qua bộ đọc chữ, qua bộ dịch, tới lúc vẽ lên màn hình — đã được làm lại. Mỗi thay đổi dưới đây đều xuất phát từ một dòng code cụ thể đọc sai, không phải phỏng đoán.

### Đọc chữ (OCR)

**1. Ảnh bị thu nhỏ quá tay — đây là lỗi nặng nhất.**
Code cũ giới hạn *cạnh dài* của ảnh chụp ở 960 / 1280 / 1600 px. Trên máy 1080×2400, con số 1280 nghĩa là thu nhỏ còn **0,53 lần**. Chữ phụ 12 px tới tay bộ đọc chỉ còn **6 px cao**. ML Kit cần khoảng 16 px mới tách nổi từng con chữ; dưới ngưỡng đó nó đọc `rn` thành `m`, `l` thành `I`, `0` thành `O`, và nuốt luôn dấu.

Bây giờ giới hạn tính theo **tổng số điểm ảnh** chứ không theo cạnh dài:

| Màn hình | Cũ (MID) | Mới (MID) |
|---|---|---|
| 1080×2400 | 0,53× → chữ 22 px | **1,00×** → chữ 42 px |
| 1440×3200 | 0,40× → chữ 22 px | **0,83×** → chữ 47 px |
| 720×1600 | 0,80× → chữ 22 px | **1,00×** → chữ 28 px |

**2. Tự phóng to khi chữ vẫn còn nhỏ.**
Lượt đọc nhớ lại chiều cao dòng thật của màn hình. Nếu lượt sau vẫn dưới 17 px, ảnh được phóng lên vừa đủ (tối đa 2×, có chặn theo bộ nhớ) thay vì đưa lại đúng cái ảnh không đọc được.

**3. Giữ nguyên cấu trúc đoạn của ML Kit.**
Code cũ chỉ lấy từng **dòng** rồi vứt bỏ phần gom nhóm mà ML Kit đã làm sẵn. Hậu quả kép: một câu xuống ba dòng bị cắt thành ba mảnh, dịch ba lần rồi ghép lại — đó chính là "dịch sai, nửa câu còn tiếng Anh". Và khung chỉ cao đúng một dòng, trong khi tiếng Việt dài hơn tiếng Anh 20–30%, nên app buộc phải thu chữ nhỏ lại cho vừa.

Bây giờ các dòng xếp sát nhau trong cùng một block được gộp thành một đoạn: dịch đúng cả câu, và khung có đủ chiều cao để vẽ chữ Việt ở cỡ đọc được.

**4. Dùng điểm tin cậy thật.**
`confidence` bị hardcode bằng `1f` — ML Kit có trả về điểm tin cậy thật cho từng chữ mà app vứt đi. Giờ lấy trung bình theo dòng, dòng nào dưới 0,30 bị loại, và điểm tin cậy được dùng để phân xử khi hai model cùng đọc ra một vùng.

**5. Không cắt cứng danh sách.**
`maxBlocks` của bộ dịch bị áp luôn vào bộ đọc, cắt ngang trang và bỏ luôn phần dưới. Ngưỡng an toàn giờ rộng hơn nhiều, ngân sách thật chỉ áp một lần ở tầng dịch.

**6. Nhận diện ngôn ngữ chặt hơn.**
Đường tắt cũ chỉ cần 3 khối / 12 ký tự là chốt luôn model. Một trang tiếng Trung có tiêu đề tiếng Anh là khoá cứng model Latin, phần thân tiếng Trung không bao giờ được đọc. Giờ cần 4 khối / 24 ký tự **và** kết quả phải đúng hệ chữ của model đã chọn.

### Dịch

**7. Một đoạn dài không còn cắt mất nửa dưới màn hình.**
Ngân sách ký tự dùng `break` — gặp đoạn quá dài là **dừng luôn**, mọi khối bên dưới không được dịch. Đó là lý do nửa dưới màn hình vẫn nguyên tiếng gốc. Giờ chỉ bỏ qua đúng khối quá khổ và đi tiếp.

**8. Cứu vãn trước khi chịu thua.**
Khi bản dịch bị loại, code cũ vẽ lại **chữ gốc** — đúng cái "tiếng Anh lòi ra". Giờ có thêm một lần thử với chữ đã bỏ dấu câu và viết thường, vì đó là ba dạng mà model hay từ chối dịch (nhãn có dấu hai chấm, tiêu đề in hoa, chuỗi không có dấu chấm).

**9. Sửa lỗi chặn oan từ tiếng Anh.**
Bộ lọc rác coi "6 phụ âm liền nhau" là vô nghĩa. Đúng với tiếng Việt, nhưng `catchphrases` có 6 và `Angstschweiß` có 8 — nên bản dịch tiếng Anh/Đức tốt bị loại oan. Ngưỡng giờ phụ thuộc ngôn ngữ đích: 6 cho tiếng Việt, 9 cho các ngôn ngữ khác.

**10. Không cắt câu ở dấu chấm phẩy.**
Dấu `;` bị coi là hết câu, cắt đôi mệnh đề và dịch hai mảnh rời không chung ngữ cảnh.

**11. Nới ngưỡng độ dài tối thiểu.**
`"Turn on the setting now"` → `"Bật"` có tỉ lệ 0,13 và bị loại vì ngưỡng cũ là 0,12. Hạ xuống 0,08 — vẫn bắt được câu trả lời một từ cho cả đoạn văn.

### Nâng giới hạn theo máy

| | LOW | MID | HIGH |
|---|---|---|---|
| Điểm ảnh OCR | 2,0 MP | 3,2 MP | 5,0 MP |
| Số khối / lượt | 32 | 64 | 96 |
| Ký tự / lượt | 2.600 | 6.000 | 10.000 |

### Cài đặt

Tải file APK bên dưới, cài đè lên bản cũ (giữ nguyên dữ liệu và quyền đã cấp). Yêu cầu Android 7.0 trở lên.

### v1.6.2 — Hết chữ chồng, hết hộp xám (sửa gốc, không phải sửa ngọn)

Ảnh chụp cho thấy ba lỗi cùng lúc: tiếng Anh vẫn còn nguyên, tiếng Việt vẽ lệch xuống dưới nó, và mỗi panel
là một cái hộp xám nhìn thấy được. Cả ba **không phải lỗi dịch** — chúng là hai lỗi hệ thống.

**Lỗi 1: app đọc chính lớp phủ của nó.** Lớp phủ là một cửa sổ `TYPE_APPLICATION_OVERLAY` bình thường, nên
MediaProjection **chụp luôn nó**. Lần chạy thứ hai, app OCR lại chữ tiếng Việt do chính nó vừa vẽ, đem đi
dịch, rồi vẽ đè lên lần một. Kết quả là tiếng Anh không bị xoá (vì hình chữ nhật cần xoá giờ nằm ở vị trí
chữ tiếng Việt), tiếng Việt chồng hai lớp, và những từ như `Cpulpu`, `PRUNEL-LEE`, `Osteup` chính là OCR
của hai ngôn ngữ chồng lên nhau. Vòng lặp tự động 900 ms còn làm nó thoái hoá dần mãi.

Sửa: **ẩn lớp phủ trước mỗi lần chụp.** `withOverlayHidden()` đặt `visibility = INVISIBLE`, chờ compositor
xuất bản một khung hình không có mình, rồi mới chụp, xong mới hiện lại. Kèm theo là `acquireFrameAfter()` —
nó **bỏ qua khung hình cũ hơn mốc thời gian**, vì `acquireLatestImage()` vẫn trả khung hình còn nằm trong
hàng đợi, tức là khung hình vẫn còn lớp phủ. Không có bước này thì việc ẩn là vô nghĩa.

Chốt chặn thứ hai: `LangGuard` — không có khối nào **đã là tiếng Việt** được đưa vào máy dịch khi đích là
tiếng Việt. Kể cả khung hình có đến muộn, vòng lặp cũng không thể bắt đầu.

**Lỗi 2: hàm lượng tử hoá biến trắng thành xám.** Đo trên chính ảnh của mày: nền trang `(254,253,248)`, hộp
panel `(249,249,247)`. Đó là `254 & 0xF8 = 248` — mặt nạ 3 bit cuối trong histogram. Histogram cần mặt nạ
để chống nhiễu JPEG, nhưng **trả về khoá của bucket** thì mất màu thật.

Sửa: `Hist` giờ trả **màu trung bình của các điểm ảnh trong bucket thắng cuộc**, không trả khoá. Đo lại:
`(254,253,248)` — đúng nền trang. Thêm `reconcile()` kéo mọi màu lệch dưới 12 độ sáng về màu trang, nên
không còn hộp xám nào.

**Lỗi 3: xoá chữ gốc không đủ rộng.** Vùng xoá cũ chỉ là hình chữ nhật OCR cộng 1 px. Phần đuôi chữ, rìa
khử răng cưa và những dòng OCR cắt cụt vẫn còn nằm ngoài. Sửa: vùng xoá là **hợp của hình chữ nhật OCR và
hình chữ nhật panel**, cộng 1.6 dp, và chặn dưới ở đỉnh khối kế tiếp.

**Kèm theo:** cỡ chữ sàn nâng từ 7.5 dp lên 9.5 dp (7.5 sp là không đọc được — đó là những dấu tiếng Việt
tí hon trong ảnh); chặn kết quả rác bằng `LangGuard.looksGarbled()`; bảng sửa thuật ngữ thêm các lỗi thấy
trên trang OsteBoss (`gamé` → `game`, `operatés` → `hoạt động`, `thông đố` → `thông số`, `Cpulpu` →
`CPU/GPU`, `Osteup` → `OsteBoss`, `Pendêper` → `trình kết xuất`, `Vulkơn` → `Vulkan`…).

### v1.6.1 — Đúng màu từng khối (hết mảng nâu, chữ giữ đúng màu trang)

v1.6.0 đã bỏ khung và ghim chữ đúng chỗ, nhưng vẫn còn **một** lỗi nhìn thấy được: cả màn hình chỉ dùng
**một** cặp màu. Trang thật thì không như vậy — thân bài chữ cam trên nền kem, tiêu đề trong thẻ trắng thì
chữ đen, banner thì chữ trắng. Dùng một màu cho tất cả nên chỗ nào nền khác là hiện ra một mảng lệch màu,
và có chỗ chữ biến mất vì trùng màu nền.

Bản này lấy màu **theo từng khối**:

* **Nền lấy từ vòng ngoài khối.** Với mỗi khối chữ, màu nền là màu phổ biến nhất trong một vành mảnh ngay
  *bên ngoài* khối. Đọc ngoài thay vì trong là cố ý: bên trong khối phần lớn cũng là nền nhưng bị rìa chữ
  làm nhiễu, còn vành ngoài thì sạch.
* **Màu chữ lấy từ điểm ảnh của nét chữ.** Bên trong khối, chỉ những điểm ảnh cách màu nền đủ xa mới được
  tính là nét chữ, rồi lấy màu phổ biến nhất trong số đó. Dùng histogram chứ không lấy trung bình, vì trung
  bình của chữ đen trên nền trắng ra một màu xám không giống cái nào cả.
* **Ghép theo hình chữ nhật, không theo danh tính.** Bộ gom đoạn gộp nhiều dòng thành một đoạn với hình chữ
  nhật bao, nên tra theo đối tượng sẽ luôn trượt. Palette được ghép theo **phần giao lớn nhất**, nên đoạn
  gộp vẫn nhận đúng màu của mặt phẳng nó nằm trên.
* **Chống màu trùng.** Nếu màu chữ suy ra quá gần màu nền (chênh lệch độ sáng dưới 60), dùng màu dự phòng
  tương phản thay vì vẽ chữ vô hình.
* **Giữ màu khi màn hình tĩnh.** Màn hình không đổi thì không có khung hình mới, nên màu học được ở lần đọc
  trước được giữ lại và dùng lại, thay vì rơi về mặc định trắng-đen.

Ngoài ra bản này còn sửa thuật ngữ: tên riêng và từ kỹ thuật (OsteBoss, Game Turbo, Shizuku, OEM, FPS,
MediaTek, Snapdragon…) được **sửa lại bằng khoảng cách Levenshtein** khi máy dịch làm sai một hai ký tự,
và một bảng sửa lỗi tiếng Việt hay gặp ("máy tính chơi game" → "thiết bị chơi game", "nốt cổ chai" →
"nút cổ chai", "Hen chơi" → "Khi chơi", "tỷ lệ khung hình" → "tốc độ khung hình"…).

### v1.6.0 — Như trang đã dịch (bỏ khung, chữ nằm đúng chỗ)

Bản 1.5.0 vẫn còn sai rất rõ khi so với cách trình duyệt dịch trang. Trên một bài báo thật,
mỗi khung được phép cao gấp **2,5 lần** dòng gốc, rồi các khung xếp nối tiếp theo một con
trỏ dọc — nên chúng phình ra, đổ dốc xuống và đè lên nhau, trôi khỏi dòng chữ gốc, còn chữ
tiếng Anh vẫn lộ qua nền. Bản này làm lại phần vẽ theo đúng chuẩn "trang đã được dịch".

**Bố cục — bất biến, không còn là ước lượng**
- **Khung đúng bằng hình chữ nhật của chữ nó thay thế.** Không còn `×2,5`. Khung bị chặn
  cứng ở `đỉnh khối kế tiếp − 1,5 dp`, nên hai khung **không thể** chồng nhau — hình học
  cấm, không phải heuristic.
- **Chữ được ép vừa, không ép khung.** Cỡ chữ bắt đầu từ `chiều cao dòng × 0,66` (≈ đúng
  cỡ chữ gốc, vì hộp dòng cao ~1,45 lần cỡ chữ), rồi giảm dần tới ngưỡng đọc được cho tới
  khi vừa chỗ. Cắt bằng `…` chỉ là phương án cuối.
- **Khung không trôi.** Đỉnh khung luôn = đỉnh khối gốc. Đã kiểm chứng bằng mô phỏng hình
  học: 1 cột, 2 cột, 3 cột, bài + sidebar, danh sách sát nhau, đoạn 14 dòng — tất cả
  **0 chồng lấn, 0 cắt chữ, 0 trôi**.

**Màu — khung tàng hình**
- **Lấy màu thật của trang** từ ảnh chụp: nền = màu phổ biến nhất khung hình, màu chữ = màu
  phổ biến nhất bên trong các khối chữ đủ xa nền. Khung được tô **đúng màu nền trang**,
  chữ tô **đúng màu chữ trang** → không còn viền, không còn góc bo, không còn thanh hồng.
  Trang sáng ra chữ tối, trang tối ra chữ sáng, trang màu vẫn đúng.
- Chữ gốc bị xoá bằng một lớp nền đục cùng màu trang, phủ kín hình chữ nhật gốc, nên
  không còn hiện tượng hai lớp chữ chồng lên nhau.

**Dịch**
- **Bảo vệ tên riêng.** Model không biết "OsteBoss", "Turbo", "Shizuku" nên hay viết méo
  ("Turbo" → "TuPbo"). Đầu ra được đối chiếu mờ (khoảng cách sửa ≤ 2) với các tên riêng có
  trong câu gốc và được **kéo về đúng chính tả**.
- **Sửa thuật ngữ sai ổn định**: "máy tính chơi game" → "thiết bị chơi game", "sửa chữa
  thông qua" → "tinh chỉnh thông qua", "nốt cổ chai" → "nút cổ chai", "tác vụ nền tảng xâm
  lược" → "tác vụ nền", "Hen chơi" → "Khi chơi", "tỷ lệ khung hình thực tế" → "tốc độ khung
  hình thực tế".
- **Gộp đoạn rộng hơn** (tới 16 dòng / 700 ký tự) để dịch trọn đoạn như trình duyệt, thay
  vì từng mẩu vụn.

**Sửa lỗi kỹ thuật**
- Mỗi `StaticLayout` giờ có `TextPaint` **riêng**. Trước đây tất cả dùng chung một paint,
  nên cỡ chữ của khung cuối bị áp cho mọi khung trên màn hình.
- Khung cuối không còn được phép tô một mảng lớn xuống đáy màn hình (giới hạn `×2,0`).

### v1.5.0 — Đọc được (bố cục không chồng chữ, dịch theo câu)

Bản 1.4.0 vẫn còn ba lỗi nhìn thấy rõ trên trang thật. Bản này sửa tận gốc.

**Bố cục**
- **Chữ gốc không còn lộ ra.** Trước đây khung được vẽ bằng độ mờ người dùng chọn (90–95 %), nên chữ tiếng Anh bên dưới vẫn đọc được và trộn với bản dịch thành một mớ. Nay mỗi khung vẽ một lớp nền **đục hoàn toàn** phủ kín hình chữ nhật gốc, rồi mới vẽ khung màu lên trên. Không độ mờ nào làm lộ chữ gốc được nữa.
- **Khung không còn đè lên nhau.** Cách cũ so từng cặp khung với một phép thử chồng lấn mờ, nên khung rộng có thể đè lên khung hẹp. Nay bố cục là **luồng theo cột**: các dòng được gom thành cột theo trục dọc, các cột được kẹp để không bao giờ giao nhau, trong mỗi cột khung xếp lần lượt theo con trỏ. Hai khung không thể đè nhau — đây là bất biến của thuật toán, không phải ước lượng.
- **Chữ không còn bị cắt bởi khung.** Trước đây chiều cao khung là `max(bố cục, gốc)` nhưng bố cục không bao giờ được ép cho vừa. Nay chữ được ép vừa: nới rộng tới mép cột trước, rồi giảm cỡ chữ (có ngưỡng đọc được), cuối cùng mới cắt bằng dấu `…` — nên không dòng nào bị chặt đôi.
- Khung không còn tràn khỏi mép dưới màn hình; khung cuối được kéo vào trong màn hình thay vì vẽ ra ngoài.

**Dịch**
- **Dịch theo từng câu** thay vì cả đoạn 400 ký tự. Model NMT là model theo câu; nhồi cả đoạn ghép từ các dòng OCR chính là nguyên nhân "nửa câu còn nguyên tiếng Anh".
- **Tự phát hiện câu chưa được dịch** (đầu ra trùng đầu vào, hoặc phần lớn từ gốc còn nguyên) và **dịch lại** với các dạng model hay từ chối: bỏ dấu `:` cuối, bỏ gạch đầu dòng, đổi chữ hoa toàn bộ, thêm dấu chấm.
- **Làm sạch đầu vào**: gỡ xuống dòng (model coi xuống dòng là hết câu), nối từ bị gạch nối cuối dòng (`trans-` + `lation`), bỏ khoảng trắng thừa, sửa nháy thông minh nằm giữa từ, bỏ ký tự trang trí vô nghĩa.
- **Làm sạch đầu ra**: bỏ khoảng trắng trước dấu phẩy/chấm, thêm khoảng trắng sau dấu, viết hoa đầu câu, gộp dấu lặp, bỏ câu bị model lặp lại hai lần.
- **Chấm điểm và chọn bản tốt hơn** khi có hai phương án (theo câu vs. cả đoạn).
- Nhóm đoạn không còn gộp **tiêu đề** vào **nội dung** (chênh cỡ chữ > 30 % là hai phần tử khác nhau), và loại các khối trùng nhau do hai nguồn đọc cùng trả về.

### v1.4.0 — Layout (bố cục kiểm chứng bằng ảnh)

Hai bản trước sửa bằng cách đoán. Bản này dựng lại thuật toán bố cục bằng Python, render ra ảnh để xem nó sai ở đâu, sửa cho đúng rồi mới port sang Kotlin.

**Quy tắc**
- Cỡ chữ = chiều cao một dòng gốc × 0,84 → chữ nhỏ dịch nhỏ, chữ lớn dịch lớn.
- Khung không bao giờ nhỏ hơn hình chữ nhật chữ gốc, nếu không chữ gốc ló ra quanh mép.
- Khung nới sang phải trước (dừng ở ranh giới cột của chính nó), rồi nới xuống; chỉ giảm cỡ chữ khi vẫn không đủ chỗ, không xuống dưới ngưỡng đọc được.
- Khung chỉ đẩy khung cùng cột, mức tối thiểu; khi xê dịch có vạch mảnh nối về dòng gốc.
- Nếu cả màn hình tràn, thu nhỏ đồng đều toàn bộ để giữ tương quan lớn/nhỏ.

**Kiến trúc**
- Bố cục tính một lần mỗi lần chụp (`rebuildPlan`), `onDraw` chỉ vẽ — trước đây tính lại mỗi khung hình.
- `TextBlock` có trường `lines`; `ParagraphGrouper` ghi lại số dòng mỗi đoạn.
- Độ đục tối thiểu trong chế độ inline nâng lên 0,9 để che kín chữ gốc.

**Kiểm chứng**: màn hình thường và màn hình 30 dòng kín đặc — không tràn, không chồng lấn, đúng thứ bậc cỡ chữ.

### v1.3.0 — Aligned (Bố cục khớp từng dòng)

Sửa lỗi bố cục: bản dịch không nằm đúng chỗ câu gốc và cỡ chữ không tương ứng.

**Mỗi bản dịch neo đúng vị trí câu gốc**
- v1.2.0 xếp khung theo thứ tự đọc rồi đẩy xuống khi chạm nhau, khiến khung trôi khỏi dòng gốc.
- Nay mỗi khung được neo vào đúng hình chữ nhật của chữ gốc. Chỉ dịch chuyển khi thực sự chồng lấn, mức tối thiểu, kèm vạch mảnh nối về dòng gốc.

**Chữ nhỏ dịch nhỏ, chữ to dịch to**
- Cỡ chữ tính từ chiều cao dòng gốc (`rect.height() / lines`), không còn ép về một cỡ duy nhất.
- `TextBlock` có thêm trường `lines`; `ParagraphGrouper` ghi lại số dòng mỗi đoạn.
- Khung nới rộng trước, chỉ giảm cỡ chữ khi vẫn không đủ chỗ, và không xuống dưới ngưỡng đọc được.
- Chế độ thẻ dịch dùng cùng quy tắc.

### v1.2.0 — Readable (Dễ đọc & Dịch chuẩn)

Sửa hai lỗi được báo: **chữ dịch hiện rối mắt** và **dịch sai / ra ký tự vô nghĩa**.

**Hết rối mắt**
- Gộp các dòng OCR rời thành **đoạn văn** theo khoảng cách dọc và độ trùng cột, rồi mới dịch — ít khung hơn, đọc liền mạch.
- Bỏ khung viền rối quanh từng dòng; thay bằng nền tối đục, chữ sáng, vạch hồng nhấn bên trái.
- Cỡ chữ tối thiểu **12dp** (trước đây co xuống 7dp); giãn dòng 1.22 (trước 1.02).
- Chống chồng lấn: khung được xếp theo thứ tự đọc và tự đẩy xuống khi chạm nhau.
- Chế độ thẻ dịch: chữ 15.5dp, giãn dòng thoáng, đường kẻ phân cách và tiêu đề rõ ràng.

**Hết dịch sai**
- Nguyên nhân: pipeline dịch từng dòng riêng lẻ nên mất ngữ cảnh câu.
- Sửa: `ParagraphGrouper` gộp dòng thành đoạn, engine dịch cả đoạn — đúng nghĩa và đúng trật tự từ.

**Hết ký tự vô nghĩa (mojibake)**
- Thêm `TextQuality`: nhận diện hệ chữ, phát hiện mojibake (`æ–‡å—`), phát hiện vòng lặp lặp lại, kiểm tra độ hợp lý của bản dịch.
- OCR: mỗi model được kiểm tra theo hệ chữ của nó; chọn model khớp hệ chữ trội trên màn hình; loại block không có từ thật.
- LLM (Gemma): mọi kết quả đều được kiểm tra; nếu sai hệ chữ / lặp / lệch độ dài thì tự động chuyển sang NMT.
- Mặc định dùng **NMT thuần (FAST)**; LLM chỉ bật khi người dùng tự bật trong Cài đặt.

### v1.1.0 — Sakura Pink

**Icon anime màu hồng.** Icon app được vẽ lại hoàn toàn: cô gái anime chibi tóc hồng, tai nghe kèm micro, ôm một bong bóng dịch phát sáng. Xuất đủ bộ ở mọi mật độ màn hình, kèm adaptive icon (Android 8+), icon tròn và monochrome cho Themed Icons (Android 13+). Chính artwork này cũng được dùng làm nút dịch nổi.

**Giao diện hồng "Sakura".** Toàn bộ bảng màu được thay: hồng anh đào `#FF6FAE` làm màu chính, hồng phấn `#FFB6D2`, tím lavender `#C89BFF`, nền mận sâu `#1B0F18`. Áp dụng đồng bộ cho màn hình chính, nút nổi, khung dịch, menu overlay và thanh trạng thái.

**Sửa lỗi AI không đọc được chữ.** ML Kit có bốn model OCR riêng biệt cho bốn hệ chữ Latin / Trung / Nhật / Hàn. Trước đây, khi để ngôn ngữ nguồn là "Tự động", ứng dụng chỉ chạy model Latin — nên một màn hình tiếng Trung, tiếng Nhật hay tiếng Hàn trả về đúng **0 dòng chữ** và báo "Không tìm thấy chữ trên màn hình". Nay ứng dụng chạy **song song cả bốn model** trên cùng một ảnh rồi gộp kết quả theo mật độ chữ và tự loại dòng trùng lặp. Bổ sung thêm bước dự phòng: nếu bộ nhận diện ngôn ngữ không chắc chắn, ứng dụng suy ra ngôn ngữ từ hệ chữ của chính đoạn chữ đó.

**Sửa lỗi khi màn hình quá nhiều chữ.** Trước đây ứng dụng âm thầm cắt bớt ở bốn chỗ: giới hạn 18/30/44 dòng, cắt ở 14 dòng lúc vẽ, dừng vòng lặp khi hết chỗ, và bấm nút lần thứ hai thì không làm gì cả. Nay ngân sách dòng/ký tự được nâng lên 26/50/80 dòng và tới 7000 ký tự, **không dòng nào bị bỏ**, khung dịch cuộn được bằng tay với thanh cuộn, có watchdog 20 giây và mỗi lần bấm luôn khởi động lại. Phần vẽ chỉ xử lý những dòng nằm trong vùng nhìn thấy nên vẫn giữ được 60 fps.

### v1.0.0 — Bản đầu tiên

Ra mắt pipeline dịch hoàn toàn trên thiết bị: đọc màn hình qua AccessibilityService và MediaProjection + ML Kit OCR, dịch bằng ML Kit NMT, tinh chỉnh ngữ cảnh bằng Gemma 3 270M chạy qua MediaPipe LLM Inference.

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
