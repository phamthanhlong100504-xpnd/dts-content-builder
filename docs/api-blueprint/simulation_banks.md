# API Blueprint — Ngân Hàng Mô Phỏng Card 01

Tài liệu mô tả source mới của module ngân hàng, kế thừa bản Content Builder authorization đã nghiệm thu. Ví dụ UUID và response rút gọn là minh họa; không dùng làm dữ liệu import thật. Practice và UI được tích hợp ở bước sau.

---

## Part 0 — Classification & Identity

- **API Name**: Simulation Bank Source, Resolve, Import and Publish.
- **API Type**: Admin và Internal backend source.
- **Module**: `content-builder`.
- **Feature**: Card 01 — ngân hàng 120 tình huống, 6 chương.
- **Related Tables**: `simulation_banks`, `simulation_chapters`, `simulation_scenarios` (migration V6).
- **Related Services**: Media xác minh tài nguyên; Practice đọc snapshot đã công bố.
- **Source of Truth**: `SimulationSourceCatalog`, `SimulationBankService`, `SimulationBankRepository`, `SimulationMediaClient`, `SimulationSourceAccess`.

---

## Part 1 — API Contract

### Endpoint, quyền và status

Prefix Admin: `/api/v1/content-builder/simulation-banks`. JWT Identity hợp lệ với subject UUID; cần đồng thời `ROLE_ADMIN` và permission bên dưới. Quyền được kiểm tại controller và service. Thành công `200 OK`, JSON trực tiếp theo DTO, không wrapper `data`; `Cache-Control: no-store`.

| Method | Path sau prefix | Permission | Request | Response |
|---|---|---|---|---|
| GET | `/source` | `simulation-scenarios:read` | Không | Source |
| GET | rỗng | `simulation-scenarios:read` | Không | Tối đa 100 Bank mới nhất, `created_at DESC, bank_version` |
| GET | `/{bankVersion}` | `simulation-scenarios:read` | Path version | Bank hoặc 404 |
| POST | `/resolve-media` | `simulation-scenarios:create` | Không | 120 Binding; không ghi DB |
| POST | `/imports` | `simulation-scenarios:create` | ImportRequest | Bank DRAFT, hoặc bản đã có nếu trùng manifest |
| POST | `/{bankVersion}/publish` | `simulation-scenarios:publish` | Path version | Bank PUBLISHED |

Header Admin: `Authorization: Bearer <ACCESS_TOKEN>`. Media yêu cầu thêm quyền đọc/quản lý private resource của Admin (`media:read`, `media:manage`). Không upload, di chuyển hoặc xóa object trong các API trên.

`bankVersion`: 1–96 ký tự, ký tự đầu chữ/số, còn lại chữ/số/`.`/`_`/`-`; không dùng các tên route dành riêng `current`, `source`, `imports`, `resolve-media`. Ví dụ `dts-simulation-120-card01-v1`.

### Source response

```json
{
  "contentVersion": "dts-simulation-120-video-v1",
  "assetVersion": "dts-simulation-120-mp4-v2",
  "scoringVersion": "scoring-<sha256-timeline>",
  "sourceSha256": "<sha256-source>",
  "assetManifestSha256": "<sha256-assets>",
  "chapters": [{"chapterId": 1, "name": "Giao thông trên đường đô thị", "totalScenarios": 29}],
  "totalScenarios": 120,
  "totalAssets": 240
}
```

Ví dụ rút gọn một chương; response thật đủ 6 chương với số lượng 29/14/20/10/17/30. SHA trả ra là giá trị thật; `<...>` chỉ là placeholder trong tài liệu.

### Binding và ImportRequest

```json
{
  "bankVersion": "dts-simulation-120-card01-v1",
  "bindings": [
    {"scenarioNumber": 1, "videoMediaId": "00000000-0000-4000-8000-000000000001", "thumbnailMediaId": "00000000-0000-4000-8000-000000000002"}
  ]
}
```

Ví dụ rút gọn một Binding. Request thật có đủ 120 scenarioNumber duy nhất 1–120 và 240 Media UUID khác nhau từ kết quả resolve của môi trường hiện tại. Không dùng UUID ví dụ/Git media-map cũ. Không nhận điểm, timeline, thời lượng hoặc URL từ client.

### Bank / Snapshot response

`Bank`: `snapshot`, `status` (`DRAFT`/`PUBLISHED`), `current` (boolean), `createdBy` (UUID), `createdAt` (ISO-8601), `publishedBy`, `publishedAt` (null khi DRAFT).

`Snapshot`: `bankVersion`, `contentVersion`, `assetVersion`, `scoringVersion`, `sourceSha256`, `assetManifestSha256`, `manifestSha256`, `chapters` (6), `scenarios` (120 theo scenarioNumber). Root bank/scoringVersion áp dụng cho toàn bộ tình huống trong snapshot. `manifestSha256` gắn source SHA, asset manifest SHA và Binding đã sort; không phụ thuộc thứ tự Binding request hoặc định dạng JSON của môi trường.

| Trường Scenario | Type | Description |
|---|---|---|
| `scenarioId` | UUID | Ổn định theo số nguồn, không phụ thuộc Media ID môi trường |
| `scenarioNumber`, `chapterId` | Integer | Số 1–120 và chương 1–6 |
| `title` | String | Tên nguồn |
| `durationMs` | Integer | Thời lượng container MP4 đã đo |
| `videoMediaId`, `thumbnailMediaId` | UUID | Media đã xác minh |
| `hazardSign`, `recognitionTip` | String | Dấu hiệu và gợi ý; Practice áp dụng quy tắc xem gợi ý/hiển thị phân tích đã duyệt |
| `scoringTimeline` | Object | `t5StartMs`, `t4StartMs`, `t3StartMs`, `t2StartMs`, `t1StartMs`, `t0EndMs` nguyên, tăng nghiêm ngặt |
| `video`, `thumbnail` | Asset | `logicalPath`, `fileName`, `mimeType`, `sizeBytes`, `sha256`, `durationMs`, `videoTrackDurationMs`, `videoCodec`; ba trường cuối null ở thumbnail |

Đơn vị wire là millisecond. Practice pin bankVersion/scoringVersion khi tạo lượt. Quy ước source: khoảng 5→2 điểm `[start,nextStart)`, khoảng 1 điểm gồm `t0EndMs`; ngoài cửa sổ/không phản ứng là 0. Content Builder chỉ cấp nội dung; không chấm hoặc ghi kết quả học viên tại các API này.

### Source nội bộ cho Practice

- GET `/api/v1/content-builder/internal/simulation-banks/current`.
- GET `/api/v1/content-builder/internal/simulation-banks/{bankVersion}`.
- Response Bank chỉ khi PUBLISHED; không có current, version thiếu hoặc DRAFT đều 404. Không trả signed URL.
- Header `X-DTS-Simulation-Source-Token`: JWT `HS256`, `typ=dts-service+jwt`, `iss=dts-practice`, `sub=simulation-bank-reader`, audience duy nhất `dts-content-builder`, `purpose=SIMULATION_SOURCE_READ`. Bắt buộc `iat`, `exp`, `jti`; lifetime tối đa 60 giây, skew 5 giây.
- Khóa riêng: `HMAC-SHA256(BASE64_DECODE(jwt.secret), UTF8("dts:content-builder:simulation-source:v1"))`. Không dùng trực tiếp khóa user hoặc khóa Exam Source. Không đưa service token/khóa cho frontend.
- Hoặc native JWT Admin có `simulation-scenarios:read`. Internal `permitAll` tại filter chỉ để đến bước xác minh source token ở controller, không mở public.

---

## Part 2 — Business Rules & Processing

1. **Source/Resolve**: kiểm checksum source đóng gói; Media PRIVATE/READY được tìm bằng filename/MIME, signed Range 206 và kích thước thực, toàn SHA-256; truy cập object bỏ chữ ký phải bị từ chối. Metadata size=0 của record cũ là chưa biết, vẫn phải đo Range và khớp toàn bytes. Nếu trùng tên, chọn bản khớp SHA; bytes giống hệt chọn UUID tăng dần. Các bản khác giữ nguyên. Không khớp trả 409.
2. **Import**: server dựng snapshot từ source; kiểm đủ 120 Binding và 240 ID khác nhau; xác minh tài nguyên trước transaction. Khóa advisory chung, lưu ngân hàng/6 chương/120 tình huống nguyên tử. Cùng version+manifest trả bản đã lưu; khác manifest 409. Không chỉnh snapshot tại chỗ, kể cả DRAFT.
3. **Publish**: kiểm lại tài nguyên trước transaction; khóa advisory chung, xác nhận manifest, bỏ cờ current cũ rồi công bố bản mới trong cùng transaction. Lỗi rollback toàn bộ, current cũ giữ nguyên. Gọi lại PUBLISHED trả bản đó, không đổi publishedAt hoặc kích hoạt lại bản cũ.
4. **Bảo vệ**: chỉ chấp nhận signed URL ở storage origin server cấu hình, không proxy/redirect; JWT user chỉ chuyển tới Media API. Không chuyển JWT tới MinIO. Không ghi token/URL/secret vào error response.
5. **Bảo toàn**: V6 tạo bảng/trigger/index simulation riêng; không sửa V2–V5 hay dữ liệu lý thuyết. DB trigger chặn sửa/xóa published và chặn công bố thiếu 6/120.

---

## Part 3 — Errors

Error JSON: `status`, `error`, `message`, `traceId`.

| HTTP | error | Điều kiện |
|---|---|---|
| 400 | `SIM-400` | JSON/version/Binding không hợp lệ |
| 401 | `Unauthorized` | Native JWT thiếu/sai/hết hạn, security envelope hiện có |
| 403 | `AUTH-403` | Thiếu role/permission hoặc source token sai |
| 404 | `SIM-404` | Bank thiếu/chưa published |
| 409 | `SIM-409` | Version khác manifest, metadata/bytes/private contract không khớp |
| 503 | `SIM-MEDIA-503` | Không xác minh được Media/storage, bank không công bố |
| 500 | `SIM-500` | Lỗi nội bộ; không trả SQL, URL có chữ ký hoặc secret |

Nếu mất phản hồi Import/Publish, GET theo bankVersion để đối chiếu trước khi gửi lại cùng request. Không tự tạo ngân hàng/version khác để xử lý timeout.

---

## Part 4 — Validation & Handoff

Candidate all-suite gồm regression authorization/theory cũ và test source, quyền API, chữ ký service JWT, HTTP Range/SHA/private/redirect, PostgreSQL V5→V6, idempotency, rollback, immutable, concurrent publish. Các test PostgreSQL dùng DB riêng trong container.

Source hiện đặt `spring.flyway.enabled=false`: cần áp dụng V6 tường minh trước khi import, không dựa vào restart. Với DB legacy có đủ bảng lý thuyết và history chỉ BASELINE1, dùng [runner V6 trong repo](../../tools/simulation-bank-migration/README.md); runner chỉ chạy file V6 và để Flyway ghi nhận version6, giữ lịch sử/schema/dữ liệu cũ. DB trống theo [LOCAL_SETUP](../LOCAL_SETUP.md). Chạy Plan → Import → Publish → Runtime bằng kế hoạch ngoài repo. Runtime kiểm native published source, chưa đại diện cho Practice playback/attempts hoặc nghiệm thu web Card 01. Handoff cho Practice dùng source nội bộ và các trường Snapshot ở Part 1; trình duyệt học viên không được gọi source đầy đủ timeline này.


### Bằng chứng nghiệm thu ngân hàng

- 225 tests backend và 10 tests nâng cấp legacy đều PASS, không skip/error/fail.
- DB legacy đã nâng cấp từ BASELINE1 sang BASELINE1 + SQL V6; checksum và dữ liệu/schema lý thuyết được xác minh giữ nguyên.
- Plan resolve đủ 120 tình huống/240 tài nguyên PRIVATE READY theo manifest v2; Import DRAFT, Publish PUBLISHED/current và runtime đọc current/pinned source PASS.
- Runtime kiểm native thiếu/sai JWT=401, internal anonymous=403, authorized Admin=200, version không có=404 và no-store.

Các kiểm tra service-token đã có trong JUnit; luồng Practice phát token source, playback ticket, lượt luyện và web vẫn cần nghiệm thu khi tích hợp Practice. Không dùng thành công của bước Content Builder để đánh dấu toàn bộ Card 01 hoàn tất.
