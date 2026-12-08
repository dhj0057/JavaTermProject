package kr.ac.termproject.equipment;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

public final class Main extends JFrame {
    private static final Color BACKGROUND = new Color(243, 246, 250);
    private static final Color INK = new Color(26, 42, 63);
    private static final Color MUTED = new Color(86, 104, 125);
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT);

    @FunctionalInterface private interface Operation {
        void run() throws SQLException;
    }

    private final Grid equipment = new Grid(4, "장비 번호", "분류", "장비명", "모델명", "장비 상태", "대여 횟수");
    private final Grid reservations = new Grid(5, "예약 번호", "학생", "장비", "시작", "종료", "예약 상태", "대여 번호");
    private final Grid loans = new Grid(7, "대여 번호", "예약 번호", "학생", "장비", "대여 일시", "반납 예정", "실제 반납", "대여 상태");
    private final Grid maintenance = new Grid(-1, "정비 번호", "장비", "시작", "완료", "정비 사유", "처리 내용");
    private final JLabel status = new JLabel("Oracle에 연결하세요.");
    private final JTable[] tables = {equipment.table, reservations.table, loans.table, maintenance.table};
    private final JTabbedPane tabs = new JTabbedPane();
    private final JButton connect = new JButton("DB 연결");
    private final JButton refresh = new JButton("새로고침");
    private final JPanel[] toolbars = new JPanel[4];
    private Db db;
    private Db.Snapshot snapshot;

    private Main() {
        super("실습장비 예약·대여·정비 관리");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(940, 600));
        setSize(1120, 690);
        setLocationRelativeTo(null);

        JPanel page = new JPanel(new BorderLayout(0, 14));
        page.setBorder(new EmptyBorder(20, 24, 16, 24));
        page.setBackground(BACKGROUND);
        setContentPane(page);

        JPanel header = transparentPanel(new BorderLayout());
        JPanel title = transparentPanel();
        title.setLayout(new BoxLayout(title, BoxLayout.Y_AXIS));
        JLabel heading = new JLabel("실습장비 예약·대여·정비 관리");
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 25f));
        heading.setForeground(INK);
        title.add(heading);
        title.add(Box.createVerticalStrut(4));
        JLabel subheading = new JLabel("대학교 실습장비 관리 시스템");
        subheading.setForeground(MUTED);
        title.add(subheading);
        header.add(title, BorderLayout.WEST);
        JPanel right = transparentPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        connect.addActionListener(e -> connectDialog());
        refresh.addActionListener(e -> run("목록을 갱신했습니다.", () -> {}));
        right.add(connect);
        right.add(refresh);
        header.add(right, BorderLayout.EAST);
        page.add(header, BorderLayout.NORTH);

        addTab("장비 관리", equipment, 0, "장비명 검색",
                button("장비 등록", () -> equipmentDialog(false)),
                button("수정", () -> equipmentDialog(true)),
                button("삭제", this::deleteEquipment),
                button("분류 등록", this::categoryDialog));
        addTab("예약 관리", reservations, 1, "이름·장비·상태 검색",
                button("예약 신청", this::reservationDialog),
                button("승인", () -> reservationAction("예약을 승인했습니다.", db::approve)),
                button("취소", () -> reservationAction("예약을 취소했습니다.", db::cancel)),
                button("대여 처리", () -> reservationAction("대여를 등록했습니다.", db::checkout)),
                button("학생 등록", this::studentDialog));
        addTab("대여·반납", loans, 2, "이름·장비·상태 검색",
                button("반납 처리", () -> rowAction(loans, "반납을 완료했습니다.", db::returnLoan)));
        addTab("정비 이력", maintenance, 3, "장비·정비 사유 검색",
                button("정비 시작", this::startMaintenanceDialog),
                button("정비 완료", this::finishMaintenanceDialog));
        equipment.table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && equipment.table.isEnabled() && equipment.table.getSelectedRow() >= 0) {
                    equipmentDialog(true);
                }
            }
        });
        page.add(tabs, BorderLayout.CENTER);
        status.setBorder(new EmptyBorder(4, 5, 0, 0));
        status.setForeground(MUTED);
        page.add(status, BorderLayout.SOUTH);
        setBusy(false);
    }

    public static void main(String[] args) {
        java.sql.DriverManager.setLoginTimeout(7);
        System.setProperty("oracle.net.CONNECT_TIMEOUT", "5000");
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel("javax.swing.plaf.nimbus.NimbusLookAndFeel");
            } catch (ReflectiveOperationException | UnsupportedLookAndFeelException ignored) {
                // Keep the platform default when Nimbus is unavailable.
            }
            UIManager.put("defaultFont", new Font("Malgun Gothic", Font.PLAIN, 14));
            Main app = new Main();
            app.setVisible(true);
            String user = System.getenv("EQUIPMENT_DB_USER");
            String password = System.getenv("EQUIPMENT_DB_PASSWORD");
            if (user != null && password != null) {
                app.connect(new Db(defaultUrl(), user, password));
            }
        });
    }

    private static String defaultUrl() {
        return System.getenv().getOrDefault("EQUIPMENT_DB_URL", "jdbc:oracle:thin:@//localhost:1522/XEPDB1");
    }

    private void connectDialog() {
        JTextField url = new JTextField(defaultUrl(), 32);
        JTextField user = new JTextField(28);
        JPasswordField password = new JPasswordField(28);
        JPanel form = form("JDBC URL", url, "사용자", user, "비밀번호", password);
        while (confirm("Oracle 데이터베이스 연결", form)) {
            if (!url.getText().strip().startsWith("jdbc:oracle:thin:") || user.getText().isBlank()) {
                warn("Oracle JDBC URL과 사용자 이름을 입력하세요.");
                continue;
            }
            char[] entered = password.getPassword();
            String secret = new String(entered);
            java.util.Arrays.fill(entered, '\0');
            password.setText("");
            connect(new Db(url.getText().strip(), user.getText().strip(), secret));
            return;
        }
    }

    private void connect(Db candidate) {
        setBusy(true);
        status.setText("Oracle에 연결하는 중…");
        new SwingWorker<Db.Snapshot, Void>() {
            @Override protected Db.Snapshot doInBackground() throws SQLException {
                return candidate.load();
            }
            @Override protected void done() {
                try {
                    Db.Snapshot data = get();
                    db = candidate;
                    display(data);
                    status.setText("Oracle 연결 완료");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    status.setText("연결이 중단되었습니다.");
                } catch (ExecutionException error) {
                    status.setText(db == null ? "Oracle 연결 실패" : "이전 Oracle 연결 유지");
                    warn(errorMessage(error.getCause()));
                } finally {
                    setBusy(false);
                }
            }
        }.execute();
    }

    private void run(String success, Operation action) {
        setBusy(true);
        status.setText("처리 중…");
        new SwingWorker<Db.Snapshot, Void>() {
            private boolean executed;
            @Override protected Db.Snapshot doInBackground() throws SQLException {
                action.run();
                executed = true;
                return db.load();
            }
            @Override protected void done() {
                try {
                    display(get());
                    status.setText(success);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    status.setText("처리가 중단되었습니다. 목록을 새로고침하세요.");
                } catch (ExecutionException error) {
                    status.setText(executed ? success + " 목록을 새로고침하세요." : "처리 실패");
                    warn(errorMessage(error.getCause()));
                } finally {
                    setBusy(false);
                }
            }
        }.execute();
    }

    private void display(Db.Snapshot data) {
        snapshot = data;
        equipment.replace(data.equipment());
        reservations.replace(data.reservations());
        loans.replace(data.loans());
        maintenance.replace(data.maintenance());
    }

    private void setBusy(boolean busy) {
        connect.setEnabled(!busy);
        boolean ready = !busy && db != null;
        refresh.setEnabled(ready);
        for (JTable table : tables) {
            table.setEnabled(ready);
        }
        for (JPanel toolbar : toolbars) {
            for (Component item : toolbar.getComponents()) {
                item.setEnabled(ready);
            }
        }
    }

    private void equipmentDialog(boolean edit) {
        Object[] row = edit ? selected(equipment) : null;
        if (edit && row == null) return;
        if (snapshot.categories().isEmpty()) {
            warn("장비 등록 전에 분류를 등록하세요.");
            return;
        }
        JComboBox<Db.Choice> category = choices(snapshot.categories());
        JTextField name = new JTextField(24);
        JTextField model = new JTextField(24);
        if (row != null) {
            selectChoice(category, row[6].toString());
            name.setText(row[2].toString());
            model.setText(cellText(row[3]));
        }
        JPanel fields = form("분류", category, "장비명", name, "모델명", model);
        while (confirm(edit ? "장비 수정" : "장비 등록", fields)) {
            String equipmentName = name.getText().strip();
            String modelName = model.getText().strip();
            if (equipmentName.isEmpty()) {
                warn("장비명을 입력하세요.");
                continue;
            }
            long categoryId = Long.parseLong(choice(category).id());
            if (edit) {
                run("장비를 수정했습니다.", () -> db.editEquipment(id(row), categoryId, equipmentName, modelName));
            } else {
                run("장비를 등록했습니다.", () -> db.addEquipment(categoryId, equipmentName, modelName));
            }
            return;
        }
    }

    private void deleteEquipment() {
        Object[] row = selected(equipment);
        if (row != null && JOptionPane.showConfirmDialog(this, row[2] + " 장비를 삭제할까요?", "장비 삭제",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION) {
            run("장비를 삭제했습니다.", () -> db.deleteEquipment(id(row)));
        }
    }

    private void categoryDialog() {
        JTextField name = new JTextField(24);
        while (confirm("장비 분류 등록", form("분류명", name))) {
            String value = name.getText().strip();
            if (!value.isEmpty()) {
                run("분류를 등록했습니다.", () -> db.addCategory(value));
                return;
            }
            warn("분류명을 입력하세요.");
        }
    }

    private void studentDialog() {
        JTextField id = new JTextField(26);
        JTextField name = new JTextField(26);
        JTextField department = new JTextField(26);
        JTextField phone = new JTextField(26);
        JPanel fields = form("학번", id, "이름", name, "학과", department, "연락처", phone);
        while (confirm("학생 등록", fields)) {
            String studentId = id.getText().strip();
            String studentName = name.getText().strip();
            String major = department.getText().strip();
            String number = phone.getText().strip();
            if (!studentId.isEmpty() && !studentName.isEmpty() && !major.isEmpty() && !number.isEmpty()) {
                run("학생을 등록했습니다.", () -> db.addStudent(studentId, studentName, major, number));
                return;
            }
            warn("네 항목을 모두 입력하세요.");
        }
    }

    private void reservationDialog() {
        if (snapshot.students().isEmpty() || snapshot.assets().isEmpty()) {
            warn("예약 전에 학생과 장비를 각각 등록하세요.");
            return;
        }
        JComboBox<Db.Choice> student = choices(snapshot.students());
        JComboBox<Db.Choice> asset = choices(snapshot.assets());
        LocalDateTime now = LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul"));
        JTextField start = new JTextField(now.format(DATE_TIME), 22);
        JTextField end = new JTextField(now.plusHours(1).format(DATE_TIME), 22);
        JPanel fields = form("학생", student, "장비", asset, "시작 (한국시간)", start, "종료 (한국시간)", end);
        while (confirm("장비 예약 신청", fields)) {
            try {
                LocalDateTime from = LocalDateTime.parse(start.getText().strip(), DATE_TIME);
                LocalDateTime until = LocalDateTime.parse(end.getText().strip(), DATE_TIME);
                if (!from.isBefore(until) || !until.isAfter(LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul")))) {
                    warn("종료 일시는 현재 시각 및 시작 일시보다 뒤여야 합니다.");
                    continue;
                }
                String studentId = choice(student).id();
                long assetId = Long.parseLong(choice(asset).id());
                run("예약을 신청했습니다.", () -> db.reserve(studentId, assetId, from, until));
                return;
            } catch (java.time.format.DateTimeParseException error) {
                warn("날짜를 YYYY-MM-DD HH:MM 형식으로 입력하세요. 예시 2026-12-08 14:00");
            }
        }
    }

    @FunctionalInterface private interface RowOperation {
        void run(long key) throws SQLException;
    }

    private void reservationAction(String message, RowOperation action) {
        rowAction(reservations, message, action);
    }

    private void rowAction(Grid grid, String message, RowOperation action) {
        Object[] row = selected(grid);
        if (row != null) {
            run(message, () -> action.run(id(row)));
        }
    }

    private void startMaintenanceDialog() {
        if (snapshot.assets().isEmpty()) {
            warn("정비할 장비를 등록하세요.");
            return;
        }
        JComboBox<Db.Choice> asset = choices(snapshot.assets());
        JTextField reason = new JTextField(28);
        JPanel fields = form("장비", asset, "정비 사유", reason);
        while (confirm("정비 시작", fields)) {
            String text = reason.getText().strip();
            if (!text.isEmpty()) {
                long equipmentId = Long.parseLong(choice(asset).id());
                run("정비를 시작했습니다.", () -> db.startMaintenance(equipmentId, text));
                return;
            }
            warn("정비 사유를 입력하세요.");
        }
    }

    private void finishMaintenanceDialog() {
        Object[] row = selected(maintenance);
        if (row == null) return;
        JTextField result = new JTextField(28);
        JPanel fields = form("장비", new JLabel(row[1].toString()), "처리 내용", result);
        while (confirm("정비 완료", fields)) {
            String text = result.getText().strip();
            if (!text.isEmpty()) {
                run("정비를 완료했습니다.", () -> db.finishMaintenance(id(row), text));
                return;
            }
            warn("정비 처리 내용을 입력하세요.");
        }
    }

    private Object[] selected(Grid grid) {
        int current = grid.table.getSelectedRow();
        if (current < 0) {
            warn("목록에서 항목을 선택하세요.");
            return null;
        }
        return grid.rows.get(grid.table.convertRowIndexToModel(current));
    }

    private boolean confirm(String title, JPanel fields) {
        return JOptionPane.showConfirmDialog(this, fields, title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
    }

    private void warn(String message) {
        JOptionPane.showMessageDialog(this, message, "알림", JOptionPane.WARNING_MESSAGE);
    }

    private static String errorMessage(Throwable error) {
        if (error instanceof SQLException sql) {
            if ("APP01".equals(sql.getSQLState())) return sql.getMessage();
            return switch (sql.getErrorCode()) {
                case 1 -> "이미 등록된 값입니다. 학번 또는 분류명을 확인하세요.";
                case 942 -> "실습장비 테이블 또는 뷰가 없습니다. 접속 스키마와 초기화 SQL을 확인하세요.";
                case 1017 -> "Oracle 사용자 이름 또는 비밀번호를 확인하세요.";
                case 12899 -> "입력값이 DB 컬럼의 최대 길이를 초과했습니다.";
                case 2291 -> "선택한 분류, 학생 또는 장비가 존재하지 않습니다.";
                case 2292 -> "예약 또는 정비 기록이 연결된 장비는 삭제할 수 없습니다.";
                case 12505, 12514, 12541, 17002, 17820 ->
                        "Oracle 연결에 실패했습니다. 서버, 포트 및 서비스 이름을 확인하세요.";
                default -> "Oracle 처리 오류가 발생했습니다. (" + sql.getErrorCode() + ") " + sql.getMessage();
            };
        }
        return "예상하지 못한 오류가 발생했습니다. " + error.getMessage();
    }

    private void addTab(String title, Grid grid, int index, String searchHint, JButton... actions) {
        JPanel area = new JPanel(new BorderLayout(0, 10));
        area.setBackground(Color.WHITE);
        area.setBorder(new EmptyBorder(12, 12, 12, 12));

        JPanel top = transparentPanel(new BorderLayout());
        JPanel toolbar = transparentPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        for (JButton action : actions) toolbar.add(action);
        toolbars[index] = toolbar;
        top.add(toolbar, BorderLayout.WEST);

        JPanel search = transparentPanel(new FlowLayout(FlowLayout.RIGHT, 7, 0));
        JLabel searchLabel = new JLabel("검색");
        searchLabel.setForeground(MUTED);
        JTextField input = new JTextField(12);
        input.setToolTipText(searchHint);
        input.getAccessibleContext().setAccessibleName(searchHint);
        search.add(searchLabel);
        search.add(input);
        input.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { filter(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { filter(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { filter(); }
            private void filter() {
                String text = input.getText().strip();
                grid.sorter.setRowFilter(text.isEmpty() ? null : RowFilter.regexFilter("(?i)" + Pattern.quote(text)));
            }
        });
        top.add(search, BorderLayout.EAST);
        area.add(top, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(grid.table);
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.setBorder(BorderFactory.createLineBorder(new Color(223, 229, 239)));
        area.add(scroll, BorderLayout.CENTER);
        tabs.addTab(title, area);
    }

    private static JPanel transparentPanel() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        return panel;
    }

    private static JPanel transparentPanel(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    private static JButton button(String title, Runnable action) {
        JButton button = new JButton(title);
        button.addActionListener(e -> action.run());
        return button;
    }

    private static JPanel form(Object... pairs) {
        JPanel panel = new JPanel(new GridBagLayout());
        for (int i = 0; i < pairs.length; i += 2) {
            GridBagConstraints label = new GridBagConstraints();
            label.gridx = 0;
            label.gridy = i / 2;
            label.anchor = GridBagConstraints.LINE_START;
            label.insets = new Insets(5, 0, 5, 12);
            JComponent field = (JComponent) pairs[i + 1];
            JLabel caption = new JLabel((String) pairs[i]);
            caption.setLabelFor(field);
            panel.add(caption, label);
            GridBagConstraints input = new GridBagConstraints();
            input.gridx = 1;
            input.gridy = i / 2;
            input.weightx = 1;
            input.fill = GridBagConstraints.HORIZONTAL;
            input.insets = new Insets(5, 0, 5, 0);
            panel.add(field, input);
        }
        return panel;
    }

    private static JComboBox<Db.Choice> choices(List<Db.Choice> options) {
        return new JComboBox<>(options.toArray(Db.Choice[]::new));
    }

    private static Db.Choice choice(JComboBox<Db.Choice> options) {
        return (Db.Choice) options.getSelectedItem();
    }

    private static void selectChoice(JComboBox<Db.Choice> options, String id) {
        for (int i = 0; i < options.getItemCount(); i++) {
            if (options.getItemAt(i).id().equals(id)) {
                options.setSelectedIndex(i);
                return;
            }
        }
    }

    private static long id(Object[] row) {
        return ((Number) row[0]).longValue();
    }

    private static String cellText(Object value) {
        if (value == null) return "";
        if (value instanceof Timestamp timestamp) return timestamp.toLocalDateTime().format(DATE_TIME);
        return value.toString();
    }

    private static String statusText(String value) {
        return switch (value) {
            case "AVAILABLE" -> "정상";
            case "MAINTENANCE" -> "정비 중";
            case "PENDING" -> "신청";
            case "APPROVED" -> "승인";
            case "CANCELLED" -> "취소";
            case "ON_LOAN" -> "대여 중";
            case "OVERDUE" -> "연체";
            case "RETURNED" -> "반납 완료";
            default -> value;
        };
    }

    private static final class Grid {
        private final DefaultTableModel model;
        private final JTable table;
        private final TableRowSorter<DefaultTableModel> sorter;
        private final int statusColumn;
        private List<Object[]> rows = List.of();

        Grid(int statusColumn, String... headers) {
            this.statusColumn = statusColumn;
            model = new DefaultTableModel(headers, 0) {
                @Override public boolean isCellEditable(int row, int column) { return false; }
                @Override public Class<?> getColumnClass(int column) { return column == 0 ? Long.class : String.class; }
            };
            table = new JTable(model);
            sorter = new TableRowSorter<>(model);
            table.setRowSorter(sorter);
            table.setRowHeight(34);
            table.getTableHeader().setReorderingAllowed(false);
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            table.setFillsViewportHeight(true);
            table.setShowGrid(false);
            table.setIntercellSpacing(new Dimension(0, 0));
            table.setDefaultRenderer(String.class, new DefaultTableCellRenderer() {
                @Override public Component getTableCellRendererComponent(JTable view, Object value, boolean selected,
                                                                         boolean focused, int row, int column) {
                    super.getTableCellRendererComponent(view, value, selected, focused, row, column);
                    if (!selected) {
                        setBackground(row % 2 == 0 ? Color.WHITE : BACKGROUND);
                        setForeground("연체".equals(value) ? new Color(152, 39, 27) : INK);
                    }
                    setBorder(new EmptyBorder(0, 7, 0, 4));
                    return this;
                }
            });
        }

        void replace(List<Object[]> entries) {
            rows = entries;
            model.setRowCount(0);
            for (Object[] entry : entries) {
                Object[] shown = new Object[model.getColumnCount()];
                shown[0] = id(entry);
                for (int i = 1; i < shown.length; i++) {
                    String text = cellText(entry[i]);
                    shown[i] = i == statusColumn ? statusText(text) : text;
                }
                model.addRow(shown);
            }
        }
    }

}
