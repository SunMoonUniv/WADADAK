-- 운영자 코스 삭제(운영자 웹 코스 관리). 등록자 삭제처럼 숨기고 24시간 뒤 배치가 삭제한다.
-- 사유에 ADMIN_DELETED를 더한다. 컬럼에 붙인 이름 없는 CHECK는 PostgreSQL이 courses_status_reason_check로 이름 붙였다.
ALTER TABLE course.courses DROP CONSTRAINT courses_status_reason_check;
ALTER TABLE course.courses ADD CONSTRAINT courses_status_reason_check
    CHECK (status_reason IN ('EXPIRED', 'USER_DELETED', 'ADMIN_DELETED'));

-- 운영자가 삭제할 때 남긴 사유(선택, 200자). 운영자 웹에서만 보이고 등록자에게는 보내지 않는다.
ALTER TABLE course.courses ADD COLUMN admin_memo VARCHAR(200);
