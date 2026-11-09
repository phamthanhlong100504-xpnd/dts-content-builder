# Migration V6 trên DB Content Builder legacy

Runner này đi cùng repo để thành viên khác dùng được khi checkout code, không phụ thuộc ZIP/source-kit trên máy người tạo.

## Phạm vi được hỗ trợ

- PostgreSQL local publish5435→5432, database `content-builder`.
- Tám bảng lý thuyết đã tồn tại; `flyway_schema_history` chỉ BASELINE version1, hoặc BASELINE1 + đúng SQL V6 đã chạy.
- File `src/main/resources/db/migration/V6__add_simulation_banks.sql` đã có trong checkout và khớp SHA256 đã review.

DB trống dùng bootstrap V2–V6 trong [LOCAL_SETUP](../../docs/LOCAL_SETUP.md). History khác, schema dở dang hoặc port/DB khác cần được rà soát theo môi trường; runner không tự baseline/repair/clean.

## Chạy

Từ root repo, khi JDK21/Python3/Docker Desktop và container DB đang chạy:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools/simulation-bank-migration/Run-ContentBankV6.ps1 -Mode Upgrade
```

Upgrade thực hiện tuần tự:

1. Tạo project tạm bên ngoài repo, chạy 10 test PostgreSQL container riêng.
2. Kết nối DB thật bằng chế độ chỉ đọc, kiểm history/schema/checksum và chụp hash dữ liệu/schema cũ.
3. Chỉ Migrate nếu Check PASS, dùng đúng AuditPath và XML của lần Check đó.
4. Kiểm ba bảng/hai hàm mới, history V6 và hash dữ liệu/schema cũ sau nâng cấp.

Flyway chỉ được cấp thư mục chứa V6, tự ghi checksum và history của chính V6; không chạy lại V2–V5 hoặc tạo bản ghi giả cho chúng. Ứng dụng giữ `spring.flyway.enabled=false` trong quy trình legacy này. Khi V6 đã được ghi đúng, chạy lại Migrate trả `MigrationsExecuted=0` và giữ dữ liệu đang có.

Tách hai bước khi cần:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools/simulation-bank-migration/Run-ContentBankV6.ps1 -Mode Check
powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools/simulation-bank-migration/Run-ContentBankV6.ps1 -Mode Migrate -CheckAudit 'D:\DTS-audits\simulation-content-v6-upgrade\<AuditPath-Check-PASS>'
```

Có thể truyền `-ContentRoot`, `-AuditRoot`, `-Container`, `-PythonExe`. Java chạy bằng launcher JDK21 Gradle resolve. Công cụ dùng cấu hình PostgreSQL của đúng container; password không được in hoặc ghi log. Nếu không có password trong env container, công cụ hỏi password PostgreSQL ẩn.

## Kết quả và bảo toàn

Kết quả cần `Passed=true`, `Version6Recorded=true`, `ExistingHistoryRowsUnchanged=true`, `TheoryRowsAndSchemaUnchanged=true`. Source và Git được chụp hash trước/sau; build, test và audit đều ở ngoài repo. Runner không khởi động Spring/Hibernate hoặc import/publish ngân hàng.

Phần Java/Flyway, Gradle và 10 test giữ nguyên bytes từ bộ nâng cấp đã chạy thành công trên DB legacy. Python/PowerShell đã được chỉnh thành công cụ dùng trực tiếp từ repo; kiểm tra source dựa vào Git root, exact V6 và snapshot file/Git, không dựa vào fingerprint ZIP cũ. Các bản build hoặc thay đổi source trong lúc chạy sẽ được phát hiện.

Sau schema migration, theo contract [simulation_banks.md](../../docs/api-blueprint/simulation_banks.md) để resolve media và import/publish tại môi trường đó. Không chép Media UUID/JWT/DB dump từ môi trường khác vào source.
