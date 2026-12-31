package com.slowzupdater.core;

import com.slowzupdater.core.Data.Config;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.Plan;
import com.slowzupdater.core.Data.State;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JTextField;
import javax.swing.DefaultCellEditor;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The helper process (java -cp slowzupdater.jar:gson.jar com.slowzupdater.core.Helper mode plan.json [window]).
 * It runs outside the game, so it can replace mod jars once the game has closed and open the game again.
 * <ul>
 * <li>choose: the window shown before Minecraft loads; prints CONTINUE or UPDATE for the waiting game, then updates.</li>
 * <li>apply: waits for the game to close, puts the files in place, and opens the game again if the plan says so.</li>
 * </ul>
 */
public final class Helper {
    private static PrintStream signal;

    private Helper() {}

    public static void main(String[] args) throws Exception {
        signal = System.out;
        // nothing but the answer goes to the game on stdout
        System.setOut(System.err);
        String mode = args[0];
        Path planFile = Path.of(args[1]);
        Plan plan = Plan.read(planFile);
        L.setLang(plan.lang);
        try {
            HelperLaunch.cleanup(Path.of(plan.gameDir), Path.of(Helper.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        } catch (Exception ignored) {
        }
        boolean window = args.length > 2 && args[2].equals("window");
        if (mode.equals("choose")) {
            theme();
            SwingUtilities.invokeLater(() -> new Chooser(plan, planFile).show());
        } else {
            if (window) theme();
            applyAndRelaunch(plan, planFile, window, null);
        }
    }

    static void answer(String s) {
        signal.println(s);
        signal.flush();
        signal.close();
    }

    static void theme() {
        try {
            UIManager.put("control", new Color(38, 41, 48));
            UIManager.put("info", new Color(54, 58, 66));
            UIManager.put("nimbusBase", new Color(24, 26, 31));
            UIManager.put("nimbusFocus", new Color(96, 150, 215));
            UIManager.put("nimbusLightBackground", new Color(30, 33, 39));
            UIManager.put("nimbusSelectionBackground", new Color(58, 98, 156));
            UIManager.put("nimbusSelectedText", Color.WHITE);
            UIManager.put("nimbusDisabledText", new Color(125, 130, 140));
            UIManager.put("text", new Color(228, 231, 236));
            UIManager.put("nimbusOrange", new Color(239, 108, 0));
            for (UIManager.LookAndFeelInfo i : UIManager.getInstalledLookAndFeels())
                if (i.getName().equals("Nimbus")) UIManager.setLookAndFeel(i.getClassName());
        } catch (Exception ignored) {
        }
    }

    static void browse(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return;
            }
        } catch (Exception ignored) {
        }
        String os = System.getProperty("os.name").toLowerCase();
        try {
            if (os.contains("win")) new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            else if (os.contains("mac")) new ProcessBuilder("open", url).start();
            else new ProcessBuilder("xdg-open", url).start();
        } catch (Exception ignored) {
        }
    }

    static String size(long b) {
        if (b <= 0) return "";
        if (b < 1024 * 1024) return Math.max(1, b / 1024) + " KB";
        return String.format("%.1f MB", b / 1048576.0);
    }

    static void waitForGame(long pid) {
        ProcessHandle.of(pid).ifPresent(h -> {
            try {
                h.onExit().get(10, TimeUnit.MINUTES);
            } catch (Exception ignored) {
            }
        });
        try {
            Thread.sleep(400);
        } catch (InterruptedException ignored) {
        }
    }

    /** Downloads, waits for the game, applies, reopens the game. With a window, everything shows in it. */
    static void applyAndRelaunch(Plan plan, Path planFile, boolean window, Progress shown) {
        Progress ui = shown != null ? shown : window ? Progress.open() : null;
        Path game = Path.of(plan.gameDir);
        List<Item> todo = new ArrayList<>();
        for (Item it : plan.items) if (!it.manual()) todo.add(it);
        // download while the game is closing
        List<String> errors = new ArrayList<>();
        int i = 0;
        for (Item it : todo) {
            i++;
            if (it.remove) continue;
            final int k = i;
            if (ui != null) ui.status(L.t("prog_dl", it.name, k, todo.size()), k - 1, todo.size());
            try {
                Applier.stage(game, it, got -> {
                    if (ui != null && it.size > 0) ui.fraction(k - 1 + Math.min(1.0, got / (double) it.size), todo.size());
                });
            } catch (Exception e) {
                errors.add(it.name + ": " + e.getMessage());
                it.selected = false;
            }
        }
        todo.removeIf(it -> !it.remove && it.staged == null);
        if (ui != null) ui.status(L.t("prog_wait"), todo.size(), todo.size());
        waitForGame(plan.pid);
        if (ui != null) ui.status(L.t("prog_apply"), todo.size(), todo.size());
        Plan p = Data.GSON.fromJson(Data.GSON.toJson(plan), Plan.class);
        p.items = todo;
        errors.addAll(Applier.apply(p, 60, s -> {
            if (ui != null) ui.status(s, 0, 1);
        }));
        try {
            Files.deleteIfExists(planFile);
            Files.deleteIfExists(Plan.pending(game));
        } catch (Exception ignored) {
        }
        boolean reopen = !plan.relaunch.isEmpty();
        boolean opened = false;
        if (reopen) {
            if (ui != null) ui.status(L.t("prog_relaunch"), 1, 1);
            opened = relaunch(plan);
        }
        if (ui == null) System.exit(0);
        int applied = todo.size() - errors.size();
        if (errors.isEmpty() && (opened || !reopen)) {
            ui.status(L.t("prog_done", Math.max(0, applied)), 1, 1);
            sleep(1500);
            System.exit(0);
        }
        StringBuilder sb = new StringBuilder();
        if (!errors.isEmpty()) {
            sb.append(L.t("prog_errors")).append('\n');
            for (String e : errors) sb.append("• ").append(e).append('\n');
            sb.append('\n').append(L.t("prog_backup")).append('\n');
        }
        if (reopen && !opened) sb.append('\n').append(L.t("prog_relaunch_fail"));
        ui.finish(L.t("prog_done", Math.max(0, applied)), sb.toString(), reopen && !opened ? null : () -> {});
    }

    static boolean relaunch(Plan plan) {
        try {
            Path log = Path.of(plan.gameDir, "slowzupdater", "relaunch.log");
            Files.createDirectories(log.getParent());
            ProcessBuilder pb = new ProcessBuilder(plan.relaunch).directory(new File(plan.workDir));
            pb.redirectErrorStream(true);
            pb.redirectOutput(log.toFile());
            Process pr = pb.start();
            if (pr.waitFor(6, TimeUnit.SECONDS)) return pr.exitValue() == 0;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    // ------------------------------------------------------------------ progress window
    static final class Progress {
        JFrame frame;
        JLabel label;
        JProgressBar bar;
        JTextArea text;
        JPanel buttons;

        static Progress open() {
            Progress p = new Progress();
            try {
                SwingUtilities.invokeAndWait(() -> p.build(null));
            } catch (Exception ignored) {
            }
            return p;
        }

        void build(JFrame reuse) {
            frame = reuse != null ? reuse : new JFrame(L.t("prog_title"));
            frame.setTitle(L.t("prog_title"));
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            JPanel root = new JPanel(new BorderLayout(10, 10));
            root.setBorder(BorderFactory.createEmptyBorder(16, 18, 16, 18));
            label = new JLabel(" ");
            label.setFont(label.getFont().deriveFont(Font.BOLD, 14f));
            bar = new JProgressBar(0, 1000);
            bar.setPreferredSize(new Dimension(460, 18));
            JPanel top = new JPanel();
            top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
            label.setAlignmentX(Component.LEFT_ALIGNMENT);
            bar.setAlignmentX(Component.LEFT_ALIGNMENT);
            top.add(label);
            top.add(Box.createVerticalStrut(10));
            top.add(bar);
            root.add(top, BorderLayout.NORTH);
            text = new JTextArea(6, 50);
            text.setEditable(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setVisible(false);
            root.add(new JScrollPane(text), BorderLayout.CENTER);
            buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            root.add(buttons, BorderLayout.SOUTH);
            frame.setContentPane(root);
            frame.setSize(560, 170);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            frame.toFront();
        }

        void status(String s, double done, int total) {
            SwingUtilities.invokeLater(() -> {
                label.setText(s);
                bar.setValue(total <= 0 ? 0 : (int) (1000 * done / total));
            });
        }

        void fraction(double done, int total) {
            SwingUtilities.invokeLater(() -> bar.setValue(total <= 0 ? 0 : (int) (1000 * done / total)));
        }

        void finish(String title, String details, Runnable ok) {
            SwingUtilities.invokeLater(() -> {
                label.setText(title);
                bar.setValue(1000);
                text.setText(details);
                text.setVisible(!details.isEmpty());
                buttons.removeAll();
                JButton close = new JButton(L.t("close"));
                close.addActionListener(e -> System.exit(0));
                buttons.add(close);
                frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
                frame.setSize(600, details.isEmpty() ? 170 : 340);
                frame.revalidate();
            });
        }
    }

    // ------------------------------------------------------------------ the window before the game
    static final class Chooser {
        final Plan plan;
        final Path planFile;
        final Path game;
        final Config cfg;
        final List<Item> rows = new ArrayList<>();
        JFrame frame;
        JLabel header;
        Model model;
        JTable table;
        JCheckBox dontAsk;
        JButton open, reinstall;
        boolean full, decided;

        Chooser(Plan plan, Path planFile) {
            this.plan = plan;
            this.planFile = planFile;
            this.game = Path.of(plan.gameDir);
            this.cfg = Config.load(game);
            rows.addAll(plan.items);
        }

        final class Model extends AbstractTableModel {
            final String[] cols = {"", L.t("col_name"), L.t("col_old"), L.t("col_new"), L.t("col_src"), L.t("col_size")};

            public int getRowCount() {
                return rows.size();
            }

            public int getColumnCount() {
                return cols.length;
            }

            public String getColumnName(int c) {
                return cols[c];
            }

            public Class<?> getColumnClass(int c) {
                return c == 0 ? Boolean.class : String.class;
            }

            public boolean isCellEditable(int r, int c) {
                return c == 0 && !rows.get(r).manual();
            }

            public Object getValueAt(int r, int c) {
                Item it = rows.get(r);
                return switch (c) {
                    case 0 -> it.selected && !it.manual();
                    case 1 -> it.name + tags(it);
                    case 2 -> it.oldVersion == null ? "—" : it.oldVersion;
                    case 3 -> it.remove ? L.t("remove_action") : it.manual() ? L.t("manual") : it.newVersion;
                    case 4 -> it.source;
                    default -> size(it.size);
                };
            }

            public void setValueAt(Object v, int r, int c) {
                if (c == 0) rows.get(r).selected = (Boolean) v;
                fireTableCellUpdated(r, c);
                refresh();
            }
        }

        static String tags(Item it) {
            StringBuilder sb = new StringBuilder();
            if (it.oldFile == null && !it.remove) sb.append("  [").append(L.t("new_file")).append(']');
            if (it.remove) sb.append("  [").append(L.t("removed")).append(']');
            if (it.reinstall) sb.append("  [").append(L.t("same")).append(']');
            if (it.channel != null && !it.channel.isEmpty() && !it.channel.equals("release")) sb.append("  [").append(it.channel).append(']');
            if (it.live) sb.append("  [").append(L.t("live")).append(']');
            return sb.toString();
        }

        void show() {
            frame = new JFrame(L.t("title") + " " + Data.Version.V);
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    skip();
                }
            });
            JPanel root = new JPanel(new BorderLayout(10, 10));
            root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));
            header = new JLabel();
            header.setFont(header.getFont().deriveFont(14f));
            JPanel north = new JPanel();
            north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
            JPanel hr = new JPanel(new BorderLayout());
            hr.add(header, BorderLayout.WEST);
            north.add(hr);
            north.add(Box.createVerticalStrut(8));
            north.add(sourcesBar());
            root.add(north, BorderLayout.NORTH);

            model = new Model();
            table = new JTable(model);
            table.setRowHeight(24);
            table.setFillsViewportHeight(true);
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            table.getColumnModel().getColumn(0).setMaxWidth(34);
            table.getColumnModel().getColumn(1).setPreferredWidth(230);
            table.getColumnModel().getColumn(2).setPreferredWidth(130);
            table.getColumnModel().getColumn(3).setPreferredWidth(170);
            table.getColumnModel().getColumn(4).setPreferredWidth(100);
            table.getColumnModel().getColumn(5).setPreferredWidth(70);
            DefaultTableCellRenderer render = new DefaultTableCellRenderer() {
                @Override
                public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int r, int c) {
                    Component comp = super.getTableCellRendererComponent(t, v, sel, focus, r, c);
                    Item it = rows.get(t.convertRowIndexToModel(r));
                    if (!sel) comp.setForeground(it.manual() ? new Color(255, 183, 77) : it.remove ? new Color(239, 154, 154)
                            : c == 3 ? new Color(129, 199, 132) : new Color(228, 231, 236));
                    return comp;
                }
            };
            for (int c = 1; c < 6; c++) table.getColumnModel().getColumn(c).setCellRenderer(render);
            table.getSelectionModel().addListSelectionListener(e -> refresh());
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) openSelected();
                }
            });
            root.add(new JScrollPane(table), BorderLayout.CENTER);

            JPanel south = new JPanel();
            south.setLayout(new BoxLayout(south, BoxLayout.Y_AXIS));
            JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            JButton all = new JButton(L.t("all"));
            all.addActionListener(e -> setAll(true));
            JButton none = new JButton(L.t("none"));
            none.addActionListener(e -> setAll(false));
            JButton ignore = new JButton(L.t("ignore"));
            ignore.setToolTipText(L.t("ignore_tip"));
            ignore.addActionListener(e -> ignoreTicked());
            open = new JButton(L.t("open_page"));
            open.addActionListener(e -> openSelected());
            row1.add(all);
            row1.add(none);
            row1.add(ignore);
            row1.add(open);
            JButton tut = new JButton(L.t("w_tutorial"));
            tut.addActionListener(e -> tutorial(frame));
            row1.add(tut);
            if (!cfg.packs.isEmpty()) {
                reinstall = new JButton(L.t("reinstall"));
                reinstall.setToolTipText("<html><div style='width:280px'>" + L.t("reinstall_tip") + "</div></html>");
                reinstall.addActionListener(e -> loadFull());
                row1.add(reinstall);
            }
            south.add(row1);
            south.add(Box.createVerticalStrut(8));
            boolean anyManual = rows.stream().anyMatch(Item::manual);
            if (anyManual) {
                JLabel note = new JLabel("<html><div style='width:640px;color:#FFB74D'>" + L.t("manual_note") + "</div></html>");
                JPanel nr = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
                nr.add(note);
                south.add(nr);
                south.add(Box.createVerticalStrut(6));
            }
            JPanel row2 = new JPanel(new BorderLayout());
            dontAsk = new JCheckBox(L.t("dont_ask"));
            row2.add(dontAsk, BorderLayout.WEST);
            JPanel act = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            JButton skip = new JButton(L.t("skip"));
            skip.setToolTipText(L.t("skip_tip"));
            skip.addActionListener(e -> skip());
            JButton update = new JButton(L.t("update"));
            update.setFont(update.getFont().deriveFont(Font.BOLD));
            update.addActionListener(e -> update());
            JButton quit = new JButton(L.t("dont_launch"));
            quit.setToolTipText(L.t("dont_launch_tip"));
            quit.addActionListener(e -> quit());
            act.add(quit);
            act.add(skip);
            act.add(update);
            row2.add(act, BorderLayout.EAST);
            south.add(row2);
            root.add(south, BorderLayout.SOUTH);

            frame.setContentPane(root);
            frame.setSize(900, 520);
            frame.setMinimumSize(new Dimension(720, 360));
            frame.setLocationRelativeTo(null);
            refresh();
            if (plan.checkNow && cfg.configured()) recheck();
            frame.setVisible(true);
            frame.setAlwaysOnTop(true);
            frame.toFront();
            frame.requestFocus();
            frame.setAlwaysOnTop(false);
        }

        JTextField link, key;
        JComboBox<String> def;
        JButton find;
        JLabel srcInfo;

        /** How the updater works, in plain words (with the Windows launcher note). */
        void tutorial(java.awt.Component parent) {
            boolean win = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
            String html = "<html><div style='width:520px'>" + L.t("w_tutorial_text") + (win ? "<br><br>" + L.t("w_tutorial_windows") : "") + "</div></html>";
            javax.swing.JOptionPane.showMessageDialog(parent, html, L.t("w_tutorial"), javax.swing.JOptionPane.INFORMATION_MESSAGE);
        }

        /** Where to update from, right in this window: modpack / GitHub link, default source, CurseForge key, each mod. */
        JPanel sourcesBar() {
            JPanel box = new JPanel();
            box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
            box.setBorder(BorderFactory.createTitledBorder(L.t("w_sources")));
            JPanel a = new JPanel(new BorderLayout(6, 0));
            link = new JTextField();
            link.setToolTipText(L.t("w_link_tip"));
            a.add(new JLabel(L.t("w_link")), BorderLayout.WEST);
            a.add(link, BorderLayout.CENTER);
            JPanel ab = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            JButton addPack = new JButton(L.t("w_add_pack"));
            addPack.setToolTipText(L.t("w_link_tip"));
            addPack.addActionListener(e -> addSource(true));
            JButton addGh = new JButton(L.t("w_add_github"));
            addGh.setToolTipText(L.t("w_add_github_tip"));
            addGh.addActionListener(e -> addSource(false));
            ab.add(addPack);
            ab.add(addGh);
            a.add(ab, BorderLayout.EAST);
            box.add(a);
            box.add(Box.createVerticalStrut(4));
            JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            b.add(new JLabel(L.t("w_default")));
            def = new JComboBox<>(new String[]{L.t("w_none"), "Modrinth", "CurseForge"});
            def.setSelectedIndex(cfg.defaultSource.equals("modrinth") ? 1 : cfg.defaultSource.equals("curseforge") ? 2 : 0);
            def.setToolTipText(L.t("w_default_tip"));
            def.addActionListener(e -> {
                cfg.defaultSource = switch (def.getSelectedIndex()) {
                    case 1 -> "modrinth";
                    case 2 -> "curseforge";
                    default -> "";
                };
                cfg.save(game);
            });
            b.add(def);
            b.add(new JLabel("   " + L.t("w_cf_key")));
            key = new JTextField(cfg.curseforgeKey, 16);
            key.setToolTipText(L.t("w_cf_key_tip"));
            b.add(key);
            b.add(new JLabel("   " + L.t("w_mode")));
            JComboBox<String> mode = new JComboBox<>(new String[]{L.t("w_mode_pack"), L.t("w_mode_mods")});
            mode.setSelectedIndex("mods".equals(cfg.packMode) ? 1 : 0);
            mode.setToolTipText("<html><div style='width:320px'>" + L.t("w_mode_tip") + "</div></html>");
            mode.addActionListener(e -> {
                cfg.packMode = mode.getSelectedIndex() == 1 ? "mods" : "pack";
                cfg.save(game);
                recheck();
            });
            b.add(mode);
            JButton per = new JButton(L.t("w_per_mod"));
            per.setToolTipText(L.t("w_per_mod_tip"));
            per.addActionListener(e -> perMod());
            b.add(per);
            find = new JButton(L.t("w_find"));
            find.setFont(find.getFont().deriveFont(Font.BOLD));
            find.addActionListener(e -> recheck());
            b.add(find);
            box.add(b);
            srcInfo = new JLabel();
            srcInfo.setForeground(new Color(144, 164, 174));
            JPanel c = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            c.add(srcInfo);
            box.add(c);
            showSources();
            return box;
        }

        void showSources() {
            List<String> parts = new ArrayList<>();
            for (String p : cfg.packs) parts.add("Modpack: " + p);
            for (Config.GitHub g : cfg.github) if (!g.repo.equalsIgnoreCase("Slowzzl/slowz-updater")) parts.add("GitHub: " + g.repo);
            long own = cfg.modSources.values().stream().filter(v -> !v.equals("off")).count();
            if (own > 0) parts.add(L.t("w_own", own));
            srcInfo.setText(parts.isEmpty() ? L.t("w_no_sources") : String.join("   ·   ", parts));
        }

        void addSource(boolean pack) {
            String t = link.getText().trim();
            if (t.isEmpty()) return;
            if (pack) {
                if (!t.startsWith("http://") && !t.startsWith("https://") && !t.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                    srcInfo.setText(L.t("w_bad"));
                    return;
                }
                if (!cfg.packs.contains(t)) cfg.packs.add(t);
            } else {
                String[] parts = t.replaceFirst("^(?i)(https?://)?(www\\.)?github\\.com/", "").split("\\s+", 2);
                String[] seg = parts[0].split("/");
                if (seg.length < 2) {
                    srcInfo.setText(L.t("w_bad"));
                    return;
                }
                cfg.github.add(new Config.GitHub(seg[0] + "/" + seg[1].replaceAll("\\.git$", ""), parts.length > 1 ? parts[1].trim() : ""));
            }
            cfg.save(game);
            link.setText("");
            showSources();
            recheck();
        }

        /** Looks again with the sources as they are now. */
        void recheck() {
            cfg.curseforgeKey = key.getText().trim();
            cfg.save(game);
            find.setEnabled(false);
            header.setText(L.t("st_hashing", plan.mods == null ? 0 : plan.mods.size()));
            new Thread(() -> {
                State st = State.load(game);
                Checker.Result res = Checker.check(cfg, st, game, plan.mc, plan.mods, false, s -> SwingUtilities.invokeLater(() -> header.setText(s)));
                SwingUtilities.invokeLater(() -> {
                    rows.clear();
                    rows.addAll(res.items);
                    plan.packIndex = res.packIndex;
                    full = false;
                    model.fireTableDataChanged();
                    find.setEnabled(true);
                    refresh();
                    if (!res.errors.isEmpty()) header.setText("<html>" + String.join("<br>", res.errors) + "</html>");
                });
            }, "slowzupdater-recheck").start();
        }

        /** Each mod's source, in a table: default, Modrinth, CurseForge, off, or typed github:owner/repo / url:link. */
        void perMod() {
            JDialog d = new JDialog(frame, L.t("w_per_mod"), true);
            JLabel wait = new JLabel(L.t("w_checking"));
            wait.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
            d.setContentPane(wait);
            d.setSize(760, 480);
            d.setLocationRelativeTo(frame);
            new Thread(() -> {
                List<Checker.ModInfo> mods = Checker.discover(cfg, State.load(game), game, plan.mods, s -> {});
                SwingUtilities.invokeLater(() -> fillPerMod(d, mods));
            }, "slowzupdater-discover").start();
            d.setVisible(true);
            showSources();
        }

        void fillPerMod(JDialog d, List<Checker.ModInfo> mods) {
            String dflt = L.t("w_follow"), off = L.t("w_off");
            String[] choices = {dflt, "modrinth", "curseforge", off, "github:", "url:https://"};
            AbstractTableModel m = new AbstractTableModel() {
                final String[] cols = {L.t("col_name"), L.t("col_old"), L.t("w_found_on"), L.t("w_source")};

                public int getRowCount() {
                    return mods.size();
                }

                public int getColumnCount() {
                    return 4;
                }

                public String getColumnName(int c) {
                    return cols[c];
                }

                public boolean isCellEditable(int r, int c) {
                    return c == 3;
                }

                public Object getValueAt(int r, int c) {
                    Checker.ModInfo mi = mods.get(r);
                    return switch (c) {
                        case 0 -> mi.name;
                        case 1 -> mi.version;
                        case 2 -> (mi.modrinth ? "Modrinth " : "") + (mi.curseforge ? "CurseForge" : "");
                        default -> {
                            String s = cfg.modSources.get(mi.key);
                            yield s == null ? dflt : s.equals("off") ? off : s;
                        }
                    };
                }

                public void setValueAt(Object v, int r, int c) {
                    String s = v == null ? "" : v.toString().trim();
                    Checker.ModInfo mi = mods.get(r);
                    if (s.isEmpty() || s.equals(dflt)) cfg.modSources.remove(mi.key);
                    else if (s.equals(off)) cfg.modSources.put(mi.key, "off");
                    else if (s.equals("modrinth") || s.equals("curseforge")) cfg.modSources.put(mi.key, s);
                    else if (s.matches("github:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(#.+)?")) cfg.modSources.put(mi.key, s);
                    else if (s.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) cfg.modSources.put(mi.key, "github:" + s);
                    else if (s.matches("(?i)(url:)?https?://\\S+") && s.length() > 12) cfg.modSources.put(mi.key, s.startsWith("url:") ? s : "url:" + s);
                    cfg.save(game);
                    fireTableRowsUpdated(r, r);
                }
            };
            JTable t = new JTable(m);
            t.setRowHeight(24);
            JComboBox<String> combo = new JComboBox<>(choices);
            combo.setEditable(true);
            t.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(combo));
            t.getColumnModel().getColumn(0).setPreferredWidth(220);
            t.getColumnModel().getColumn(3).setPreferredWidth(220);
            JPanel p = new JPanel(new BorderLayout(6, 6));
            p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            p.add(new JLabel("<html><div style='width:680px'>" + L.t("w_per_mod_help") + "</div></html>"), BorderLayout.NORTH);
            p.add(new JScrollPane(t), BorderLayout.CENTER);
            JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            JButton allMr = new JButton(L.t("w_all_mr"));
            allMr.addActionListener(e -> {
                for (Checker.ModInfo mi : mods) if (mi.modrinth && !cfg.modSources.containsKey(mi.key)) cfg.modSources.put(mi.key, "modrinth");
                cfg.save(game);
                m.fireTableDataChanged();
            });
            JButton allCf = new JButton(L.t("w_all_cf"));
            allCf.addActionListener(e -> {
                for (Checker.ModInfo mi : mods) if (mi.curseforge && !cfg.modSources.containsKey(mi.key)) cfg.modSources.put(mi.key, "curseforge");
                cfg.save(game);
                m.fireTableDataChanged();
            });
            JButton ok = new JButton(L.t("close"));
            ok.addActionListener(e -> {
                if (t.isEditing()) t.getCellEditor().stopCellEditing();
                d.dispose();
            });
            bottom.add(allMr);
            bottom.add(allCf);
            bottom.add(ok);
            p.add(bottom, BorderLayout.SOUTH);
            d.setContentPane(p);
            d.revalidate();
        }

        void refresh() {
            long n = rows.stream().filter(i -> i.selected && !i.manual()).count();
            header.setText(full ? L.t("header_full", rows.size())
                    : !rows.isEmpty() ? L.t("header", rows.size()) : cfg.configured() ? L.t("w_up_to_date") : L.t("w_unconfigured"));
            int r = table.getSelectedRow();
            Item sel = r < 0 ? null : rows.get(table.convertRowIndexToModel(r));
            open.setEnabled(sel != null && (sel.page != null || sel.manualUrl != null));
            frame.setTitle(L.t("title") + " " + Data.Version.V + "  ·  " + n + "/" + rows.size());
        }

        void setAll(boolean v) {
            for (Item it : rows) if (!it.manual()) it.selected = v;
            model.fireTableDataChanged();
            refresh();
        }

        void openSelected() {
            int r = table.getSelectedRow();
            if (r < 0) return;
            Item it = rows.get(table.convertRowIndexToModel(r));
            browse(it.manual() && it.manualUrl != null ? it.manualUrl : it.page != null ? it.page : it.manualUrl);
        }

        void ignoreTicked() {
            List<Item> gone = new ArrayList<>();
            for (Item it : rows) if (it.selected && !it.manual()) gone.add(it);
            if (gone.isEmpty()) return;
            for (Item it : gone) if (!cfg.ignored.contains(it.key())) cfg.ignored.add(it.key());
            cfg.save(game);
            rows.removeAll(gone);
            model.fireTableDataChanged();
            refresh();
            refresh();
        }

        void loadFull() {
            reinstall.setEnabled(false);
            header.setText(L.t("loading_full"));
            new Thread(() -> {
                State st = State.load(game);
                Checker.Result res = Checker.check(cfg, st, game, plan.mc, plan.mods, true, s -> SwingUtilities.invokeLater(() -> header.setText(s)));
                SwingUtilities.invokeLater(() -> {
                    rows.clear();
                    for (Item it : res.items) if (it.pack) rows.add(it);
                    plan.packIndex = res.packIndex;
                    full = true;
                    model.fireTableDataChanged();
                    refresh();
                    if (!res.errors.isEmpty()) header.setText("<html>" + String.join("<br>", res.errors) + "</html>");
                });
            }, "slowzupdater-full").start();
        }

        void saveDontAsk() {
            if (dontAsk.isSelected()) {
                cfg.askOnLaunch = false;
                cfg.save(game);
            }
        }

        /** "Don't launch": nothing is updated and the game does not open. */
        void quit() {
            if (decided) return;
            decided = true;
            saveDontAsk();
            answer("QUIT");
            frame.dispose();
            System.exit(0);
        }

        void skip() {
            if (decided) return;
            decided = true;
            saveDontAsk();
            answer("CONTINUE");
            frame.dispose();
            System.exit(0);
        }

        void update() {
            if (decided) return;
            List<Item> chosen = new ArrayList<>();
            for (Item it : rows) if (it.selected && !it.manual()) chosen.add(it);
            if (chosen.isEmpty()) {
                skip();
                return;
            }
            decided = true;
            saveDontAsk();
            plan.items = chosen;
            answer("UPDATE");
            Progress p = new Progress();
            p.build(frame);
            new Thread(() -> applyAndRelaunch(plan, planFile, true, p), "slowzupdater-apply").start();
        }
    }
}
