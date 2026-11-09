# Chạy Content Builder từ source của nhóm

Tài liệu cập nhật tới bước ngân hàng mô phỏng Card 01 ngày 01/11/2026. Các migration V2–V5 giữ nguyên; V6 tạo miền simulation riêng. Source không chứa bản sao database hoặc Media ID của môi trường khác.

## Thành phần cần có

- JDK 21; dùng Gradle Wrapper `gradlew.bat` trên Windows hoặc `./gradlew` trên Linux. Không cần cài Gradle riêng.
- PostgreSQL; môi trường local DTS dùng cổng host 5435 cho Content Builder, database `content-builder`.
- Identity để đăng nhập lấy JWT; Gateway cổng 8888 để giao diện gọi API; Media và storage của Media để hiển thị ảnh.
- Python 3 để nạp bộ dữ liệu từ `data/` bằng các công cụ trong `tools/`.
- Examination cần source đọc ngân hàng câu hỏi nội bộ. Hai service phải dùng cùng JWT root secret của môi trường đó.

`docker-compose.prod.yml` chỉ khởi chạy ứng dụng Content Builder. Nó không tạo PostgreSQL, MinIO, Media, Identity hoặc tự import nội dung. Build Java thành công không đồng nghĩa database đã có nội dung.

## Checkout đúng code

Nhóm dùng commit/nhánh đã tích hợp đủ bộ 600 câu, internal exam source và reference content; checkout `main` cũ sẽ chưa có các phần này. Sau khi PR được merge, thành viên mới có thể clone repo và checkout `main` mới.

`.agents` là submodule tài liệu đã có trong lịch sử Git; không xóa gitlink hoặc `.gitmodules` trong đợt bàn giao này. Submodule không phải dependency của Gradle build hiện tại.

## Database có sẵn và database trống là hai trường hợp khác nhau

**Máy đã có database đang sử dụng:** không chạy lại bootstrap V2–V5 và không import lại tùy tiện. Giữ dữ liệu, migration history và cấu hình đã hoạt động. Rà soát schema/history trước mọi nâng cấp.

**Máy mới, database trống:** tạo đúng database Content Builder bằng quy trình của nhóm. Dùng tài khoản PostgreSQL của môi trường mới, không dùng thông tin đăng nhập mặc định ghi trong source.

File `src/main/resources/application.yaml` hiện đặt `spring.flyway.enabled=false` và `hibernate.ddl-auto=update`. Vì vậy đặt SQL trong thư mục migration chưa làm SQL tự chạy. Chế độ khởi chạy bên dưới tắt Hibernate DDL để schema chỉ được tạo bởi lệnh SQL rõ ràng.

V3 dùng `trigger_set_updated_at()` trước khi V4 định nghĩa hàm. File tiền đề `docs/sql/00__bootstrap_trigger_set_updated_at.sql` cung cấp đúng thân hàm từ V4, kiểm tra tên database và từ chối database `public` đã có bảng. Các migration V2–V5 không bị sửa.

Trên Windows PowerShell, từ thư mục repo, khi đã có `psql.exe` và cấu hình `PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER` cùng cơ chế cấp mật khẩu PostgreSQL của nhóm:

```powershell
# Chỉ dành cho database Content Builder MỚI, TRỐNG.
# Ví dụ local; thay bằng thông tin database mới đã được cấp.
$env:PGHOST = 'localhost'
$env:PGPORT = '5435'
$env:PGDATABASE = 'content-builder'
$env:PGUSER = 'postgres'

psql.exe -X -v ON_ERROR_STOP=1 --single-transaction `
  -v "expected_db=$env:PGDATABASE" `
  -f docs/sql/00__bootstrap_trigger_set_updated_at.sql `
  -f src/main/resources/db/migration/V2__init_question_schema.sql `
  -f src/main/resources/db/migration/V3__init_chapter_schema.sql `
  -f src/main/resources/db/migration/V4__init_learning_program_schema.sql `
  -f src/main/resources/db/migration/V5__add_reference_content_tables.sql `
  -f src/main/resources/db/migration/V6__add_simulation_banks.sql
if ($LASTEXITCODE -ne 0) { throw 'Bootstrap failed; stop and review the SQL error.' }
```

Nếu dùng client `psql` trong container, có thể sao chép riêng các file SQL vào một thư mục tạm của container PostgreSQL đã chọn và chạy cùng một lệnh `psql`, giữ nguyên thứ tự, `--single-transaction`, `ON_ERROR_STOP` và `expected_db`. Không đổi sang container/database của service khác.

Bootstrap này tạo schema bằng các file checked-in nhưng **không tạo Flyway history**. Không bật Flyway tự động trên database đã bootstrap theo cách này. Muốn chuyển cách quản lý migration phải có kế hoạch baseline/nâng cấp riêng. V5 không phải script chạy lặp trên database đã có hai bảng reference content.

Các bảng sau bootstrap V2–V6: `questions`, `question_options`, `chapters`, `question_blocks`, `learning_programs`, `chapter_blocks`, `traffic_signs`, `memory_tips` và ba bảng `simulation_banks`, `simulation_chapters`, `simulation_scenarios`. Việc SQL chạy thành công trên database mới vẫn phải được xác nhận tại máy nhận; đợt rà soát Git không chạy database.

## Khởi chạy ứng dụng trên máy mới

Mở PowerShell riêng. Đặt biến trong phiên này; không ghi bí mật vào file Git. JWT secret phải lấy đúng từ cấu hình được nhóm cấp, không tự tạo một secret khác với Identity/Examination.

```powershell
Set-Location 'D:\DTS\dts-content-builder'
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:5435/content-builder'
$env:SPRING_DATASOURCE_USERNAME = 'postgres'
$env:SPRING_FLYWAY_ENABLED = 'false'
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'none'
$env:EUREKA_CLIENT_ENABLED = 'false'

# Nhập bí mật ẩn; chỉ chuyển thành chuỗi trong môi trường tiến trình con.
function Read-ProcessSecret([string]$Prompt) {
    $value = Read-Host $Prompt -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($value)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}
$env:SPRING_DATASOURCE_PASSWORD = Read-ProcessSecret 'PostgreSQL password'
$env:JWT_SECRET = Read-ProcessSecret 'Shared Base64 JWT root secret of this environment'
try {
    .\gradlew.bat bootRun
} finally {
    Remove-Item Env:SPRING_DATASOURCE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:JWT_SECRET -ErrorAction SilentlyContinue
}
```

`JWT_SECRET` ở đây trực tiếp override Spring property `jwt.secret`. Cấu hình hiện có còn tham chiếu `JWT_ACCESS_SECRET`; không tự thay giá trị đang dùng giữa các service. Ứng dụng nghe cổng 8082. Trên máy đang hoạt động, giữ cách khởi chạy đã được xác nhận; không cần khởi động lại chỉ để commit code.

Gateway chạy Java trực tiếp trên Windows cần `CONTENT_BUILDER_SERVICE_URL=http://localhost:8082`. Examination dùng `CONTENT_BUILDER_URL=http://localhost:8082` cho client riêng; đây là hai tên biến của hai repo khác nhau. Cấu hình các service còn lại theo hướng dẫn tổng thể DTS.

## Nạp nội dung để giao diện có dữ liệu

Source có 600 câu, 6 chương, 318 ảnh câu hỏi, 221 biển báo/221 ảnh và 12 mẹo. Chúng là dữ liệu nguồn, chưa phải các hàng trong database hoặc object trong MinIO của máy mới.

Thứ tự nạp:

1. Media của môi trường mới có schema/policy phù hợp và storage sử dụng được. Bộ biển báo cần policy `TRAFFIC_SIGN` ở repo Media.
2. Upload 318 ảnh câu hỏi bằng `tools/upload_question_images_2026.py` để lấy Media UUID của môi trường mới.
3. Publish 600 câu bằng `tools/publish_questions_2026.py`, rồi 6 chương bằng `tools/publish_chapters_2026.py`.
4. Upload 221 ảnh biển báo bằng `tools/upload_traffic_sign_images.py`.
5. Publish biển báo bằng `tools/publish_traffic_signs_2026.py` với map ảnh vừa tạo.
6. Publish 12 mẹo bằng `tools/publish_memory_tips_2026.py`.

Đọc `CONTENT_BUILDER_SERVICE_GUIDE.md` cho bộ 600 câu và `DEPLOY_REFERENCE_CONTENT.md` cho biển báo/mẹo. Các publisher yêu cầu tài khoản và quyền phù hợp; công cụ upload yêu cầu token Media.

Map/checkpoint là trạng thái riêng theo môi trường: giữ ở ngoài repo, lưu lại để chạy tiếp khi bị ngắt. Không xóa checkpoint để nhập lại từ đầu, không chép Media UUID từ máy khác và không commit JWT, database dump hoặc MinIO object state. Không chạy lại `prepare_question_bank_2026.py` trên bản release đã chốt vì công cụ đó tái tạo JSON.

Khi code đã push, thành viên khác vẫn cần hoàn thành cấu hình, schema, upload và publish ở môi trường của họ. Riêng repo Content Builder không tái tạo toàn bộ trạng thái Identity, Media, Practice, Examination, Progress và Result của máy hiện tại.

## Authorization cho bước nền mô phỏng

Sau khi apply/verify source, chạy lại Content Builder bằng cấu hình local đang dùng (port8082). `jwt.secret` phải là khóa access của Identity; `jwt.issuer` mặc định `dts-identity-service`, cấu hình `JWT_ISSUER` nếu issuer của môi trường khác. Token mới phải có exp, sub UUID canonical và hai claim roles/permissions là mảng; đăng nhập lại nếu đang dùng token cũ không đủ claim. Không gửi khóa hoặc JWT trong log bàn giao.

Bước này không đổi schema/seed, không có migration mới, không gọi importer DB trực tiếp. V2–V5 và dữ liệu lý thuyết giữ nguyên. Simulation detail/evaluate được giới hạn cho ADMIN + `simulation-scenarios:read`, không thay cho API attempt học viên của Practice. Bước ngân hàng 120 tình huống sẽ có migration riêng trước khi áp dụng DB.


## Ngân hàng mô phỏng Card 01

### Schema và migration trước khi import

`spring.flyway.enabled=false` trong source hiện tại: chỉ restart Content Builder **không tự chạy V6**. File `V6__add_simulation_banks.sql` phải có trong checkout trước khi áp dụng DB. Giữ nguyên V2–V5 và checksum cũ.

- **DB trống:** dùng trình tự bootstrap V2–V6 ở trên, với `hibernate.ddl-auto=none` khi khởi động; bootstrap SQL không tự tạo Flyway history.
- **DB legacy đã có đủ tám bảng lý thuyết, history chỉ BASELINE1:** dùng runner trong `tools/simulation-bank-migration`. Runner chỉ cấp V6 cho Flyway, kiểm dữ liệu/schema cũ trước/sau và ghi nhận V6 bằng Flyway. Cấu hình ứng dụng giữ nguyên.
- **DB đã có BASELINE1 và đúng SQL V6:** runner xác minh checksum/schema, chạy lại Migrate không thực thi lại V6.
- **History khác hoặc schema dở dang:** runner dừng để rà soát theo môi trường. Không dùng bootstrap dành cho DB trống trên DB đã có dữ liệu; không sửa history bằng SQL tay hoặc ghi giả các version V2–V5.

Từ repo local chuẩn cổng5435/database content-builder:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools/simulation-bank-migration/Run-ContentBankV6.ps1 -Mode Upgrade
```

Upgrade chạy 10 test PostgreSQL trong container riêng, kiểm DB thật chỉ đọc, rồi chỉ Migrate nếu mọi kiểm tra đạt. `Check` và `Migrate -CheckAudit <AuditPath>` dùng khi cần tách từng bước. Runner tạo project/build/audit ngoài repo, dùng đúng JDK21 Gradle resolve, không cần ZIP cũ hoặc source-kit của người khác. Xem [hướng dẫn runner](../tools/simulation-bank-migration/README.md).

Không bật Flyway quét toàn bộ source trên DB legacy chỉ có baseline1 khi V2–V5 đã tồn tại nhưng chưa được ghi SQL history; việc chuẩn hóa toàn bộ lịch sử cũ là công việc riêng.

### Dịch vụ và quyền

Identity đã chạy V12; Admin có `simulation-scenarios:read/create/publish` và `media:read/manage`. Giữ Media, MinIO và Content Builder chạy. Video cũ PRIVATE ở bucket `media` tiếp tục dùng; upload mới có thể ở `media-private`.

Origin server: `simulation.media-origin` mặc định `http://127.0.0.1:8080`, `simulation.storage-origin` mặc định `http://127.0.0.1:9000`. Với Docker, đặt origin truy cập được từ container và khớp hostname của signed URL. Không lấy origin từ request hoặc ghi credential vào URL.

### Công bố và bàn giao

Sau khi schema V6 có đủ, chạy Plan để resolve 240 Media ID theo manifest v2 và lưu kế hoạch ngoài repo; Import tạo DRAFT rồi Publish. Runtime kiểm bản PUBLISHED hiện hành, pinned version, hash và quyền đọc. Mỗi môi trường tự nạp media/publish theo source và lấy UUID của chính môi trường đó; không chép UUID local của thành viên khác vào code/migration.

Bước đã nghiệm thu gồm 225 backend tests, 10 test migration legacy, áp dụng V6 qua Flyway, Plan 120/240, Import DRAFT, Publish PUBLISHED/current và runtime native/internal Admin. Đây là nghiệm thu ngân hàng Content Builder, không bao gồm Practice attempts/playback hoặc web SIM-01/02/03. Hợp đồng consumer: [simulation_banks.md](api-blueprint/simulation_banks.md).

Sau bản chốt tài liệu/công cụ, bộ patch cũ được giữ làm bằng chứng lần triển khai; kiểm source hiện tại bằng kit handoff mới. Các API và version nội dung/chấm điểm không đổi vì phần này không sửa Java backend hoặc SQL.
