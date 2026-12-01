# 01 — Xoay vòng `DB_PASSWORD` dùng chung, `JWT_ACCESS_SECRET` & Flyway Baseline

**Mức độ:** CRITICAL  
**Trạng thái:** Đã tách secret khỏi `application.yaml` & `docker-compose.prod.yml`, và chuẩn bị `/dts/content-builder/.env` trên VPS với giá trị hiện hành để không làm gián đoạn các service khác. Còn lại bước xoay vòng (rotate) bí mật toàn cụm.

---

## 1. Tại sao chưa xoay vòng đơn lẻ trên `dts-content-builder`?

* **`DB_PASSWORD` (user `postgres` trên `dts-postgres:5434`):** Dùng chung cho nhiều database trên cùng container Postgres (`dts_identity`, `media`, `content-builder`, `dts_practice`, ...). Khi nâng cấp riêng, nên tạo DB user riêng cho từng service:
  ```sql
  CREATE USER dts_content_builder_user WITH PASSWORD '<strong-random-password>';
  GRANT ALL PRIVILEGES ON DATABASE "content-builder" TO dts_content_builder_user;
  GRANT ALL ON SCHEMA public TO dts_content_builder_user;
  ```
* **`JWT_ACCESS_SECRET`:** Dùng chung để verify Access JWT từ `dts-identity` và dẫn xuất service token cho `dts-examination` (`ExamSourceAccess`) và `dts-practice` (`SimulationSourceAccess`). Cần đổi đồng loạt trên tất cả service + GitHub Secrets trong một lần bảo trì.

## 2. Kích hoạt lại Flyway có kiểm soát
* Trên VPS hiện tại DB đã áp dụng schema tới `V20` nhưng chưa có bảng `flyway_schema_history`. Nếu muốn bật lại Flyway (`FLYWAY_ENABLED=true`) về sau, bật `baseline-on-migrate: true` với `baseline-version: 20` để Flyway bỏ qua `V2`–`V20` đã có sẵn.
