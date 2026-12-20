package com.testthispuppy;

import javax.swing.JFileChooser;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.BorderFactory;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.File;
import javax.swing.JFrame;
import javax.swing.WindowConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.concurrent.CompletableFuture;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Modal desktop pickers. No file is uploaded and no check starts until the user presses TestThisPuppy. */
final class NativeSourcePicker {
    private NativeSourcePicker() {}

    static Optional<Path> choose(String kind, String initial) throws Exception {
        if (!kind.equals("file") && !kind.equals("project")) throw new IllegalArgumentException("Choose file or folder.");
        if (GraphicsEnvironment.isHeadless()) throw new IOException("A desktop session is required.");
        Path directory = startingDirectory(initial);
        CompletableFuture<Path> result = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            try {
                if (kind.equals("file")) {
                    FileDialog picker = new FileDialog((Frame) null, "TestThisPuppy - Open source file", FileDialog.LOAD);
                    try {
                        picker.setDirectory(directory.toString());
                        picker.setMultipleMode(false);
                        picker.setAlwaysOnTop(true);
                        picker.setVisible(true);
                        result.complete(picker.getFile() == null ? null : Path.of(picker.getDirectory(), picker.getFile()));
                    } finally { picker.dispose(); }
                } else {
                    try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); }
                    catch (Exception ignored) { /* default desktop look remains usable */ }
                    JFileChooser picker = new JFileChooser(directory.toFile());
                    picker.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
                    picker.setMultiSelectionEnabled(false);
                    // Folder navigation and committing a choice are separate actions.
                    picker.setControlButtonsAreShown(false);
                    JFrame window = new JFrame("TestThisPuppy - Select folder");
                    window.setAlwaysOnTop(true);
                    window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
                    window.addWindowListener(new WindowAdapter() {
                        @Override public void windowClosed(WindowEvent e) { result.complete(null); }
                    });

                    JLabel tip = new JLabel("Double-click a folder to enter it, or select it and click Open folder.");
                    JTextField currentPath = new JTextField();
                    currentPath.setEditable(false);
                    JButton open = new JButton("Open folder");
                    JButton use = new JButton("Use this folder");
                    JButton cancel = new JButton("Cancel");
                    Runnable update = () -> {
                        File current = picker.getCurrentDirectory();
                        currentPath.setText(current == null ? "" : current.getAbsolutePath());
                        currentPath.setCaretPosition(0);
                        open.setEnabled(canEnter(current, picker.getSelectedFile()));
                        use.setEnabled(current != null && current.isDirectory());
                    };
                    Runnable descend = () -> {
                        enterSelectedFolder(picker);
                        update.run();
                    };
                    picker.addPropertyChangeListener(e -> {
                        if (JFileChooser.DIRECTORY_CHANGED_PROPERTY.equals(e.getPropertyName())
                                || JFileChooser.SELECTED_FILE_CHANGED_PROPERTY.equals(e.getPropertyName())) update.run();
                    });
                    picker.addActionListener(e -> {
                        // Even keyboard approval on a selected subfolder navigates, rather than finishing early.
                        if (JFileChooser.APPROVE_SELECTION.equals(e.getActionCommand())) descend.run();
                        else if (JFileChooser.CANCEL_SELECTION.equals(e.getActionCommand())) {
                            result.complete(null);
                            window.dispose();
                        }
                    });
                    open.addActionListener(e -> descend.run());
                    use.addActionListener(e -> {
                        File current = picker.getCurrentDirectory();
                        if (current != null && current.isDirectory()) {
                            result.complete(current.toPath());
                            window.dispose();
                        }
                    });
                    cancel.addActionListener(e -> { result.complete(null); window.dispose(); });

                    JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT));
                    controls.add(open);
                    controls.add(use);
                    controls.add(cancel);
                    JPanel bottom = new JPanel(new BorderLayout(4, 6));
                    bottom.setBorder(BorderFactory.createEmptyBorder(7, 10, 10, 10));
                    bottom.add(new JLabel("Current folder:"), BorderLayout.NORTH);
                    bottom.add(currentPath, BorderLayout.CENTER);
                    bottom.add(controls, BorderLayout.SOUTH);
                    JPanel panel = new JPanel(new BorderLayout());
                    panel.add(tip, BorderLayout.NORTH);
                    panel.add(picker, BorderLayout.CENTER);
                    panel.add(bottom, BorderLayout.SOUTH);
                    window.setContentPane(panel);
                    window.pack();
                    window.setMinimumSize(new java.awt.Dimension(680, 470));
                    window.setSize(760, 520);
                    window.setLocationRelativeTo(null);
                    update.run();
                    window.setVisible(true);
                    window.toFront();
                }
            } catch (Exception e) { result.completeExceptionally(e); }
        });
        return normalizeSelection(result.get());
    }

    static void enterSelectedFolder(JFileChooser picker) {
        File chosen = picker.getSelectedFile();
        if (canEnter(picker.getCurrentDirectory(), chosen)) {
            picker.setCurrentDirectory(chosen);
            picker.setSelectedFile(null);
        }
    }

    static boolean canEnter(File current, File selected) {
        return selected != null && selected.isDirectory() && !selected.equals(current);
    }

    static Optional<Path> normalizeSelection(Path path) {
        return path == null ? Optional.empty() : Optional.of(path.toAbsolutePath().normalize());
    }

    static Path startingDirectory(String initial) {
        Path fallback = ExampleProject.sampleRoot().map(sample -> sample.getParent().getParent())
                .orElse(Path.of(System.getProperty("user.home")));
        if (initial == null || initial.isBlank() || initial.startsWith("\\\\") || initial.startsWith("//")) return fallback;
        try {
            Path path = Path.of(initial).toAbsolutePath().normalize();
            if (Files.isDirectory(path)) return path;
            if (path.getParent() != null && Files.isDirectory(path.getParent())) return path.getParent();
        } catch (RuntimeException ignored) {
            // Bad initial paths should not prevent opening a dialog.
        }
        return fallback;
    }
}

