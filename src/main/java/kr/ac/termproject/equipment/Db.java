package kr.ac.termproject.equipment;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

final class Db {
    record Choice(String id, String label) {
        @Override public String toString() { return label; }
    }
    record Snapshot(List<Object[]> equipment, List<Object[]> reservations,
                    List<Object[]> loans, List<Object[]> maintenance,
                    List<Choice> categories, List<Choice> students, List<Choice> assets) {}

    @FunctionalInterface private interface Transaction {
        void run(Connection connection) throws SQLException;
    }

    private final String url;
    private final String user;
    private final String password;

    Db(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    private Connection open() throws SQLException {
        Connection connection = DriverManager.getConnection(url, user, password);
        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER SESSION SET TIME_ZONE = '+09:00'");
            return connection;
        } catch (SQLException error) {
            connection.close();
            throw error;
        }
    }

    Snapshot load() throws SQLException {
        try (Connection c = open()) {
            return new Snapshot(
                rows(c, """
                    SELECT e.equipment_id, c.category_name, e.equipment_name, e.model_name,
                           e.equipment_status,
                           (SELECT COUNT(*) FROM v_equipment_loan l WHERE l.equipment_id = e.equipment_id),
                           e.category_id
                    FROM equipment e JOIN equipment_category c ON c.category_id = e.category_id
                    ORDER BY e.equipment_id
                    """),
                rows(c, """
                    SELECT r.reservation_id, s.student_name, e.equipment_name, r.starts_at, r.ends_at,
                           r.reservation_status, l.loan_id
                    FROM reservation r JOIN student s ON s.student_id = r.student_id
                    JOIN equipment e ON e.equipment_id = r.equipment_id
                    LEFT JOIN equipment_loan l ON l.reservation_id = r.reservation_id
                    ORDER BY r.reservation_id DESC
                    """),
                rows(c, """
                    SELECT l.loan_id, l.reservation_id, s.student_name, e.equipment_name,
                           l.loaned_at, l.due_at, l.returned_at,
                           CASE WHEN l.returned_at IS NOT NULL THEN 'RETURNED'
                                WHEN l.due_at < CURRENT_DATE THEN 'OVERDUE'
                                ELSE 'ON_LOAN' END
                    FROM v_equipment_loan l JOIN student s ON s.student_id = l.student_id
                    JOIN equipment e ON e.equipment_id = l.equipment_id
                    ORDER BY l.loan_id DESC
                    """),
                rows(c, """
                    SELECT m.maintenance_id, e.equipment_name, m.started_at, m.completed_at,
                           m.reason, m.action_taken
                    FROM maintenance m JOIN equipment e ON e.equipment_id = m.equipment_id
                    ORDER BY m.maintenance_id DESC
                    """),
                choices(c, "SELECT category_id, category_name FROM equipment_category ORDER BY category_name"),
                choices(c, "SELECT student_id, student_name FROM student ORDER BY student_name, student_id"),
                choices(c, "SELECT equipment_id, equipment_name FROM equipment ORDER BY equipment_name, equipment_id")
            );
        }
    }

    private static List<Choice> choices(Connection c, String sql) throws SQLException {
        List<Choice> result = new ArrayList<>();
        for (Object[] row : rows(c, sql)) {
            result.add(new Choice(row[0].toString(), row[1] + " (" + row[0] + ")"));
        }
        return result;
    }

    void addCategory(String name) throws SQLException {
        try (Connection c = open()) {
            update(c, "INSERT INTO equipment_category (category_name) VALUES (?)", name);
        }
    }

    void addStudent(String id, String name, String department, String phone) throws SQLException {
        try (Connection c = open()) {
            update(c, """
                INSERT INTO student (student_id, student_name, department, phone) VALUES (?, ?, ?, ?)
                """, id, name, department, phone);
        }
    }

    void addEquipment(long category, String name, String model) throws SQLException {
        try (Connection c = open()) {
            update(c, """
                INSERT INTO equipment (category_id, equipment_name, model_name) VALUES (?, ?, ?)
                """, category, name, model);
        }
    }

    void editEquipment(long id, long category, String name, String model) throws SQLException {
        try (Connection c = open()) {
            require(update(c, """
                UPDATE equipment SET category_id = ?, equipment_name = ?, model_name = ?
                WHERE equipment_id = ?
                """, category, name, model, id) == 1, "이미 삭제된 장비입니다.");
        }
    }

    void deleteEquipment(long id) throws SQLException {
        try (Connection c = open()) {
            require(update(c, "DELETE FROM equipment WHERE equipment_id = ?", id) == 1,
                    "이미 삭제된 장비입니다.");
        }
    }

    void reserve(String student, long equipment, LocalDateTime start, LocalDateTime end) throws SQLException {
        require(start.isBefore(end), "종료 일시는 시작 일시보다 뒤여야 합니다.");
        try (Connection c = open()) {
            update(c, """
                INSERT INTO reservation (student_id, equipment_id, starts_at, ends_at)
                VALUES (?, ?, ?, ?)
                """, student, equipment, Timestamp.valueOf(start), Timestamp.valueOf(end));
        }
    }

    void approve(long reservationId) throws SQLException {
        transaction(c -> {
            long equipment = relatedEquipment(c, reservationId, false);
            lockEquipment(c, equipment);
            require(update(c, """
                UPDATE reservation r SET reservation_status = 'APPROVED'
                WHERE r.reservation_id = ? AND r.reservation_status = 'PENDING'
                  AND r.ends_at > CURRENT_DATE
                  AND NOT EXISTS (
                    SELECT 1 FROM reservation other
                    WHERE other.equipment_id = r.equipment_id
                      AND other.reservation_status = 'APPROVED'
                      AND other.starts_at < r.ends_at AND other.ends_at > r.starts_at
                  )
                """, reservationId) == 1, "승인할 수 없습니다. 신청 상태, 종료 시각, 중복 승인 여부를 확인하세요.");
        });
    }

    void cancel(long reservationId) throws SQLException {
        transaction(c -> {
            lockEquipment(c, relatedEquipment(c, reservationId, false));
            require(update(c, """
                UPDATE reservation r SET reservation_status = 'CANCELLED'
                WHERE r.reservation_id = ? AND r.reservation_status IN ('PENDING', 'APPROVED')
                  AND NOT EXISTS (SELECT 1 FROM equipment_loan l WHERE l.reservation_id = r.reservation_id)
                """, reservationId) == 1, "취소할 수 없습니다. 이미 취소됐거나 대여 이력이 있는 예약입니다.");
        });
    }

    void checkout(long reservationId) throws SQLException {
        transaction(c -> {
            long equipment = relatedEquipment(c, reservationId, false);
            require("AVAILABLE".equals(lockEquipment(c, equipment)), "정비 중인 장비는 대여할 수 없습니다.");
            require(update(c, """
                INSERT INTO equipment_loan (reservation_id, loaned_at)
                SELECT r.reservation_id, CURRENT_DATE FROM reservation r
                WHERE r.reservation_id = ? AND r.reservation_status = 'APPROVED'
                  AND r.starts_at <= CURRENT_DATE AND CURRENT_DATE < r.ends_at
                  AND NOT EXISTS (SELECT 1 FROM equipment_loan l WHERE l.reservation_id = r.reservation_id)
                  AND NOT EXISTS (
                    SELECT 1 FROM equipment_loan l JOIN reservation used ON used.reservation_id = l.reservation_id
                    WHERE used.equipment_id = r.equipment_id AND l.returned_at IS NULL
                  )
                """, reservationId) == 1,
                "대여할 수 없습니다. 승인 상태, 예약 시간, 기존 대여 및 미반납 이력을 확인하세요.");
        });
    }

    void returnLoan(long loanId) throws SQLException {
        transaction(c -> {
            lockEquipment(c, relatedEquipment(c, loanId, true));
            require(update(c, """
                UPDATE equipment_loan SET returned_at = CURRENT_DATE
                WHERE loan_id = ? AND returned_at IS NULL
                """, loanId) == 1, "이미 반납된 대여입니다.");
        });
    }

    void startMaintenance(long equipment, String reason) throws SQLException {
        transaction(c -> {
            require("AVAILABLE".equals(lockEquipment(c, equipment)), "이미 정비 중인 장비입니다.");
            require(update(c, """
                INSERT INTO maintenance (equipment_id, started_at, reason)
                SELECT e.equipment_id, CURRENT_DATE, ? FROM equipment e
                WHERE e.equipment_id = ?
                  AND NOT EXISTS (
                    SELECT 1 FROM v_equipment_loan l
                    WHERE l.equipment_id = e.equipment_id AND l.returned_at IS NULL
                  )
                  AND NOT EXISTS (
                    SELECT 1 FROM maintenance m WHERE m.equipment_id = e.equipment_id AND m.completed_at IS NULL
                  )
                """, reason, equipment) == 1, "미반납 대여나 진행 중인 정비가 있습니다.");
            update(c, "UPDATE equipment SET equipment_status = 'MAINTENANCE' WHERE equipment_id = ?", equipment);
        });
    }

    void finishMaintenance(long maintenanceId, String actionTaken) throws SQLException {
        transaction(c -> {
            List<Object[]> rows = rows(c, "SELECT equipment_id FROM maintenance WHERE maintenance_id = ?", maintenanceId);
            require(!rows.isEmpty(), "정비 이력을 찾을 수 없습니다.");
            long equipment = ((Number) rows.getFirst()[0]).longValue();
            lockEquipment(c, equipment);
            require(update(c, """
                UPDATE maintenance SET completed_at = CURRENT_DATE, action_taken = ?
                WHERE maintenance_id = ? AND completed_at IS NULL
                """, actionTaken, maintenanceId) == 1, "이미 완료된 정비입니다.");
            update(c, "UPDATE equipment SET equipment_status = 'AVAILABLE' WHERE equipment_id = ?", equipment);
        });
    }

    private static long relatedEquipment(Connection c, long id, boolean loan) throws SQLException {
        String sql = loan
                ? "SELECT equipment_id FROM v_equipment_loan WHERE loan_id = ?"
                : "SELECT equipment_id FROM reservation WHERE reservation_id = ?";
        List<Object[]> result = rows(c, sql, id);
        require(!result.isEmpty(), "선택한 기록을 찾을 수 없습니다.");
        return ((Number) result.getFirst()[0]).longValue();
    }

    private static String lockEquipment(Connection c, long id) throws SQLException {
        require(!rows(c, "SELECT equipment_id FROM equipment WHERE equipment_id = ? FOR UPDATE", id).isEmpty(),
                "장비를 찾을 수 없습니다.");
        return (String) rows(c, "SELECT equipment_status FROM equipment WHERE equipment_id = ?", id).getFirst()[0];
    }

    private void transaction(Transaction action) throws SQLException {
        try (Connection c = open()) {
            c.setAutoCommit(false);
            try {
                action.run(c);
                c.commit();
            } catch (SQLException | RuntimeException error) {
                try {
                    c.rollback();
                } catch (SQLException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
                throw error;
            }
        }
    }

    private static void require(boolean condition, String message) throws SQLException {
        if (!condition) {
            throw new SQLException(message, "APP01");
        }
    }

    private static void bind(PreparedStatement statement, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            statement.setObject(i + 1, params[i]);
        }
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement statement = c.prepareStatement(sql)) {
            bind(statement, params);
            return statement.executeUpdate();
        }
    }

    private static List<Object[]> rows(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement statement = c.prepareStatement(sql)) {
            bind(statement, params);
            try (ResultSet result = statement.executeQuery()) {
                ResultSetMetaData metadata = result.getMetaData();
                List<Object[]> rows = new ArrayList<>();
                while (result.next()) {
                    Object[] row = new Object[metadata.getColumnCount()];
                    for (int i = 0; i < row.length; i++) {
                        int type = metadata.getColumnType(i + 1);
                        row[i] = type == Types.DATE || type == Types.TIMESTAMP
                                ? result.getTimestamp(i + 1) : result.getObject(i + 1);
                    }
                    rows.add(row);
                }
                return rows;
            }
        }
    }
}
