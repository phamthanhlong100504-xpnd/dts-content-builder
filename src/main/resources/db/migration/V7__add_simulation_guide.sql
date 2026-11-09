-- Card 04: guide prose is independent from published banks, scoring, attempts and results.
CREATE TABLE simulation_guide_page (
    page_key VARCHAR(32) PRIMARY KEY CHECK (page_key = 'SIMULATION_GUIDE'),
    revision BIGINT NOT NULL CHECK (revision BETWEEN 1 AND 9007199254740991),
    schema_version INTEGER NOT NULL CHECK (schema_version = 1),
    content JSONB NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(64) NOT NULL CHECK (length(updated_by) > 0)
);
CREATE TABLE simulation_guide_versions (
    page_key VARCHAR(32) NOT NULL REFERENCES simulation_guide_page(page_key),
    revision BIGINT NOT NULL CHECK (revision BETWEEN 1 AND 9007199254740991),
    schema_version INTEGER NOT NULL CHECK (schema_version = 1),
    content JSONB NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PUBLISHED', 'ARCHIVED')),
    updated_at TIMESTAMPTZ NOT NULL,
    updated_by VARCHAR(64) NOT NULL CHECK (length(updated_by) > 0),
    published_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_by VARCHAR(64) NOT NULL CHECK (length(published_by) > 0),
    PRIMARY KEY (page_key, revision)
);
CREATE UNIQUE INDEX uq_simulation_guide_current ON simulation_guide_versions(page_key) WHERE status = 'PUBLISHED';
INSERT INTO simulation_guide_page(page_key,revision,schema_version,content,updated_by)
VALUES ('SIMULATION_GUIDE',1,1,$guide$
{
  "title": "Hướng dẫn luyện mô phỏng",
  "description": "Tìm hiểu cách quan sát, ghi nhận phản ứng và xem lại kết quả trước khi bắt đầu luyện tập.",
  "overview": {
    "description": "Các tình huống được tổ chức theo chương trong ngân hàng mô phỏng đã công bố. Số chương và tình huống hiển thị bên dưới được cập nhật từ ngân hàng hiện hành."
  },
  "steps": {
    "title": "Cách luyện một tình huống",
    "items": [
      {
        "key": "SELECT_SCENARIO",
        "title": "Chọn tình huống",
        "description": "Chọn chương và tình huống muốn luyện, sau đó bắt đầu lượt luyện mới."
      },
      {
        "key": "OBSERVE",
        "title": "Quan sát video",
        "description": "Theo dõi diễn biến giao thông và quan sát các yếu tố có thể dẫn đến nguy hiểm."
      },
      {
        "key": "FIRST_RESPONSE",
        "title": "Ghi nhận phản ứng",
        "description": "Nhấn phím Space hoặc nút ghi nhận khi phát hiện nguy hiểm. Mỗi lượt chỉ tính lần phản ứng đầu tiên."
      },
      {
        "key": "REVIEW",
        "title": "Xem kết quả",
        "description": "Hoàn thành lượt luyện để xem điểm, dấu hiệu nguy hiểm và gợi ý nhận diện. Chọn luyện lại để tạo một lượt mới."
      }
    ]
  },
  "scoring": {
    "title": "Cách tính điểm",
    "description": "Mỗi tình huống được chấm từ 0 đến 5 điểm dựa trên thời điểm phản ứng đầu tiên và mốc chấm điểm riêng của tình huống.",
    "illustrationTitle": "Minh họa các vùng điểm",
    "illustrationNote": "Thanh minh họa chỉ giải thích thứ tự vùng điểm, không thể hiện mốc thời gian thực tế của video.",
    "items": [
      {
        "key": "FIRST_ONLY",
        "title": "Phản ứng đầu tiên",
        "description": "Backend ghi nhận phản ứng đầu tiên hợp lệ của lượt luyện. Nhấn thêm không thay thế thời điểm đã ghi nhận."
      },
      {
        "key": "SCORE_WINDOW",
        "title": "Vùng chấm điểm",
        "description": "Phản ứng nằm trong vùng điểm hợp lệ sẽ nhận số điểm tương ứng. Mốc thời gian do backend luyện mô phỏng xác định."
      },
      {
        "key": "ZERO_SCORE",
        "title": "Trường hợp 0 điểm",
        "description": "Không phản ứng hoặc phản ứng ngoài vùng chấm điểm hợp lệ sẽ nhận 0 điểm."
      }
    ],
    "important": "Nội dung hướng dẫn chỉ giải thích cách luyện. Mốc chấm điểm và kết quả thực tế do backend luyện mô phỏng quyết định."
  },
  "recognition": {
    "title": "Nhận diện tình huống",
    "items": [
      {
        "key": "HAZARD_SIGN",
        "title": "Dấu hiệu nguy hiểm",
        "description": "Quan sát chuyển động của phương tiện, người đi bộ và các thay đổi bất thường trong môi trường giao thông."
      },
      {
        "key": "RECOGNITION_TIP",
        "title": "Gợi ý nhận diện",
        "description": "Sau khi hoàn thành lượt luyện, đọc gợi ý nhận diện để hiểu yếu tố cần quan sát khi gặp tình huống tương tự."
      }
    ],
    "policy": {
      "key": "HINT_POLICY",
      "title": "Thời điểm xem gợi ý",
      "description": "Trong lượt luyện đang diễn ra, gợi ý và đáp án chấm điểm không được dùng để thay thế việc tự quan sát. Xem phần phân tích sau khi hoàn thành."
    }
  },
  "comparison": {
    "title": "Ôn tập và Thi thử",
    "practice": {
      "badge": "Ôn tập",
      "title": "Luyện theo chương",
      "items": [
        {
          "key": "PRACTICE_SCOPE",
          "title": "Chọn nội dung luyện",
          "description": "Chọn từng tình huống trong chương để luyện và xem lại kết quả."
        },
        {
          "key": "PRACTICE_RESULT",
          "title": "Học từ kết quả",
          "description": "Xem điểm và phần phân tích sau khi hoàn thành; có thể tạo lượt luyện mới."
        },
        {
          "key": "PRACTICE_BOOKMARK",
          "title": "Đánh dấu để ôn lại",
          "description": "Giữ các tình huống cần luyện thêm trong danh sách đã đánh dấu."
        }
      ]
    },
    "exam": {
      "badge": "Chưa khả dụng",
      "title": "Thi thử mô phỏng",
      "items": [
        {
          "key": "EXAM_AVAILABILITY",
          "title": "Trạng thái triển khai",
          "description": "Thi thử mô phỏng chưa được nghiệm thu. Hiện tại hãy dùng chế độ ôn tập theo chương."
        },
        {
          "key": "EXAM_PLAN",
          "title": "Thông tin dự kiến",
          "description": "Hướng dẫn thi thử sẽ được cập nhật theo chức năng đã triển khai và nghiệm thu ở giai đoạn tiếp theo."
        }
      ]
    }
  },
  "notes": {
    "title": "Lưu ý khi luyện tập",
    "items": [
      {
        "key": "STABLE_CONNECTION",
        "title": "Đường truyền ổn định",
        "description": "Đảm bảo video tải và phát ổn định trước khi ghi nhận phản ứng."
      },
      {
        "key": "NORMAL_PLAYBACK",
        "title": "Theo dõi liên tục",
        "description": "Quan sát video theo luồng phát của lượt luyện. Khi lỗi phát hoặc gián đoạn, làm theo trạng thái mà hệ thống hiển thị."
      },
      {
        "key": "RESULT_CONFIRMATION",
        "title": "Chờ xác nhận kết quả",
        "description": "Chỉ coi kết quả đã lưu khi hệ thống xác nhận hoàn thành. Nếu gặp lỗi lưu, làm theo hướng dẫn thử lại."
      },
      {
        "key": "REPLAY_ONLY",
        "title": "Phân biệt xem lại và luyện mới",
        "description": "Xem lại kết quả không tạo lượt luyện và không thay đổi điểm đã lưu. Chọn luyện lại để bắt đầu lượt mới."
      }
    ]
  },
  "cta": {
    "title": "Sẵn sàng bắt đầu?",
    "description": "Mở danh sách chương, chọn tình huống phù hợp và luyện tập theo hướng dẫn.",
    "buttonLabel": "Bắt đầu ôn theo chương"
  }
}
$guide$::jsonb,'SYSTEM');
INSERT INTO simulation_guide_versions(page_key,revision,schema_version,content,status,updated_at,updated_by,published_by)
SELECT page_key,revision,schema_version,content,'PUBLISHED',updated_at,updated_by,'SYSTEM' FROM simulation_guide_page;
CREATE FUNCTION guard_simulation_guide_version() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'Guide publication history cannot be deleted'; END IF;
    IF (to_jsonb(NEW) - 'status') IS DISTINCT FROM (to_jsonb(OLD) - 'status')
        OR OLD.status <> 'PUBLISHED' OR NEW.status <> 'ARCHIVED' THEN
        RAISE EXCEPTION 'Guide publication is immutable; restore its content as a new draft';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER simulation_guide_version_immutable BEFORE UPDATE OR DELETE ON simulation_guide_versions
    FOR EACH ROW EXECUTE FUNCTION guard_simulation_guide_version();
