# comms-service

Đọc bảng `approval.outbox` và thực hiện việc nghiệp vụ đã xếp: gửi email, gửi thông báo, tạo PDF, lưu tài liệu lên CMS.
Không có API nghiệp vụ. Java 21, Spring Boot.

## Cách chạy việc

- Mỗi `OUTBOX_POLL_INTERVAL` lấy các dòng `PENDING` đến hạn (`FOR UPDATE SKIP LOCKED`, chạy nhiều instance được).
- Thành công: `DONE`. Lỗi tạm (mạng, 5xx, 401, 429): thử lại, giãn dần, tối đa `OUTBOX_MAX_ATTEMPTS`. Lỗi dứt khoát: `FAILED`, lý do ở `last_error`.
- Kết quả (id trên CMS) ghi vào `state` của dòng; trigger bên approval chép sang bảng nghiệp vụ. Comms chỉ ghi bảng outbox.

## Kênh

| `channel` / `type` | Làm gì |
|---|---|
| `EMAIL` | Gửi qua notification service. Có `render` thì tự viết thư từ `templates/mail/<mẫu>/v<n>.html` |
| `NOTIFICATION` | Gửi thông báo trong app (chống trùng theo `message_id`) |
| `FILE` / `GENERATE_PDF` | Dựng PDF từ `templates/pdf/<mẫu>/v<n>.html`; có CMS thì tạo thư mục, tải file, tạo văn bản; không có thì ghi vào `FILES_DIR` |
| `CMS` / `ENSURE_FOLDER` | Tìm hoặc tạo, đổi tên thư mục dự án / luồng trên CMS |

Mẫu thư, mẫu PDF và logo nằm trong `TEMPLATE_DIR`, không nằm trong jar: sửa là có hiệu lực ngay, không cần build lại.
Thêm kênh: viết một `OutboxHandler`.

## Cấu hình chính

| Biến | Ý nghĩa |
|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Database có `approval.outbox` |
| `NOTIFICATION_URL`, `NOTIFICATION_KEY` | Notification service; thiếu thì không gửi email, thông báo |
| `CMS_URL`, `CMS_TOKEN`, `CMS_ROOT_FOLDER_ID` | Kho tài liệu CMS; thiếu thì không dùng CMS |
| `TEMPLATE_DIR` | Thư mục mẫu (mặc định `templates`) |
| `MAIL_WEB_URL` | Gốc web cho nút trong thư; trống thì thư không có nút |
| `MAIL_DEMO`, `MAIL_DEMO_CC` | Môi trường thử: thêm `[DEMO]` vào tiêu đề, CC thêm người theo dõi |
| `PORT` | Cổng HTTP, mặc định `8081` |

Các biến khác và giá trị mặc định: `src/main/resources/application.yml`. Khoá chỉ đặt trong `.env`, không đưa vào repo.

## Chạy

```bash
./mvnw clean package     # target/comms-service-0.0.1-SNAPSHOT.jar
```

- Server: chép jar, `deploy/*` và `templates/` vào một thư mục, `cp .env.example .env`, rồi `./start.sh` / `./restart.sh` / `./stop.sh`.
- Docker: `deploy/docker/` (chép jar và `templates/` vào đó, `docker compose up -d --build`).
- Kiểm tra: `GET /actuator/health`. Dòng kẹt: `select channel, type, status, attempts, last_error from approval.outbox where status <> 'DONE';`
