import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.*;
import java.awt.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class GymManager {

    enum Plan {
        MONTHLY("Monthly", 1, 1500),
        QUARTERLY("Quarterly", 3, 4000),
        HALF_YEARLY("Half-Yearly", 6, 7000),
        YEARLY("Yearly", 12, 12000);

        private final String label;
        private final int months;
        private final int fee;

        Plan(String label, int months, int fee) {
            this.label = label;
            this.months = months;
            this.fee = fee;
        }

        String getLabel() { return label; }
        int getMonths() { return months; }
        int getFee() { return fee; }

        @Override
        public String toString() { return label + "  (" + fee + ")"; }
    }

    static class Member {
        private static final int EXPIRING_DAYS = 7;

        private final int id;
        private final String name;
        private final String phone;
        private final Plan plan;
        private final LocalDate joined;
        private LocalDate expiry;

        Member(int id, String name, String phone, Plan plan, LocalDate joined, LocalDate expiry) {
            this.id = id;
            this.name = clean(name);
            this.phone = clean(phone);
            this.plan = plan;
            this.joined = joined;
            this.expiry = expiry;
        }

        static Member create(int id, String name, String phone, Plan plan) {
            LocalDate today = LocalDate.now();
            return new Member(id, name, phone, plan, today, today.plusMonths(plan.getMonths()));
        }

        static Member fromCsv(String line) {
            String[] p = line.split(",", -1);
            if (p.length != 6) throw new IllegalArgumentException("Bad record: " + line);
            return new Member(Integer.parseInt(p[0].trim()), p[1], p[2], Plan.valueOf(p[3].trim()),
                    LocalDate.parse(p[4].trim()), LocalDate.parse(p[5].trim()));
        }

        private static String clean(String text) {
            return text.replaceAll("[,\\r\\n]", " ").trim();
        }

        String toCsv() {
            return String.join(",", String.valueOf(id), name, phone, plan.name(), joined.toString(), expiry.toString());
        }

        void renew() {
            LocalDate base = isActive() ? expiry : LocalDate.now();
            expiry = base.plusMonths(plan.getMonths());
        }

        boolean isActive() { return !expiry.isBefore(LocalDate.now()); }

        long daysLeft() { return Math.max(0, ChronoUnit.DAYS.between(LocalDate.now(), expiry)); }

        String status() {
            if (!isActive()) return "Expired";
            return daysLeft() <= EXPIRING_DAYS ? "Expiring" : "Active";
        }

        int getId() { return id; }
        String getName() { return name; }
        String getPhone() { return phone; }
        Plan getPlan() { return plan; }
        LocalDate getJoined() { return joined; }
        LocalDate getExpiry() { return expiry; }
    }

    static class MemberStore {
        private final List<Member> members = new ArrayList<>();
        private final Path file;

        MemberStore(Path file) {
            this.file = file;
            load();
        }

        private void load() {
            if (!Files.exists(file)) return;
            List<String> lines;
            try {
                lines = Files.readAllLines(file);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read " + file, e);
            }
            for (String line : lines) {
                if (line.isBlank()) continue;
                try {
                    members.add(Member.fromCsv(line));
                } catch (RuntimeException skipped) {
                }
            }
        }

        private void save() {
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try {
                Files.write(temp, members.stream().map(Member::toCsv).collect(Collectors.toList()));
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not save " + file, e);
            }
        }

        private int nextId() {
            return members.stream().mapToInt(Member::getId).max().orElse(1000) + 1;
        }

        boolean phoneExists(String phone) {
            return members.stream().anyMatch(m -> m.getPhone().equals(phone));
        }

        Member add(String name, String phone, Plan plan) {
            Member member = Member.create(nextId(), name, phone, plan);
            members.add(member);
            save();
            return member;
        }

        void renew(Member member) {
            member.renew();
            save();
        }

        void remove(Member member) {
            members.remove(member);
            save();
        }

        List<Member> search(String query) {
            String q = query.trim().toLowerCase();
            return members.stream()
                    .filter(m -> q.isEmpty() || m.getName().toLowerCase().contains(q)
                            || m.getPhone().contains(q) || String.valueOf(m.getId()).contains(q))
                    .collect(Collectors.toList());
        }

        long count(boolean active) {
            return members.stream().filter(m -> m.isActive() == active).count();
        }

        int total() { return members.size(); }
    }

    @SuppressWarnings("serial")
    static class GymApp extends JFrame {
        private static final Color ACCENT = new Color(37, 99, 235);
        private static final Color GREEN = new Color(22, 128, 61);
        private static final Color AMBER = new Color(180, 100, 0);
        private static final Color RED = new Color(185, 28, 28);
        private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd MMM yyyy");
        private static final String[] COLUMNS = {"ID", "Name", "Phone", "Plan", "Joined", "Expires", "Days Left", "Status"};
        private static final Class<?>[] TYPES = {Integer.class, String.class, String.class, String.class,
                LocalDate.class, LocalDate.class, Long.class, String.class};
        private static final int STATUS_COLUMN = 7;

        private final MemberStore store = new MemberStore(Paths.get("members.csv").toAbsolutePath());
        private final JTextField nameField = new JTextField(14);
        private final JTextField phoneField = new JTextField(10);
        private final JComboBox<Plan> planBox = new JComboBox<>(Plan.values());
        private final JTextField searchField = new JTextField();
        private final JLabel statsLabel = new JLabel();
        private final DefaultTableModel model = new DefaultTableModel(COLUMNS, 0) {
            @Override
            public boolean isCellEditable(int row, int column) { return false; }

            @Override
            public Class<?> getColumnClass(int column) { return TYPES[column]; }
        };
        private final JTable table = new JTable(model);
        private List<Member> visible = new ArrayList<>();

        GymApp() {
            super("Gym Membership Manager");
            setDefaultCloseOperation(EXIT_ON_CLOSE);
            setLayout(new BorderLayout());
            add(buildForm(), BorderLayout.NORTH);
            add(buildTable(), BorderLayout.CENTER);
            add(buildFooter(), BorderLayout.SOUTH);
            setSize(920, 560);
            setMinimumSize(new Dimension(780, 420));
            setLocationRelativeTo(null);
            refresh();
            SwingUtilities.invokeLater(nameField::requestFocusInWindow);
        }

        private JPanel buildForm() {
            JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 12));
            panel.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(220, 220, 220)));
            JButton add = primaryButton("Add Member");
            add.addActionListener(e -> addMember());
            nameField.addActionListener(e -> phoneField.requestFocusInWindow());
            phoneField.addActionListener(e -> addMember());
            panel.add(new JLabel("Name"));
            panel.add(nameField);
            panel.add(new JLabel("Phone"));
            panel.add(phoneField);
            panel.add(new JLabel("Plan"));
            panel.add(planBox);
            panel.add(add);
            return panel;
        }

        private JPanel buildTable() {
            JPanel panel = new JPanel(new BorderLayout(0, 8));
            panel.setBorder(BorderFactory.createEmptyBorder(10, 12, 0, 12));

            JPanel search = new JPanel(new BorderLayout(8, 0));
            search.add(new JLabel("Search"), BorderLayout.WEST);
            search.add(searchField, BorderLayout.CENTER);
            searchField.setToolTipText("Search by name, phone or ID");
            searchField.getDocument().addDocumentListener(new DocumentListener() {
                public void insertUpdate(DocumentEvent e) { refresh(); }
                public void removeUpdate(DocumentEvent e) { refresh(); }
                public void changedUpdate(DocumentEvent e) { refresh(); }
            });

            table.setRowHeight(26);
            table.setShowGrid(false);
            table.setIntercellSpacing(new Dimension(0, 0));
            table.setAutoCreateRowSorter(true);
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            table.getTableHeader().setReorderingAllowed(false);
            table.getTableHeader().setFont(table.getTableHeader().getFont().deriveFont(Font.BOLD));
            StatusRenderer renderer = new StatusRenderer();
            for (int i = 0; i < COLUMNS.length; i++) {
                table.getColumnModel().getColumn(i).setCellRenderer(renderer);
            }
            table.getColumnModel().getColumn(0).setMaxWidth(70);
            table.getColumnModel().getColumn(6).setMaxWidth(90);

            panel.add(search, BorderLayout.NORTH);
            panel.add(new JScrollPane(table), BorderLayout.CENTER);
            return panel;
        }

        private JPanel buildFooter() {
            JPanel panel = new JPanel(new BorderLayout());
            panel.setBorder(BorderFactory.createEmptyBorder(10, 12, 12, 12));

            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            JButton renew = primaryButton("Renew");
            JButton remove = new JButton("Remove");
            renew.addActionListener(e -> renewSelected());
            remove.addActionListener(e -> removeSelected());
            buttons.add(renew);
            buttons.add(remove);

            statsLabel.setForeground(Color.DARK_GRAY);
            panel.add(buttons, BorderLayout.WEST);
            panel.add(statsLabel, BorderLayout.EAST);
            return panel;
        }

        private JButton primaryButton(String text) {
            JButton button = new JButton(text);
            button.setBackground(ACCENT);
            button.setForeground(Color.WHITE);
            button.setOpaque(true);
            button.setBorderPainted(false);
            button.setFocusPainted(false);
            button.setBorder(BorderFactory.createEmptyBorder(7, 16, 7, 16));
            return button;
        }

        private void addMember() {
            String name = nameField.getText().trim();
            String phone = phoneField.getText().replaceAll("[\\s-]", "");
            if (name.isEmpty()) {
                warn("Please enter the member's name.");
                nameField.requestFocusInWindow();
                return;
            }
            if (!phone.matches("\\+?\\d{7,15}")) {
                warn("Phone must be 7 to 15 digits.");
                phoneField.requestFocusInWindow();
                return;
            }
            if (store.phoneExists(phone)) {
                warn("A member with this phone number already exists.");
                phoneField.requestFocusInWindow();
                return;
            }
            attempt(() -> store.add(name, phone, (Plan) planBox.getSelectedItem()));
            nameField.setText("");
            phoneField.setText("");
            nameField.requestFocusInWindow();
            refresh();
        }

        private void renewSelected() {
            Member member = selected();
            if (member == null) return;
            String message = "Renew " + member.getName() + " on the " + member.getPlan().getLabel()
                    + " plan for " + member.getPlan().getFee() + "?";
            if (confirm(message, "Confirm renewal")) {
                attempt(() -> store.renew(member));
                refresh();
            }
        }

        private void removeSelected() {
            Member member = selected();
            if (member == null) return;
            if (confirm("Remove " + member.getName() + " permanently?", "Confirm removal")) {
                attempt(() -> store.remove(member));
                refresh();
            }
        }

        private Member selected() {
            int row = table.getSelectedRow();
            if (row < 0) {
                warn("Select a member from the table first.");
                return null;
            }
            return visible.get(table.convertRowIndexToModel(row));
        }

        private void refresh() {
            int row = table.getSelectedRow();
            Member keep = row >= 0 ? visible.get(table.convertRowIndexToModel(row)) : null;

            visible = store.search(searchField.getText());
            model.setRowCount(0);
            for (Member m : visible) {
                model.addRow(new Object[]{m.getId(), m.getName(), m.getPhone(), m.getPlan().getLabel(),
                        m.getJoined(), m.getExpiry(), m.daysLeft(), m.status()});
            }

            int index = keep == null ? -1 : visible.indexOf(keep);
            if (index >= 0) {
                int viewRow = table.convertRowIndexToView(index);
                table.setRowSelectionInterval(viewRow, viewRow);
            }
            statsLabel.setText("Total " + store.total() + "   |   Active " + store.count(true)
                    + "   |   Expired " + store.count(false));
        }

        private void attempt(Runnable action) {
            try {
                action.run();
            } catch (UncheckedIOException e) {
                JOptionPane.showMessageDialog(this, e.getMessage(), "Save failed", JOptionPane.ERROR_MESSAGE);
            }
        }

        private boolean confirm(String message, String title) {
            return JOptionPane.showConfirmDialog(this, message, title, JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
        }

        private void warn(String message) {
            JOptionPane.showMessageDialog(this, message, "Check input", JOptionPane.WARNING_MESSAGE);
        }

        @SuppressWarnings("serial")
        private static class StatusRenderer extends DefaultTableCellRenderer {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                           boolean focus, int row, int col) {
                Object shown = value instanceof LocalDate ? DATE_FORMAT.format((LocalDate) value) : value;
                Component c = super.getTableCellRendererComponent(t, shown, selected, focus, row, col);
                boolean statusColumn = t.convertColumnIndexToModel(col) == STATUS_COLUMN;
                setHorizontalAlignment(value instanceof Number ? CENTER : LEFT);
                setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
                c.setFont(c.getFont().deriveFont(statusColumn ? Font.BOLD : Font.PLAIN));
                if (!selected) {
                    c.setForeground(statusColumn ? colorFor(String.valueOf(value)) : Color.BLACK);
                }
                return c;
            }

            private Color colorFor(String status) {
                switch (status) {
                    case "Active": return GREEN;
                    case "Expiring": return AMBER;
                    default: return RED;
                }
            }
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            } catch (Exception ignored) {
            }
            new GymApp().setVisible(true);
        });
    }
}
