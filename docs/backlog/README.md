# Backlog Cải thiện & Tối ưu — `dts-content-builder`

Thư mục này lưu lại các hạng mục bảo mật và hạ tầng đã được phát hiện nhưng **cố ý tạm hoãn** vì có tác động đồng loạt tới nhiều microservice khác đang dùng chung PostgreSQL hoặc `JWT_ACCESS_SECRET`.

| # | Hạng mục | Mức độ | Lý do tạm hoãn | Chi tiết |
|---|---|---|---|---|
| 01 | Xoay vòng `DB_PASSWORD` (Postgres dùng chung), `JWT_ACCESS_SECRET` toàn cụm & bật lại Flyway | **CRITICAL** | `dts-postgres` (`5434`) đang phục vụ nhiều service (`dts-identity`, `dts-media`, `dts-content-builder`, `dts-practice`, ...); `JWT_ACCESS_SECRET` dùng chung giữa `dts-identity`, `dts-practice`, `dts-examination`, `dts-media`, `dts-content-builder` | [01_shared_secrets_and_postgres_rotation.md](01_shared_secrets_and_postgres_rotation.md) |
