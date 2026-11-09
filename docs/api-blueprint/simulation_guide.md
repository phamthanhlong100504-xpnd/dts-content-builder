# Hướng dẫn luyện mô phỏng — SIM-06 / Card 04

## Part 0 — Classification & Identity

Miền `guide` quản lý chữ của một trang `SIMULATION_GUIDE`; không tạo lượt luyện, ghi tiến độ, tính điểm hoặc sửa bank. Native base `/api/v1/content-builder/simulation-guide`; frontend gọi Gateway `/api/content-builder/v1/simulation-guide`. Dùng route Content Builder đã có.

Identity V13 cung cấp ba quyền `simulation-guides:read/update/publish`. API quản trị kiểm **ROLE_ADMIN và permission tương ứng**, cả ở controller và service. `current` yêu cầu JWT hợp lệ và `simulations:read`. Actor lấy từ subject UUID đã xác thực; không nhận actor trong body.

## Part 1 — API Contract

Success là DTO JSON trực tiếp như API bank, **không bọc `ApiResponse.data`**. Mọi success/domain error có `Cache-Control: no-store`. JWT lỗi trả 401; thiếu role/quyền trả 403.

| Method | Path | Quyền | Request / response |
| --- | --- | --- | --- |
| GET | `/current` | simulations:read | Query `licenseClass`, tùy chọn `bankVersion`, `userId`; trả Current |
| GET | `/admin` | Admin + guides:read | AdminSnapshot |
| GET | `/admin/preview` | Admin + guides:read | GuideRevision của nháp đã lưu, qua chính sách hiển thị |
| PUT | `/admin/draft` | Admin + guides:update | `{expectedRevision,schemaVersion:1,content}` → AdminSnapshot |
| POST | `/admin/publish` | Admin + guides:publish | `{expectedRevision}` → AdminSnapshot |
| GET | `/admin/versions` | Admin + guides:read | `{actorId,versions}`; tối đa 100 bản công bố gần nhất, giảm dần revision |
| GET | `/admin/versions/{revision}` | Admin + guides:read | Một bản công bố/lưu trữ đầy đủ, kể cả ngoài 100 bản gần nhất |

`guides:*` trong bảng là tên ngắn của `simulation-guides:*`, không phải permission thực tế khác.

### GuideRevision và nội dung

`GuideRevision`: `pageKey="SIMULATION_GUIDE"`, `schemaVersion=1`, `revision` số nguyên dương an toàn JavaScript, `status` DRAFT/PUBLISHED/ARCHIVED, `content`, `sectionOrder`, `updatedAt/updatedBy`, `publishedAt/publishedBy` (null cho DRAFT). Timestamp ISO UTC; actor của seed là `SYSTEM`, chỉnh sửa/công bố là UUID Identity.

`content` khớp `GuideContent` của frontend hiện tại:

| sectionOrder cố định | Trường nội dung | Số mục cố định schema 1 |
| --- | --- | --- |
| OVERVIEW | title, description, overview.description | Một khu vực |
| PRACTICE_STEPS | steps.title, steps.items | 4 |
| SCORING | scoring.title/description/illustrationTitle/illustrationNote/items/important | 3 |
| RECOGNITION | recognition.title/items/policy | 2 + policy |
| MODE_COMPARISON | comparison.title, practice/exam (badge,title,items) | practice 3; exam 2 |
| PRACTICE_NOTES | notes.title/items | 4 |
| CTA | cta.title/description/buttonLabel | Một khu vực |

Mỗi item là `{key,title,description}`. Mã và thứ tự lấy từ template schema 1, không cho đổi. Editor chỉ sửa các giá trị chữ. Backend từ chối trường thiếu/thừa, kiểu khác string, HTML, URI thực thi, URL, ký tự điều khiển không hợp lệ; tối đa 12.000 ký tự mỗi trường và 200.000 ký tự chữ mỗi tài liệu. Nháp được phép chuỗi rỗng nhưng phải đủ cấu trúc. Công bố yêu cầu mọi chữ bắt buộc có nội dung. Không nhận bank counts, scoring timeline, maxScore, trạng thái phát hành, permission, actor hoặc URL trong content/body.

`AdminSnapshot`: `{actorId,revision,draft,published,template,bank,preview,contentPolicy}`. `revision` là revision nháp hiện tại; draft luôn cùng số revision. `draft` và `published` chứa nội dung biên tập gốc; `preview` là nháp đã lưu qua chính sách hiển thị. `template` là bản mẫu đầy đủ. Dùng `preview` khi xem trước nội dung sẽ được hiển thị; phần nhập liệu vẫn dùng `draft.content`.

`Current`: `{scope:{userId,licenseClass,bankVersion},document,bank,contentPolicy}`. `document` chỉ có status PUBLISHED. `bank={bankVersion,chapterCount,scenarioCount,scoringLabels,mockExam:{available,notice}}`. Counts lấy từ snapshot bank PUBLISHED đang current, trong cùng transaction đọc với guide. `scoringLabels` có bảy nhãn giải thích Sớm/5/4/3/2/1/Muộn; không trả scoring timeline hoặc thời điểm video. Hạng được hỗ trợ giống Practice: B,C1,C,D1,D2,D,BE,C1E,CE,D1E,D2E,DE. `userId`, nếu truyền, phải đúng JWT; `bankVersion`, nếu truyền, phải là bank hiện hành. Trang hướng dẫn dùng bank hiện hành, không pin hướng dẫn vào bank lịch sử của lượt luyện.

### Chính sách Thi thử trước Card 05

`contentPolicy="MOCK_EXAM_UNAVAILABLE_V1"`, `bank.mockExam.available=false`. `current.document.content.comparison.exam` và `preview.content.comparison.exam` được backend chiếu sang nội dung “Chưa khả dụng”, độc lập chữ Admin lưu để chuẩn bị tương lai. Dữ liệu biên tập và lịch sử gốc vẫn được bảo toàn; công bố chữ không bật thi thử. Chính sách này chỉ thay đổi khi backend thi thử đã được triển khai và nghiệm thu ở Card 05–06; không lấy `examAvailable` của thi lý thuyết làm trạng thái thi mô phỏng.

Frontend current có thể dùng ngay `document.content`; không thay bằng `published.content` từ API Admin. Preview từ nội dung chưa lưu cần áp cùng chính sách trạng thái từ backend hoặc yêu cầu lưu nháp rồi đọc `/admin/preview`. Không thêm nút điều hướng vào chức năng thi thử khi capability false. Backend không nhận link từ editor; CTA điều hướng cố định trong frontend.

### Lỗi

| HTTP / error | Ý nghĩa và xử lý |
| --- | --- |
| 400 / GUIDE-400 | Body/schema/required text/revision không hợp lệ; hiển thị validation |
| 401 | JWT thiếu/sai/hết hạn; xử lý phiên đăng nhập |
| 403 / GUIDE-403 hoặc GUIDE-403-LICENSE | Thiếu role/quyền, scope user sai hoặc hạng không hỗ trợ |
| 404 / GUIDE-404-UNPUBLISHED | Không có bản công bố; trạng thái riêng, không dùng mock/template thay thế |
| 404 / GUIDE-404 | Version lịch sử không tồn tại |
| 409 / GUIDE-409 | Nháp đã đổi; tải lại AdminSnapshot và yêu cầu người dùng đối chiếu, không tự ghi đè |
| 409 / GUIDE-409-BANK | Bank scope đã đổi; tải lại bank/current scope |
| 503 / GUIDE-503 | Bank/schema/storage chưa sẵn sàng; kiểm dịch vụ và migration; tải trạng thái trước khi thử lại write |
| 500 / GUIDE-500 | Lỗi bất ngờ; không đưa thông tin DB ra response |

Error có `{status,error,message,traceId}`. FE map HTTP/error sang UNPUBLISHED, CONFLICT, FORBIDDEN, UNAUTHORIZED, VALIDATION, UNAVAILABLE hoặc UNKNOWN như `SimulationGuideError` đang có.

## Part 2 — Processing Specification

`GuideController → GuideAccess/GuideContent → GuideService → GuideRepository`; bank đọc qua `SimulationBankRepository.current` hiện có. Không gọi Media, Practice, Progress hoặc Result.

Save giữ khóa hàng singleton trong transaction, kiểm expectedRevision, tăng revision rồi cập nhật nháp/audit. Publish giữ cùng khóa, kiểm revision và nội dung đầy đủ, archive publication hiện tại rồi insert snapshot mới trong **một transaction**. Lỗi insert hoặc validation không làm mất bản đang hiển thị. Publish lặp lại cùng revision đã active trả cùng bản/audit; publish revision cũ sau khi nháp đổi trả 409. Nháp vẫn giữ nội dung để tiếp tục sửa. Lưu lặp với revision cũ trả 409; frontend cần đọc lại sau timeout để xác định trạng thái trước khi gửi tiếp.

Khôi phục: đọc version cũ, gửi content đó vào PUT draft với expectedRevision **hiện tại**, xem trước rồi công bố revision mới. Không sửa/đặt active lại lịch sử cũ. `versions` không chứa các lần save nháp chưa công bố và không có hai entry trùng revision.

Đọc Admin/current dùng transaction READ ONLY / REPEATABLE READ, không cache nội dung trong service. Chỉ template schema cố định được giữ trong bộ nhớ; publication/nháp/counts luôn đọc DB. Publish xong reload current nhận bản mới, không cần build lại frontend.

## Part 3 — Data Interaction

V7 tạo `simulation_guide_page` (nháp singleton), `simulation_guide_versions` (snapshot công bố/lưu trữ), unique partial index một publication mỗi page và trigger bảo vệ lịch sử. Seed đầy đủ tiếng Việt revision 1 đã công bố; chữ seed trùng `simulation-guide/template-v1.json`. V7 không sửa bảng bank, theory, scoring hoặc dữ liệu học viên. V2–V6 và tool V6 cũ giữ nguyên.

Database local đã quan sát là lịch sử legacy BASELINE1 + V6. Dùng runner mới `tools/simulation-guide-migration/Run-GuideV7.py` với candidate Check đúng payload: Check chỉ đọc trước, Migrate riêng sau khi Check đạt. Runner xác minh lịch sử đầy đủ V2–V6 **hoặc** baseline1+V6, checksum cũ, source V6/V7, schema hiện có, rồi chỉ áp dụng V7. Không baseline/repair/clean hay chạy lại V2–V6. Kết nối Check đặt read-only; trước/sau đối chiếu toàn bộ bảng cũ, bank/theory và history. Không sửa tool V6 hoặc ghi SQL thủ công để đổi history.

## Part 4 — Operational Notes & Acceptance

Trình tự: candidate Java21/Gradle/PostgreSQL tests → Apply/Verify source → DbCheck read-only → DbMigrate V7 riêng → restart Content Builder từ source mới → runtime native/Gateway bằng Admin + learner → gửi contract/response thực cho frontend. Check/Apply không chạy DB đang dùng. Chưa có DB/UI/runtime acceptance chỉ từ việc test candidate đạt.

Bộ mới kiểm cấu trúc/XSS/quyền JWT, ROLE_ADMIN + quyền từng action, actor/scope, bank động/Thi thử chưa phát hành, nhiều lần save, conflict đồng thời, publication idempotent, rollback, reopen/persistence, restore/history immutable, migration full/legacy/checksum/partial schema và bảo toàn theory/bank. Chạy cùng 13 lớp regression hiện có của repo. Runtime phải kiểm save không lộ nháp, publish đọc lại qua Gateway, learner bị chặn mọi action Admin, forged/missing JWT, conflict và hồi phục publication sau probe. Test chức năng và giao diện SIM-06/Admin do phía frontend nghiệm thu sau bàn giao.


## Release projection follow-up — 2026-11-04

The released Card05/06 backend now advertises mockExam.available=true and contentPolicy=MOCK_EXAM_RELEASED_V1. The current learner document and saved admin preview project the server-controlled released exam comparison for RANDOM/PRESET; existing stored drafts/publications, revision numbers, audit fields and history are not rewritten. Raw history remains historical. The DTO retains mockExam {available,notice}; no field shape or permissions change. Environment rollback may set simulation.guide.mock-exams-released=false; availability, policy, template and current/preview comparison then all agree with the unavailable state. This is release capability, not an uptime or per-user permission probe. Browser/video acceptance is separate.
