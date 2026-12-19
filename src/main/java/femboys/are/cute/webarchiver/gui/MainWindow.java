package femboys.are.cute.webarchiver.gui;

import com.formdev.flatlaf.FlatDarkLaf;
import femboys.are.cute.webarchiver.browser.BrowserFinder;
import femboys.are.cute.webarchiver.capture.CaptureOptions;
import femboys.are.cute.webarchiver.capture.Crawler;
import femboys.are.cute.webarchiver.capture.MirrorBuilder;
import femboys.are.cute.webarchiver.util.Os;
import femboys.are.cute.webarchiver.util.Progress;
import femboys.are.cute.webarchiver.util.Timestamps;
import femboys.are.cute.webarchiver.util.Urls;
import femboys.are.cute.webarchiver.viewer.ArchiveIndex;
import femboys.are.cute.webarchiver.viewer.ViewerServer;
import femboys.are.cute.webarchiver.wayback.WaybackDownloader;
import femboys.are.cute.webarchiver.wayback.WaybackOptions;
import femboys.are.cute.webarchiver.warc.Snapshot;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainWindow extends JFrame {

    private final JTextArea log = new JTextArea();
    private final JProgressBar bar = new JProgressBar();
    private final JLabel status = new JLabel("Ready");
    private final JButton stop = new JButton("Stop");
    private final List<JButton> startButtons = new ArrayList<>();
    private final AtomicBoolean cancel = new AtomicBoolean();
    private volatile boolean running;
    private ViewerServer viewer;

    private final JTextField capUrl = new JTextField();
    private final JComboBox<String> capMode = new JComboBox<>(new String[]{"Auto (HTTP first, browser when needed)", "HTTP only", "Always browser"});
    private final JComboBox<String> capBrowserMode = new JComboBox<>(new String[]{"Headless, visible on bot protection", "Headless only", "Always visible"});
    private final JSpinner capDepth = new JSpinner(new SpinnerNumberModel(2, 0, 100, 1));
    private final JSpinner capMaxPages = new JSpinner(new SpinnerNumberModel(200, 1, 1_000_000, 10));
    private final JSpinner capDelay = new JSpinner(new SpinnerNumberModel(500, 0, 60_000, 100));
    private final JSpinner capWait = new JSpinner(new SpinnerNumberModel(0, 0, 120_000, 500));
    private final JSpinner capThreads = new JSpinner(new SpinnerNumberModel(4, 1, 32, 1));
    private final JCheckBox capSub = new JCheckBox("Follow subdomains");
    private final JCheckBox capUnder = new JCheckBox("Stay below start path");
    private final JCheckBox capRobots = new JCheckBox("Respect robots.txt", true);
    private final JCheckBox capScroll = new JCheckBox("Scroll pages (lazy loading)", true);
    private final JCheckBox capMirror = new JCheckBox("Offline folder", true);
    private final JCheckBox capWarc = new JCheckBox("WARC file", true);
    private final JCheckBox capStrip = new JCheckBox("Remove scripts in offline folder");
    private final JTextField capInclude = new JTextField();
    private final JTextField capExclude = new JTextField();

    private final JTextField wbUrl = new JTextField();
    private final JTextField wbFrom = new JTextField();
    private final JTextField wbTo = new JTextField();
    private final JTextField wbAt = new JTextField();
    private final JTextField wbOnly = new JTextField();
    private final JTextField wbExclude = new JTextField();
    private final JCheckBox wbAll = new JCheckBox("All timestamps");
    private final JCheckBox wbExact = new JCheckBox("Exact URL only");
    private final JCheckBox wbRewritten = new JCheckBox("Wayback-rewritten files");
    private final JCheckBox wbSub = new JCheckBox("Whole domain (all subdomains)");
    private final JCheckBox wbRecursive = new JCheckBox("Discover subdomains");
    private final JSpinner wbSubDepth = new JSpinner(new SpinnerNumberModel(1, 1, 10, 1));
    private final JCheckBox wbReq = new JCheckBox("Page requisites");
    private final JCheckBox wbErrors = new JCheckBox("Include redirects and errors");
    private final JCheckBox wbDupes = new JCheckBox("Keep duplicates");
    private final JCheckBox wbResume = new JCheckBox("Resume last download");
    private final JCheckBox wbReset = new JCheckBox("Reset saved state");
    private final JCheckBox wbKeep = new JCheckBox("Keep state files");
    private final JCheckBox wbMirror = new JCheckBox("Offline folder", true);
    private final JCheckBox wbWarc = new JCheckBox("WARC file", true);
    private final JSpinner wbConc = new JSpinner(new SpinnerNumberModel(1, 1, 16, 1));
    private final JSpinner wbRetry = new JSpinner(new SpinnerNumberModel(3, 0, 20, 1));
    private final JSpinner wbDelay = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 60.0, 0.5));
    private final JSpinner wbPages = new JSpinner(new SpinnerNumberModel(100, 1, 10_000, 10));

    private final DefaultTableModel snapModel = new DefaultTableModel(new String[]{"Site", "Snapshot", "Source", "Start page", "Resources"}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final JTable snapTable = new JTable(snapModel);
    private final List<ArchiveIndex.SnapshotInfo> snapRows = new ArrayList<>();
    private final JSpinner viewerPort = new JSpinner(new SpinnerNumberModel(Settings.viewerPort(), 1024, 65535, 1));
    private final JButton viewerToggle = new JButton("Start viewer");

    private final JTextField setDir = new JTextField(Settings.archiveDir().toString());
    private final JComboBox<String> setBrowser = new JComboBox<>();
    private final JTextField setUa = new JTextField(Settings.userAgent());
    private final JTextArea setHeaders = new JTextArea(Settings.headers(), 3, 40);
    private final JTextArea setExcludes = new JTextArea(Settings.excludes(), 8, 40);

    public static void open() {
        FlatDarkLaf.setup();
        SwingUtilities.invokeLater(() -> new MainWindow().setVisible(true));
    }

    private MainWindow() {
        super("WebArchiver");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                cancel.set(true);
                if (viewer != null) {
                    viewer.stop();
                }
                System.exit(0);
            }
        });
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Capture", scroll(capturePanel()));
        tabs.addTab("Wayback Machine", scroll(waybackPanel()));
        tabs.addTab("Archive", archivePanel());
        tabs.addTab("Settings", scroll(settingsPanel()));
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedIndex() == 2) {
                refreshSnapshots();
            }
        });
        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        log.setLineWrap(true);
        JScrollPane logScroll = new JScrollPane(log);
        logScroll.setPreferredSize(new Dimension(900, 190));
        JPanel bottom = new JPanel(new BorderLayout(8, 6));
        bottom.setBorder(BorderFactory.createEmptyBorder(6, 10, 10, 10));
        JPanel statusRow = new JPanel(new BorderLayout(10, 0));
        statusRow.add(status, BorderLayout.WEST);
        statusRow.add(bar, BorderLayout.CENTER);
        stop.setEnabled(false);
        stop.addActionListener(e -> {
            cancel.set(true);
            status.setText("Stopping...");
        });
        statusRow.add(stop, BorderLayout.EAST);
        bottom.add(statusRow, BorderLayout.NORTH);
        bottom.add(logScroll, BorderLayout.CENTER);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tabs, bottom);
        split.setResizeWeight(0.72);
        setContentPane(split);
        setSize(1000, 820);
        setLocationRelativeTo(null);
    }

    private static JScrollPane scroll(JComponent c) {
        JScrollPane s = new JScrollPane(c);
        s.setBorder(BorderFactory.createEmptyBorder());
        s.getVerticalScrollBar().setUnitIncrement(16);
        return s;
    }

    private static JPanel flow(JComponent... cs) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        for (JComponent c : cs) {
            p.add(c);
            p.add(Box.createHorizontalStrut(16));
        }
        return p;
    }

    private static JPanel grid(JComponent... cs) {
        JPanel p = new JPanel(new java.awt.GridLayout(0, 3, 12, 4));
        for (JComponent c : cs) {
            p.add(c);
        }
        return p;
    }

    private JButton startButton(String text, Runnable r) {
        JButton b = new JButton(text);
        b.putClientProperty("JButton.buttonType", "roundRect");
        b.addActionListener(e -> r.run());
        startButtons.add(b);
        return b;
    }

    private JComponent capturePanel() {
        capUrl.putClientProperty("JTextField.placeholderText", "https://example.com");
        capInclude.putClientProperty("JTextField.placeholderText", "regex, comma separated (optional)");
        capExclude.putClientProperty("JTextField.placeholderText", "regex, comma separated (added to the default list)");
        Form f = new Form();
        f.row("URL", capUrl)
                .row("Mode", capMode)
                .row("Browser", capBrowserMode)
                .row("Link depth", flow(capDepth, new JLabel("Max pages"), capMaxPages))
                .row("Delay (ms)", flow(capDelay, new JLabel("Extra wait (ms)"), capWait, new JLabel("Parallel downloads"), capThreads))
                .row("Scope", grid(capSub, capUnder, capRobots, capScroll))
                .row("Save as", grid(capMirror, capWarc, capStrip))
                .row("Only pages", capInclude)
                .row("Exclude", capExclude)
                .full(flow(startButton("Capture", this::startCapture)))
                .filler();
        return f;
    }

    private JComponent waybackPanel() {
        wbUrl.putClientProperty("JTextField.placeholderText", "example.com or example.com/path");
        wbFrom.putClientProperty("JTextField.placeholderText", "e.g. 2006 or 20060716");
        wbTo.putClientProperty("JTextField.placeholderText", "e.g. 2012");
        wbAt.putClientProperty("JTextField.placeholderText", "newest version at or before this timestamp");
        wbOnly.putClientProperty("JTextField.placeholderText", "text or /regex/i, comma separated");
        wbExclude.putClientProperty("JTextField.placeholderText", "text or /regex/i, comma separated");
        Form f = new Form();
        f.row("URL", wbUrl)
                .row("From", wbFrom)
                .row("To", wbTo)
                .row("Snapshot at", wbAt)
                .row("Only", wbOnly)
                .row("Exclude", wbExclude)
                .row("Options", grid(wbAll, wbExact, wbRewritten, wbSub, wbReq, wbErrors, wbDupes, wbRecursive, new JPanel()))
                .row("Subdomain rounds", flow(wbSubDepth))
                .row("Downloads", flow(new JLabel("Parallel"), wbConc, new JLabel("Retries"), wbRetry, new JLabel("Delay (s)"), wbDelay, new JLabel("Max CDX pages"), wbPages))
                .row("State", grid(wbResume, wbReset, wbKeep))
                .row("Save as", grid(wbMirror, wbWarc, new JPanel()))
                .full(flow(startButton("Download", () -> startWayback(false)), startButton("List files", () -> startWayback(true))))
                .filler();
        return f;
    }

    private JComponent archivePanel() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        snapTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        snapTable.setRowHeight(26);
        snapTable.getColumnModel().getColumn(3).setPreferredWidth(320);
        snapTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    openSelectedInViewer();
                }
            }
        });
        p.add(new JScrollPane(snapTable), BorderLayout.CENTER);
        JButton refresh = new JButton("Refresh");
        refresh.addActionListener(e -> refreshSnapshots());
        JButton view = new JButton("Open in viewer");
        view.addActionListener(e -> openSelectedInViewer());
        JButton mirror = new JButton("Open offline folder");
        mirror.addActionListener(e -> {
            ArchiveIndex.SnapshotInfo s = selected();
            if (s != null) {
                Path idx = s.dir().resolve(Snapshot.MIRROR).resolve("index.html");
                Os.open(Files.exists(idx) ? idx.toString() : s.dir().toString());
            }
        });
        JButton folder = new JButton("Show folder");
        folder.addActionListener(e -> {
            ArchiveIndex.SnapshotInfo s = selected();
            Os.open(s != null ? s.dir().toString() : Settings.archiveDir().toString());
        });
        JButton rebuild = startButton("Rebuild offline folder", () -> {
            ArchiveIndex.SnapshotInfo s = selected();
            if (s == null) {
                return;
            }
            boolean perTs = Snapshot.readMeta(s.dir()).has("allTimestamps") && Snapshot.readMeta(s.dir()).get("allTimestamps").getAsBoolean();
            runJob("Rebuilding offline folder", pr -> MirrorBuilder.build(s.dir(), false, perTs, pr));
        });
        viewerToggle.addActionListener(e -> toggleViewer());
        JButton openViewer = new JButton("Open viewer");
        openViewer.addActionListener(e -> {
            ensureViewer();
            if (viewer != null) {
                Os.open(viewer.base());
            }
        });
        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row1.add(refresh);
        row1.add(view);
        row1.add(mirror);
        row1.add(folder);
        row1.add(rebuild);
        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row2.add(new JLabel("Viewer port"));
        row2.add(viewerPort);
        row2.add(viewerToggle);
        row2.add(openViewer);
        JPanel south = new JPanel();
        south.setLayout(new BoxLayout(south, BoxLayout.Y_AXIS));
        south.add(row1);
        south.add(Box.createVerticalStrut(8));
        south.add(row2);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    private JComponent settingsPanel() {
        setBrowser.setEditable(true);
        setBrowser.addItem("Auto-detect");
        for (BrowserFinder.Browser b : BrowserFinder.findAll()) {
            setBrowser.addItem(b.path().toString());
        }
        String saved = Settings.browserPath();
        setBrowser.setSelectedItem(saved.isBlank() ? "Auto-detect" : saved);
        setUa.putClientProperty("JTextField.placeholderText", "empty = Firefox user agent, then the browser's own");
        JButton browse = new JButton("Browse...");
        browse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(setDir.getText());
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                setDir.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        JPanel dirRow = new JPanel(new BorderLayout(8, 0));
        dirRow.add(setDir, BorderLayout.CENTER);
        dirRow.add(browse, BorderLayout.EAST);
        JButton browseExe = new JButton("Browse...");
        browseExe.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                setBrowser.setSelectedItem(fc.getSelectedFile().getAbsolutePath());
            }
        });
        JPanel exeRow = new JPanel(new BorderLayout(8, 0));
        exeRow.add(setBrowser, BorderLayout.CENTER);
        exeRow.add(browseExe, BorderLayout.EAST);
        JButton save = new JButton("Save");
        save.addActionListener(e -> {
            saveSettings();
            status.setText("Settings saved");
        });
        JButton defaults = new JButton("Default exclude list");
        defaults.addActionListener(e -> setExcludes.setText(String.join("\n", femboys.are.cute.webarchiver.web.Scope.DEFAULT_EXCLUDES)));
        Form f = new Form();
        f.row("Archive folder", dirRow)
                .row("Browser", exeRow)
                .row("User agent", setUa)
                .grow("Extra headers", new JScrollPane(setHeaders))
                .grow("Exclude list (regex)", new JScrollPane(setExcludes))
                .full(flow(save, defaults))
                .filler();
        return f;
    }

    private void saveSettings() {
        Settings.archiveDir(Path.of(setDir.getText().trim()));
        Object b = setBrowser.getSelectedItem();
        Settings.browserPath(b == null || b.toString().equals("Auto-detect") ? "" : b.toString().trim());
        Settings.userAgent(setUa.getText().trim());
        Settings.headers(setHeaders.getText());
        Settings.excludes(setExcludes.getText());
    }

    private interface Job {
        void run(Progress p) throws Exception;
    }

    private void runJob(String title, Job job) {
        if (running) {
            return;
        }
        saveSettings();
        running = true;
        cancel.set(false);
        startButtons.forEach(b -> b.setEnabled(false));
        stop.setEnabled(true);
        bar.setIndeterminate(true);
        status.setText(title);
        log.setText("");
        Progress p = new Progress() {
            @Override
            public void log(String line) {
                SwingUtilities.invokeLater(() -> {
                    log.append(line + "\n");
                    if (log.getDocument().getLength() > 400_000) {
                        log.replaceRange("", 0, 100_000);
                    }
                    log.setCaretPosition(log.getDocument().getLength());
                });
            }

            @Override
            public void progress(int done, int total) {
                SwingUtilities.invokeLater(() -> {
                    bar.setIndeterminate(false);
                    bar.setMaximum(Math.max(1, total));
                    bar.setValue(done);
                    status.setText(title + "  " + done + "/" + total);
                });
            }

            @Override
            public boolean cancelled() {
                return cancel.get();
            }
        };
        Thread t = new Thread(() -> {
            String result = "Finished";
            try {
                job.run(p);
                if (cancel.get()) {
                    result = "Stopped";
                }
            } catch (Exception e) {
                p.log("Error: " + e.getMessage());
                result = "Failed";
            }
            String r = result;
            SwingUtilities.invokeLater(() -> {
                running = false;
                startButtons.forEach(b -> b.setEnabled(true));
                stop.setEnabled(false);
                bar.setIndeterminate(false);
                status.setText(r);
                refreshSnapshots();
            });
        }, "job");
        t.setDaemon(true);
        t.start();
    }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        for (String part : s.split(",")) {
            if (!part.isBlank()) {
                out.add(part.trim());
            }
        }
        return out;
    }

    private void startCapture() {
        String url = capUrl.getText().trim();
        if (url.isEmpty()) {
            capUrl.requestFocus();
            return;
        }
        if (!capMirror.isSelected() && !capWarc.isSelected()) {
            JOptionPane.showMessageDialog(this, "Select at least one output.");
            return;
        }
        saveSettings();
        CaptureOptions o = new CaptureOptions();
        o.url = url;
        o.root = Settings.archiveDir();
        o.mode = switch (capMode.getSelectedIndex()) {
            case 1 -> CaptureOptions.Mode.HTTP;
            case 2 -> CaptureOptions.Mode.BROWSER;
            default -> CaptureOptions.Mode.AUTO;
        };
        o.browserMode = switch (capBrowserMode.getSelectedIndex()) {
            case 1 -> CaptureOptions.BrowserMode.HEADLESS;
            case 2 -> CaptureOptions.BrowserMode.VISIBLE;
            default -> CaptureOptions.BrowserMode.AUTO;
        };
        String bp = Settings.browserPath();
        o.browserPath = bp.isBlank() ? null : Path.of(bp);
        o.depth = (Integer) capDepth.getValue();
        o.maxPages = (Integer) capMaxPages.getValue();
        o.delayMs = (Integer) capDelay.getValue();
        o.extraWaitMs = (Integer) capWait.getValue();
        o.assetThreads = (Integer) capThreads.getValue();
        o.subdomains = capSub.isSelected();
        o.stayUnderPath = capUnder.isSelected();
        o.respectRobots = capRobots.isSelected();
        o.scroll = capScroll.isSelected();
        o.mirror = capMirror.isSelected();
        o.warc = capWarc.isSelected();
        o.stripScripts = capStrip.isSelected();
        o.userAgent = Settings.userAgent().isBlank() ? null : Settings.userAgent();
        o.headers.addAll(Settings.headerList());
        o.excludes.clear();
        o.excludes.addAll(Settings.lines(Settings.excludes()));
        o.excludes.addAll(split(capExclude.getText()));
        o.includes.addAll(split(capInclude.getText()));
        runJob("Capturing " + url, p -> new Crawler(o, p).run());
    }

    private void startWayback(boolean list) {
        String url = wbUrl.getText().trim();
        if (url.isEmpty()) {
            wbUrl.requestFocus();
            return;
        }
        if (!list && !wbMirror.isSelected() && !wbWarc.isSelected()) {
            JOptionPane.showMessageDialog(this, "Select at least one output.");
            return;
        }
        saveSettings();
        WaybackOptions o = new WaybackOptions();
        o.url = url;
        o.root = Settings.archiveDir();
        o.from = blank(wbFrom.getText());
        o.to = blank(wbTo.getText());
        o.snapshotAt = blank(wbAt.getText());
        o.only.addAll(split(wbOnly.getText()));
        o.exclude.addAll(split(wbExclude.getText()));
        o.allTimestamps = wbAll.isSelected();
        o.exactUrl = wbExact.isSelected();
        o.rewritten = wbRewritten.isSelected();
        o.subdomains = wbSub.isSelected();
        o.recursiveSubdomains = wbRecursive.isSelected();
        o.subdomainDepth = (Integer) wbSubDepth.getValue();
        o.pageRequisites = wbReq.isSelected();
        o.all = wbErrors.isSelected();
        o.keepDuplicates = wbDupes.isSelected();
        o.resume = wbResume.isSelected();
        o.reset = wbReset.isSelected();
        o.keepState = wbKeep.isSelected();
        o.mirror = wbMirror.isSelected();
        o.warc = wbWarc.isSelected();
        o.concurrency = (Integer) wbConc.getValue();
        o.retry = (Integer) wbRetry.getValue();
        o.delaySeconds = (Double) wbDelay.getValue();
        o.maxPages = (Integer) wbPages.getValue();
        o.listOnly = list;
        runJob(list ? "Listing " + url : "Wayback " + url, p -> new WaybackDownloader(o, p).run());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private void refreshSnapshots() {
        ArchiveIndex idx = new ArchiveIndex(Settings.archiveDir());
        snapRows.clear();
        snapRows.addAll(idx.snapshots());
        snapModel.setRowCount(0);
        for (ArchiveIndex.SnapshotInfo s : snapRows) {
            snapModel.addRow(new Object[]{s.host(), Timestamps.pretty(s.timestamp()), s.source().equals("wayback") ? "Wayback Machine" : "Live capture", s.url(), s.resources()});
        }
    }

    private ArchiveIndex.SnapshotInfo selected() {
        int r = snapTable.getSelectedRow();
        if (r < 0 || r >= snapRows.size()) {
            return null;
        }
        return snapRows.get(snapTable.convertRowIndexToModel(r));
    }

    private void openSelectedInViewer() {
        ArchiveIndex.SnapshotInfo s = selected();
        ensureViewer();
        if (viewer == null) {
            return;
        }
        if (s == null) {
            Os.open(viewer.base());
            return;
        }
        String url = s.url().isEmpty() ? "http://" + s.host() + "/" : s.url();
        if (s.source().equals("wayback")) {
            Os.open(viewer.base() + "web/*/" + Urls.hostWithPort(url).replace('_', ':') + "/*");
        } else {
            Os.open(ViewerServer.replayUrl(viewer.port(), Timestamps.pad(s.timestamp()), url));
        }
    }

    private void ensureViewer() {
        if (viewer != null) {
            return;
        }
        try {
            int port = (Integer) viewerPort.getValue();
            Settings.viewerPort(port);
            viewer = new ViewerServer(Settings.archiveDir(), port);
            viewer.start();
            viewerToggle.setText("Stop viewer");
            status.setText("Viewer running at " + viewer.base());
        } catch (Exception e) {
            viewer = null;
            JOptionPane.showMessageDialog(this, "Viewer could not start: " + e.getMessage());
        }
    }

    private void toggleViewer() {
        if (viewer != null) {
            viewer.stop();
            viewer = null;
            viewerToggle.setText("Start viewer");
            status.setText("Viewer stopped");
        } else {
            ensureViewer();
        }
    }
}
