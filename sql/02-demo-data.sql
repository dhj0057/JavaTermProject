-- Optional sample data for an empty test schema. No real personal information.
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET DEFINE OFF
INSERT INTO equipment_category (category_name) VALUES ('카메라');
INSERT INTO equipment_category (category_name) VALUES ('계측기');
INSERT INTO equipment_category (category_name) VALUES ('로봇');

INSERT INTO equipment (category_id, equipment_name, model_name)
SELECT category_id, '깊이 카메라', 'RealSense D405'
FROM equipment_category WHERE category_name = '카메라';

INSERT INTO equipment (category_id, equipment_name, model_name)
SELECT category_id, '디지털 오실로스코프', 'DS1054Z'
FROM equipment_category WHERE category_name = '계측기';

INSERT INTO equipment (category_id, equipment_name, model_name)
SELECT category_id, '교육용 로봇팔', 'DOFBOT'
FROM equipment_category WHERE category_name = '로봇';

INSERT INTO student (student_id, student_name, department, phone)
VALUES ('DEMO-001', '이실습', '인공지능소프트웨어과', '000-0000-0000');

INSERT INTO student (student_id, student_name, department, phone)
VALUES ('DEMO-002', '김실습', '인공지능소프트웨어과', '000-0000-0000');

COMMIT;
