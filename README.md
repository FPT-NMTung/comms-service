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
4. Dòng của kênh chưa có handler (ví dụ `CMS` khi chưa cấu hình CMS) được để nguyên.

Gửi thông báo chống trùng theo `message_id` nên thử lại an toàn; gửi email thì không (xem mục Kênh).

## Kênh

Hai kênh gọi notification service (tài liệu `approval/doc/mail-service-tich-hop (1).html`). Cùng một khoá tích hợp, gửi bằng `Authorization: Bearer`; đã qua xác thực thì luôn HTTP 200 và đọc trường `ok`. `payload` của dòng outbox là nguyên body của cửa tương ứng.

| `channel` | Cửa | `payload` |
|---|---|---|
| `EMAIL` | `POST /worker/notification/email` | `to`/`cc`/`bcc` (chuỗi hoặc mảng, tối đa 50), rồi **một trong** `template` + `fill` hoặc `subject` + `html`; tuỳ chọn `from_name`, `reply_to`, `company_code`. Mọi biến của mẫu là bắt buộc, không có thì truyền `""` |
| `NOTIFICATION` | `POST /worker/notification/send` | `recipient`/`recipients` (uuid người dùng One Bolt) hoặc `items[]` (tối đa 50 tin, 500 người); `subject` và/hoặc `message`; tuỳ chọn `short_description`, `type`, `collection`, `item`, `message_id`, `store` |

Service tự xử lý thêm:

- **EMAIL**: bỏ `dry_run` (xem trước sẽ trả `ok` mà không gửi, dòng sẽ bị coi là xong oan); thêm `source_service` (mặc định `NOTIFICATION_SOURCE_SERVICE`) nếu payload chưa có; coi `sent=false` là lỗi.
- **EMAIL có `render`** `{template, version, data}`: service tự viết thư từ mẫu của mình (`templates/mail/<template>/v<version>.html`, Thymeleaf, style nội dòng; `v<n>.required.txt` là các trường bắt buộc, thiếu thì `FAILED` ngay), thay khối `render` bằng `subject` (lấy từ `data.subject`) và `html` rồi mới gửi. Payload có `render` thì không được có `template`/`subject`/`html`/`text`. `MAIL_DEMO=true` thêm `[DEMO] ` trước tiêu đề và dòng chữ đỏ báo thư thử nghiệm ở đầu thư; `MAIL_DEMO_CC` thì được CC vào mọi thư.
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

Approval ghi dòng `EMAIL` loại `LAST_STEP` (mẫu `email_buoc_cuoi` v1) khi bước cuối của phiếu mở ra sau khi bước trước đã duyệt: gửi người duyệt bước cuối, CC người lập và những người đã duyệt, tên người gửi là người lập, trả lời về người lập.

Approval ghi dòng `EMAIL` loại `TURN` (mẫu `email_den_luot_duyet` v1) mỗi khi một bước mở: gửi người duyệt bước đó, CC người lập và những người đã duyệt các bước trước; câu mở đầu đổi theo việc đã có bước nào duyệt chưa (`email_buoc_cuoi` chỉ còn cho dòng `LAST_STEP` cũ). Loại `DAILY_REMINDER` (mẫu `email_nhac_viec` v1): nhắc việc 9h, một thư một người, liệt kê phiếu chờ duyệt và công việc chưa xong (tối đa 20 mỗi loại, kèm số còn lại). Approval ghi dòng `EMAIL` loại `APPROVED` (mẫu `email_phieu_da_duyet` v1) khi phiếu được duyệt xong (người duyệt cuối đã duyệt): gửi người lập, CC những người đã duyệt các bước, gửi từ hộp thư công ty; phiếu có giấy in PDF thì approval chờ file lưu xong mới xếp thư và gửi kèm `file_id` (id file trên CMS): nút "Xem Tờ trình" mở `/approval/file/<file_id>`; không có file thì thư không có nút.

**`FILE`** (loại `GENERATE_PDF`): payload `{template, version, file_name, data, fallback?, cms?}`; dựng PDF từ mẫu. Mẫu có class giấy (`document/paper`, interface `Paper`) thì `data` là phiếu nguyên trạng và class đó dựng dữ liệu cho mẫu; dựng hoặc in không được thì in `fallback` `{template, version, data}` nếu có. Mẫu khác in `data` như được gửi. Approval ghi dòng này khi một luồng Workflow Service được duyệt xong và có giấy: mẫu theo mã luồng trong bảng `document_template` bên approval (hiện `giay_de_nghi` cho DN_TT / DN_TU / DN_HU); mã khác không có PDF, approval không gửi `fallback`.

- Chưa cấu hình CMS: ghi vào thư mục `FILES_DIR` (mặc định `./files`), cùng tên thì ghi đè nên thử lại không sao.
- Có CMS (`CMS_URL`, `CMS_TOKEN`, `CMS_ROOT_FOLDER_ID`): đưa PDF thành văn bản trong kho tài liệu CMS, xem mục dưới.

### Kho tài liệu CMS

Comms là bên duy nhất ghi vào CMS (tạo thư mục, tải file, tạo văn bản). Approval quyết định tên và đường dẫn, gửi trong khối `cms` của payload:

```json
"cms": {
  "folder": [
    {"key": "LE:<legal_entity_id>", "code": "BOLTX", "name": "BOLTX – Công ty ..."},
    {"key": "PROJECTS", "name": "Dự án"},
    {"key": "PRJ:<project_id>", "code": "DA07", "name": "DA07 – Nhà máy A"}
  ],
  "name": "PD2026-000110 – Tờ trình ...",
  "doc_type": "PUBLIC",
  "fields": {"document_number": "PD2026-000110", "summary": "V/v ...", "issued_date": "2026-12-04"}
}
```

- `folder`: các tầng dưới thư mục gốc `CMS_ROOT_FOLDER_ID`. `key` ổn định (theo id, không theo tên), dùng để khoá. Một tầng được tìm trong CMS theo đúng `name`, không thấy thì theo `code` ở đầu tên (tên đúng bằng `code`, hoặc `code – …` / `code - …` có dấu cách hai bên; `DEMO` không khớp `DEMO-27 – …`). Tìm theo `code` mà tên khác thì chỉ việc `CMS`/`ENSURE_FOLDER` mới đổi tên thư mục cho khớp; file (`FILE`) mang tên lúc xếp hàng, có thể cũ hơn, nên chỉ dùng thư mục tìm được chứ không đổi tên. Không thấy nữa thì tạo, `level` = tầng cha + 1. Tầng không có `code` mà đổi tên thì sẽ ra thư mục mới.
- `name`: tên văn bản. Cùng thư mục, cùng tên thì cập nhật văn bản cũ (gắn file mới, CMS tự đưa file cũ vào thùng rác), không tạo văn bản thứ hai.
- `doc_type`: mặc định `CMS_DOC_TYPE` (`PUBLIC`). `fields`: các trường khác của `update-document`.
- Chưa có khối `cms` (payload hiện tại của approval): xếp tạm vào `Chưa phân loại/<yyyy-mm>` (không đặt theo tên công ty để khỏi trùng với thư mục pháp nhân của cây thật sau này), tên văn bản là `file_name` bỏ đuôi, `document_number` là `file_name` bỏ đuôi, `summary` là `data.subject`.

Chạy song song không tạo trùng:

- Mỗi tầng thư mục tìm-hoặc-tạo dưới khoá advisory của Postgres theo đường dẫn khoá (`pg_try_advisory_lock(hashtext('cms-folder:/LE:…/PROJECTS/…'))`). Hai file cùng vào một thư mục mới thì bên sau chờ rồi dùng lại; thư mục khác nhau không chờ nhau. Khoá giữ trên một kết nối riêng (không mở giao dịch), chờ tối đa `lockWait` (60s) rồi thử lại sau.
- Tìm-rồi-tạo văn bản chạy dưới khoá `cms-doc:<folder_id>/<tên>`.
- Mỗi id CMS trả về được ghi ngay vào cột `state` của dòng outbox: `cms_folder_id`, `cms_folder_path` (id thư mục của từng cấp, `[{key, id}]`), `cms_file_id`, `cms_document_id`. Thử lại thì bỏ qua bước đã xong: đã có `cms_document_id` thì không gọi gì, đã có `cms_file_id` thì không tải lại, đã có `cms_folder_id` thì dùng lại thư mục đó.
- Tải file và ghi `state` nằm ngoài khoá; trong khoá chỉ có lời gọi CMS, nên một khoá không bao giờ phải chờ thêm kết nối database. Trong cùng một instance, các bên chờ cùng khoá xếp hàng trong bộ nhớ, chỉ bên đang giữ khoá chiếm một kết nối.
- CMS từ chối rõ ràng khi tạo văn bản (4xx): xoá file vừa tải (`DELETE /files/{id}`), dòng `FAILED`. Lỗi 5xx hoặc mất phản hồi: giữ file (văn bản có thể đã trỏ tới nó), lần sau tìm văn bản theo tên rồi cập nhật.
- Chưa có bảng ghép (`cms_folder`, `cms_document`): CMS là nơi ghi nhận cái gì đã có, comms nhớ thư mục đã tìm trong bộ nhớ đến khi có bước lỗi.

Approval đọc id văn bản ở `approval.outbox.state->>'cms_document_id'` (dòng `DONE`).

**`CMS`** (loại `ENSURE_FOLDER`): payload `{cms: {folder: [...]}}`, cùng dạng như trên. Tìm hoặc tạo đường thư mục, chỉ đổi tên thư mục cuối (các cấp trên lấy tên lúc xếp việc, có thể đã cũ), ghi id thư mục cuối vào `state.cms_folder_id` và id từng cấp vào `state.cms_folder_path`. Approval ghi dòng này khi tạo hoặc đổi tên dự án và khi khởi động chuỗi; khi dòng thành `DONE`, trigger `outbox_apply_result` của approval chép id vào `project.cms_folder_id` / `chain.cms_folder_id`, và id cấp `LE:<id>` của mọi dòng (cả tờ trình) vào `legal_entity_cms`: gốc cây hồ sơ cho giao diện. Comms không ghi bảng nào của approval ngoài outbox. Chưa cấu hình CMS thì kênh này không chạy, dòng nằm chờ.

Upload mất phản hồi (đã lên CMS nhưng không nhận được id) thì lần thử lại tải lên file mới: CMS không chống trùng `/files`, nên có thể còn một file mồ côi trong kho file của CMS (không gắn văn bản nào).

Cần `NOTIFICATION_URL` và `NOTIFICATION_KEY`; thiếu một trong hai thì hai kênh này tắt và dòng vẫn nằm `PENDING`. Gốc URL từng môi trường và khoá xem trong tài liệu trên (khoá chỉ đặt vào biến môi trường hoặc `.env`, không vào repo). Thêm kênh: viết `OutboxHandler` mới (`channel()` + `handle()`), ném `IntegrationException.retryable/permanent` khi lỗi.

## Tạo PDF (tờ trình và các mẫu khác)

`DocumentService.render(template, version, data)` ghép dữ liệu vào mẫu rồi `PdfService` đổi sang PDF (OpenHTMLtoPDF, nhúng font). Service **không tính gì**: số tiền, bằng chữ, ngày, giờ ký đều do approval gửi sẵn dạng chuỗi hiển thị, mẫu chỉ đặt chỗ điền, mọi giá trị được thoát ký tự HTML. Trường nào người gửi bỏ qua thì hiện trống, không báo lỗi (trừ trường bắt buộc, xem dưới).

### Cấu trúc mẫu

```
templates/pdf/
├── _shared/
│   ├── base.css            kiểu chữ, màu, khổ giấy dùng chung
│   └── parts.html          đoạn dùng lại: header (logo, công ty, số văn bản), nation, signers (con dấu)
└── <mã_mẫu>/
    ├── v<n>.html           bố cục (XHTML + Thymeleaf; dữ liệu là `d`, css là `css`, logo là `logo`)
    ├── v<n>.sample.json    dữ liệu mẫu (phần `data`)
    └── v<n>.required.txt   các trường bắt buộc, mỗi dòng một đường dẫn dạng `company.name` (không bắt buộc có file)
```

- Chọn mẫu bằng `template` (chữ thường, số, `_`) và `version` trong payload của outbox. Sửa câu chữ, giao diện thì sửa thẳng file; mẫu cần dữ liệu khác thì ra `v2.html` (approval gửi `version` mới), `v1` giữ nguyên.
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

Quốc hiệu và tiêu ngữ cố định trong mẫu; logo ở `templates/logo/bolt-holdings.png`.

### Mẫu `giay_de_nghi` và `to_trinh_van_hanh` v1

Bản in A4 theo thiết kế (màn 17 và 21): Giấy đề nghị thanh toán / tạm ứng / hoàn ứng, và Tờ trình vận hành. Approval gửi phiếu nguyên trạng (`request__document_input`: `variant`, `request`, `company`, `project`, `requester`, `steps`, `payload`); comms đọc payload và tính trong `GiayDeNghiPaper` / `ToTrinhVanHanhPaper` như bản xem trước của FE: thành tiền, VAT (0/5/8/10, khác thì 0), tổng, bằng chữ (`PaperText`), cấn trừ tạm ứng, cột ký. Giá trị người dùng gõ sai được coi là thiếu, không báo lỗi. Mỗi người ký một ô "Ký bởi / Ngày ký / Chức vụ / Đơn vị"; người duyệt không có cột riêng nằm ở dòng `others`. `footer` là chân trang mỗi trang. Dữ liệu đã dựng mẫu ở `v1.sample.json` của từng thư mục; đầu vào mẫu ở `src/test/resources/paper/`.

Thêm một giấy: một class `Paper` (Spring tự nhận theo `template()` + `version()`), thư mục mẫu, `v1.sample.json`, `v1.required.txt` và test; sửa cách tính của giấy là build lại jar. Bên approval thêm giá trị vào check của bảng `document_template` rồi thêm dòng cho mã luồng.

Font phải có tiếng Việt, đặt qua `app.pdf.font-regular|font-bold|font-italic` (mặc định `classpath:fonts/TimesNewRoman-{Regular,Bold,Italic}.ttf`, đã có trong `src/main/resources/fonts/`, chép từ `times.ttf`, `timesbd.ttf`, `timesi.ttf` của Windows; muốn dùng font khác thì trỏ tới `file:/đường/dẫn.ttf`). Thiếu font thì lỗi dứt khoát. Test dùng Times New Roman của Windows.

### Thư mục mẫu (`TEMPLATE_DIR`)

Mẫu thư (`mail/`), mẫu PDF (`pdf/`), các trường bắt buộc (`*.required.txt`) và logo (`logo/`) **không nằm trong jar**: comms chỉ đọc từ thư mục `TEMPLATE_DIR` (mặc định `templates`, tính từ thư mục chạy: `templates/` của repo khi dev, `templates/` cạnh jar trên server vì `start.sh` chạy từ đó). Thiếu thư mục thì comms không khởi động.

- Sửa, thêm hay xoá file có hiệu lực từ lần gửi thư hoặc tạo PDF kế tiếp, không cần khởi động lại, không build lại.
- Mẫu sửa hỏng (sai cú pháp, sai biểu thức) hoặc thiếu file: dòng outbox `FAILED`, lỗi ghi ở `last_error`.
- Chỉ quản trị server được ghi vào thư mục: mẫu Thymeleaf chạy biểu thức bên trong comms.
- Font PDF vẫn nằm trong jar (xem trên).

## Cấu hình

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://127.0.0.1:5433/scratch` / `approval` / `approval` | Database chứa `<schema>.outbox` |
| `DB_INIT_SQL` / `DB_MIN_IDLE` / `DB_APP_NAME` | `SET idle_session_timeout = 0` / `2` / `comms-service` | Mỗi kết nối tự tắt `idle_session_timeout` (server cắt phiên rảnh sau 30 giây, ngắn hơn mức ping tối thiểu 30 giây của Hikari, nên lần ping nào cũng gặp kết nối chết và ghi WARN `Failed to validate connection`); giữ 2 kết nối rảnh; tên hiện ở `application_name` trong `pg_stat_activity`. Cần Postgres 14 trở lên, server cũ đặt `DB_INIT_SQL="SELECT 1"` |
| `PORT` | `8081` | Cổng HTTP (health, ping) |
| `OUTBOX_ENABLED` | `true` | `false`: không quét |
| `OUTBOX_SCHEMA` | `approval` | Schema của bảng outbox |
| `OUTBOX_POLL_INTERVAL` | `1s` | Chu kỳ quét |
| `OUTBOX_BATCH_SIZE` | `20` | Số dòng mỗi lần lấy |
| `OUTBOX_MAX_ATTEMPTS` | `8` | Quá số lần này thì `FAILED` |
| `OUTBOX_RETRY_DELAY` / `OUTBOX_MAX_RETRY_DELAY` | `10s` / `1h` | Backoff |
| `OUTBOX_LOCK_TIMEOUT` | `5m` | Hạn khoá dòng đang xử lý |
| `NOTIFICATION_URL` / `NOTIFICATION_KEY` | trống | Notification service |
| `TEMPLATE_DIR` | `templates` | Thư mục mẫu thư, mẫu PDF và logo (xem [Thư mục mẫu](#thư-mục-mẫu-template_dir)) |
| `MAIL_DEMO` | `false` | `true` trên môi trường thử gửi vào hộp thư thật: thư viết từ mẫu có `[DEMO] ` trước tiêu đề và dòng chữ đỏ báo đây là thư thử nghiệm |
| `MAIL_DEMO_CC` | trống | Chỉ khi `MAIL_DEMO=true`: các địa chỉ (cách nhau dấu phẩy) được CC vào **mọi** thư gửi đi, để theo dõi môi trường thử. Đã có trong người nhận thì không thêm; `cc` đủ 50 thì vào `bcc` |
| `MAIL_WEB_URL` | trống | Gốc web app mà nút trong thư mở tới (ví dụ `https://onebolt-uat.ufznwr.easypanel.host`, không có `/` cuối); đường dẫn phía sau nằm trong từng mẫu. Trống: thư không có nút |
| `FILES_DIR` | `./files` | Thư mục ghi file PDF đã tạo (khi chưa cấu hình CMS) |
| `CMS_URL` / `CMS_TOKEN` / `CMS_ROOT_FOLDER_ID` | trống | Kho tài liệu CMS (gốc API, ví dụ `https://<host>/api/cms`; Bearer token; id thư mục gốc "Hồ sơ phê duyệt"). Thiếu một trong ba thì không dùng CMS |
| `CMS_DOC_TYPE` | `PUBLIC` | `doc_type` mặc định của văn bản |
| `CMS_READ_TIMEOUT` | `20s` | Chờ CMS trả lời (khoá thư mục giữ trong lúc này, nên để ngắn) |

Database cần bảng theo `approval/database/table/outbox.sql`; service chỉ đọc và cập nhật dòng, không tạo bảng.

## Chạy

```bash
./mvnw spring-boot:run                      # dev, đọc biến môi trường như trên
./mvnw clean package                        # target/comms-service-0.0.1-SNAPSHOT.jar
```

Trên server: chép jar, `deploy/*` và thư mục `templates/` vào một thư mục, `cp .env.example .env && chmod 600 .env`, rồi `./start.sh`, `./restart.sh`, `./stop.sh` (giống gateway). Log ở `logs/comms-service.log`.

Bằng Docker (`deploy/docker/`):

```bash
./mvnw clean package && cp target/comms-service-0.0.1-SNAPSHOT.jar deploy/docker/ && cp -r templates deploy/docker/
cd deploy/docker && cp .env.example .env && docker compose up -d --build
```

`templates/` được mount chỉ đọc, sửa là có hiệu lực ngay. DB cùng máy: `host.docker.internal`.

Kiểm tra: `GET /actuator/health`, `GET /api/v1/system/ping`. Dòng kẹt xem bằng:

```sql
select channel, type, status, attempts, last_error from approval.outbox where status <> 'DONE' order by created_at;
```

## Chưa làm

- CMS: approval gửi khối `cms` (cây pháp nhân → dự án / luồng chung / phiếu lẻ), bảng ghép `cms_folder`/`cms_document` và báo id văn bản về bản ghi nghiệp vụ; API tải file trực tiếp (web → gateway → comms) dùng chung `CmsDocuments`. Chưa thử với CMS thật: hình dạng phản hồi của `/worker/update-document` và `/worker/documents` chưa có tài liệu, client tìm id ở `data.id` rồi `id`.
- Test cho `OutboxRepository` và khoá `PgCmsLocks` (cần Postgres).
- Cách đưa lại dòng `FAILED` về `PENDING` (hiện làm bằng SQL).
