# comms-service

Service đọc bảng outbox trong PostgreSQL và gửi thông báo, email qua notification service. Không có API nghiệp vụ: nghiệp vụ ghi dòng vào `approval.outbox` (hàm `approval.outbox__enqueue`, cùng giao dịch với thay đổi nghiệp vụ), service này lấy dòng ra làm.

Java 21, Spring Boot 4.1, cùng khung với `approval/gateway` (`ApiResponse`, `TxIdFilter`, `ExternalHttp`, `deploy/*.sh`).

## Cách hoạt động

1. `OutboxProcessor` quét mỗi `OUTBOX_POLL_INTERVAL` (1s), chỉ lấy dòng `PENDING` đến hạn của các kênh có handler.
2. Lấy dòng bằng một câu `UPDATE ... FOR UPDATE SKIP LOCKED ... RETURNING`: đặt `PROCESSING`, tăng `attempts`, khoá `locked_until`. Nhiều instance chạy song song không giẫm nhau; instance chết thì dòng tự đến hạn lại sau `OUTBOX_LOCK_TIMEOUT`.
3. Gửi nằm ngoài giao dịch database, rồi ghi kết quả:
   - thành công: `DONE`
   - lỗi tạm (mạng, 5xx, 401/403/429): `PENDING` + `next_attempt_at` lùi theo cấp số nhân (`OUTBOX_RETRY_DELAY` × 2^n, tối đa `OUTBOX_MAX_RETRY_DELAY`)
   - lỗi cuối (notification từ chối nội dung) hoặc quá `OUTBOX_MAX_ATTEMPTS`: `FAILED`, lý do ở `last_error`
4. Dòng của kênh chưa có handler (ví dụ `CMS`) được để nguyên cho service khác.

Gửi thông báo chống trùng theo `message_id` nên thử lại an toàn; gửi email thì không (xem mục Kênh).

## Kênh

Hai kênh gọi notification service (tài liệu `approval/doc/mail-service-tich-hop (1).html`). Cùng một khoá tích hợp, gửi bằng `Authorization: Bearer`; đã qua xác thực thì luôn HTTP 200 và đọc trường `ok`. `payload` của dòng outbox là nguyên body của cửa tương ứng.

| `channel` | Cửa | `payload` |
|---|---|---|
| `EMAIL` | `POST /worker/notification/email` | `to`/`cc`/`bcc` (chuỗi hoặc mảng, tối đa 50), rồi **một trong** `template` + `fill` hoặc `subject` + `html`; tuỳ chọn `from_name`, `reply_to`, `company_code`. Mọi biến của mẫu là bắt buộc, không có thì truyền `""` |
| `NOTIFICATION` | `POST /worker/notification/send` | `recipient`/`recipients` (uuid người dùng One Bolt) hoặc `items[]` (tối đa 50 tin, 500 người); `subject` và/hoặc `message`; tuỳ chọn `short_description`, `type`, `collection`, `item`, `message_id`, `store` |

Service tự xử lý thêm:

- **EMAIL**: bỏ `dry_run` (xem trước sẽ trả `ok` mà không gửi, dòng sẽ bị coi là xong oan); thêm `source_service` (mặc định `NOTIFICATION_SOURCE_SERVICE`) nếu payload chưa có; coi `sent=false` là lỗi.
- **NOTIFICATION**: tin đơn chưa có `message_id` thì dùng `id` của dòng outbox, nên gửi lại sau khi mất phản hồi không ra hai dòng hộp thư (chỉ đúng khi `store` là true; `store:false` gửi lại là push lại). Id người nhận không tìm thấy chỉ ghi cảnh báo vào log, dòng vẫn `DONE`.

Phân loại lỗi:

| Tình huống | Kết quả |
|---|---|
| 401 (sai/thiếu khoá), 408, 429, 5xx, không kết nối được | thử lại |
| EMAIL `ok:false` (không có mẫu, thiếu biến, địa chỉ sai, vừa có `template` vừa có `subject`/`html`...), `sent:false`, payload không phải object | `FAILED` ngay |
| EMAIL hết giờ chờ (60s) hoặc phản hồi không đọc được | `FAILED` kèm ghi chú: thư có thể đã đi và cửa này không chống trùng, tra sổ gửi thư của notification rồi mới đưa lại `PENDING` |
| NOTIFICATION `loi_tung_tin` (tin hỏng, một tin hỏng thì không tin nào được gửi) | `FAILED` ngay |
| NOTIFICATION lỗi ghi / `push_error` / phản hồi không đọc được | thử lại |

Chưa dùng `/worker/notification/email-queue`: cửa đó không tự gửi lại khi lỗi và không báo kết quả, trong khi service này đã có hàng đợi và thử lại riêng.

**`FILE`** (loại `GENERATE_PDF`): payload `{template, version, file_name, data}`; dựng PDF từ mẫu và ghi vào thư mục `FILES_DIR` (mặc định `./files`), cùng tên thì ghi đè nên thử lại không sao. Chưa gửi đi đâu. Approval ghi dòng này khi một luồng Workflow Service được duyệt xong (mẫu `to_trinh_ho_so`).

Cần `NOTIFICATION_URL` và `NOTIFICATION_KEY`; thiếu một trong hai thì hai kênh này tắt và dòng vẫn nằm `PENDING`. Gốc URL từng môi trường và khoá xem trong tài liệu trên (khoá chỉ đặt vào biến môi trường hoặc `.env`, không vào repo). Thêm kênh: viết `OutboxHandler` mới (`channel()` + `handle()`), ném `IntegrationException.retryable/permanent` khi lỗi.

## Tạo PDF (tờ trình và các mẫu khác)

`DocumentService.render(template, version, data)` ghép dữ liệu vào mẫu rồi `PdfService` đổi sang PDF (OpenHTMLtoPDF, nhúng font). Service **không tính gì**: số tiền, bằng chữ, ngày, giờ ký đều do approval gửi sẵn dạng chuỗi hiển thị, mẫu chỉ đặt chỗ điền, mọi giá trị được thoát ký tự HTML. Trường nào người gửi bỏ qua thì hiện trống, không báo lỗi (trừ trường bắt buộc, xem dưới).

### Cấu trúc mẫu

```
src/main/resources/pdf/
├── _shared/
│   ├── base.css            kiểu chữ, màu, khổ giấy dùng chung
│   └── parts.html          đoạn dùng lại: header (logo, công ty, số văn bản), nation, signers (con dấu)
└── <mã_mẫu>/
    ├── v<n>.html           bố cục (XHTML + Thymeleaf; dữ liệu là `d`, css là `css`, logo là `logo`)
    ├── v<n>.sample.json    dữ liệu mẫu (phần `data`)
    └── v<n>.required.txt   các trường bắt buộc, mỗi dòng một đường dẫn dạng `company.name` (không bắt buộc có file)
```

- Chọn mẫu bằng `template` (chữ thường, số, `_`) và `version` trong payload của outbox. Mẫu đã phát hành thì không sửa: đổi bố cục là thêm `v2.html`, `v1` giữ nguyên để tài liệu cũ dựng lại đúng.
- Thêm mẫu mới: tạo thư mục với `v1.html`, `v1.sample.json`, `v1.required.txt`. Không phải sửa Java.
- Thiếu trường bắt buộc, mẫu hoặc phiên bản không tồn tại: lỗi dứt khoát (dòng outbox `FAILED`, ghi tên trường thiếu).
- Test `DocumentPdfTests` tự dựng mọi `*.sample.json`, kiểm tra từng chữ trong dữ liệu mẫu đều có trong PDF, và ghi bản xem thử ra `target/preview/<mã>-v<n>.pdf` và `.png`.

### Mẫu `to_trinh` v1: dữ liệu

| Trường | Nội dung |
|---|---|
| `company` | `name`, `lines[]` (địa chỉ, MST, điện thoại), cạnh logo |
| `header_right` | `line` (mẫu số), `code` (số tờ trình) |
| `title`, `date_line`, `to` | tiêu đề, dòng ngày, nơi nhận |
| `fields[]` | `label`, `value` |
| `sections[]` | `heading`, `highlight` (`label`, `value`, `note`), `paragraphs[]` |
| `attachments` | `heading`, `items[]` |
| `signers[]` | `role`, `status`, `time`, `code`, `name` |
| `footer` | dòng chân trang trái; "Trang x/y" do comms thêm |

Quốc hiệu và tiêu ngữ cố định trong mẫu; logo ở `src/main/resources/logo/bolt-holdings.png`.

Font phải có tiếng Việt, đặt qua `app.pdf.font-regular|font-bold|font-italic` (mặc định `classpath:fonts/TimesNewRoman-{Regular,Bold,Italic}.ttf`, đã có trong `src/main/resources/fonts/`, chép từ `times.ttf`, `timesbd.ttf`, `timesi.ttf` của Windows; muốn dùng font khác thì trỏ tới `file:/đường/dẫn.ttf`). Thiếu font thì lỗi dứt khoát. Test dùng Times New Roman của Windows.

Chưa nối vào outbox: chờ handler CMS (tạo file, upload, tạo văn bản).

## Cấu hình

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://127.0.0.1:5433/scratch` / `approval` / `approval` | Database chứa `<schema>.outbox` |
| `PORT` | `8081` | Cổng HTTP (health, ping) |
| `OUTBOX_ENABLED` | `true` | `false`: không quét |
| `OUTBOX_SCHEMA` | `approval` | Schema của bảng outbox |
| `OUTBOX_POLL_INTERVAL` | `1s` | Chu kỳ quét |
| `OUTBOX_BATCH_SIZE` | `20` | Số dòng mỗi lần lấy |
| `OUTBOX_MAX_ATTEMPTS` | `8` | Quá số lần này thì `FAILED` |
| `OUTBOX_RETRY_DELAY` / `OUTBOX_MAX_RETRY_DELAY` | `10s` / `1h` | Backoff |
| `OUTBOX_LOCK_TIMEOUT` | `5m` | Hạn khoá dòng đang xử lý |
| `NOTIFICATION_URL` / `NOTIFICATION_KEY` | trống | Notification service |
| `FILES_DIR` | `./files` | Thư mục ghi file PDF đã tạo |

Database cần bảng theo `approval/database/table/outbox.sql`; service chỉ đọc và cập nhật dòng, không tạo bảng.

## Chạy

```bash
./mvnw spring-boot:run                      # dev, đọc biến môi trường như trên
./mvnw clean package                        # target/comms-service-0.0.1-SNAPSHOT.jar
```

Trên server: chép jar và `deploy/*` vào một thư mục, `cp .env.example .env && chmod 600 .env`, rồi `./start.sh`, `./restart.sh`, `./stop.sh` (giống gateway). Log ở `logs/comms-service.log`.

Kiểm tra: `GET /actuator/health`, `GET /api/v1/system/ping`. Dòng kẹt xem bằng:

```sql
select channel, type, status, attempts, last_error from approval.outbox where status <> 'DONE' order by created_at;
```

## Chưa làm

- Handler CMS (gửi file sang kho tài liệu) và dùng cột `state` để bỏ qua bước đã xong khi retry.
- Test cho `OutboxProcessor` / `OutboxRepository` (cần Postgres); hiện chỉ có test của `NotificationClient`.
- Cách đưa lại dòng `FAILED` về `PENDING` (hiện làm bằng SQL).
