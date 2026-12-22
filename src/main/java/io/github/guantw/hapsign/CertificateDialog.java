package io.github.guantw.hapsign;

import static io.github.guantw.hapsign.MainWindow.*;
import io.github.guantw.hapsign.Certificates.Kind;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.FutureTask;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JSeparator;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

final class CertificateDialog extends JDialog {
    private static final Color WARNING = new Color(0x98600E), LINE = new Color(0xE2E5EF);
    private final JPanel body = new JPanel(new GridBagLayout());
    private String answer;

    static String ask(JFrame parent, Certificates.Decision decision) throws Exception {
        var task = new FutureTask<String>(() -> {
            var dialog = new CertificateDialog(parent, decision);
            dialog.setVisible(true);
            return dialog.answer;
        });
        SwingUtilities.invokeAndWait(task);
        String answer = task.get();
        if (answer == null) throw new Cancellation.Cancelled();
        return answer;
    }

    private void row(JComponent component, int gap) {
        var c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(gap, 0, 0, 0);
        body.add(component, c);
    }

    private void paragraph(String message, Color color, int gap) {
        var text = new JTextArea(message);
        text.setBorder(null);
        text.setEditable(false);
        text.setFocusable(false);
        text.setForeground(color);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setOpaque(false);
        text.setSize(464, Short.MAX_VALUE);
        row(text, gap);
    }

    private CertificateDialog(JFrame parent, Certificates.Decision decision) {
        super(parent, "HapSign", true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);
        setContentPane(body);
        body.setBackground(Color.WHITE);
        body.setBorder(BorderFactory.createEmptyBorder(23, 24, 16, 24));
        Kind kind = decision.kind();
        var header = new JPanel(new BorderLayout(12, 3));
        header.setOpaque(false);
        JLabel icon = label("ⓘ", 25, false, ACCENT);
        icon.setHorizontalAlignment(JLabel.CENTER);
        icon.setOpaque(true);
        icon.setBackground(new Color(0xF1EEFC));
        icon.setPreferredSize(new Dimension(43, 43));
        header.add(icon, BorderLayout.WEST);
        var heading = new JPanel(new BorderLayout(0, 2));
        heading.setOpaque(false);
        heading.add(label(kind.title, 19, true, INK), BorderLayout.NORTH);
        heading.add(label(decision.team().name() + "  ·  " + decision.bundle(), 12, false, MUTED));
        header.add(heading);
        row(header, 0);
        paragraph(decision.reason(), INK, 18);

        var cancel = new JButton(kind == Kind.FULL ? "关闭" : "取消");
        var confirm = new JButton(switch (kind) {
            case CREATE -> "申请 1 张并继续";
            case FAILED -> "重新查询";
            default -> "使用所选证书";
        });
        for (var button : new JButton[]{cancel, confirm}) {
            button.putClientProperty("JComponent.minimumWidth", 82);
            button.putClientProperty("JComponent.minimumHeight", 36);
        }
        var choices = new ButtonGroup();
        boolean multiple = decision.available().size() > 1;
        confirm.setEnabled(!multiple);
        if (kind != Kind.FAILED) {
            var summary = new JPanel(new BorderLayout());
            summary.setOpaque(false);
            summary.add(label("已有调试证书", 13, true, INK));
            summary.add(label("已使用 " + decision.entries().size() + " / " + Certificates.LIMIT + " 个名额", 13, false, MUTED), BorderLayout.EAST);
            row(summary, 18);
            int index = 0;
            for (var entry : decision.entries()) {
                var panel = new JPanel(new BorderLayout(8, 0));
                panel.setBackground(Color.WHITE);
                boolean first = index++ == 0;
                panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(first ? 1 : 0, 1, 1, 1, LINE),
                        BorderFactory.createEmptyBorder(9, 12, 9, 12)));
                var info = new JPanel(new BorderLayout(0, 2));
                info.setOpaque(false);
                String name = entry.remote().name();
                var title = label(name, 13, true, INK);
                title.setToolTipText(name + "  ID=" + entry.remote().id());
                info.add(title, BorderLayout.NORTH);
                info.add(label(entry.lifetime(), 12, false, MUTED));
                panel.add(info);
                panel.add(label(entry.status(), 12, false, entry.available() ? new Color(0x258361) : WARNING), BorderLayout.EAST);
                if (entry.available()) {
                    var radio = new JRadioButton();
                    radio.setOpaque(false);
                    radio.getAccessibleContext().setAccessibleName(name);
                    choices.add(radio);
                    radio.setActionCommand(entry.remote().id());
                    radio.addItemListener(e -> {
                        panel.setBackground(radio.isSelected() ? new Color(0xF5F3FF) : Color.WHITE);
                        if (radio.isSelected()) {
                            confirm.setText((kind == Kind.CHANGE ? "改用 " : "使用 ") + (name.length() > 20 ? "所选证书" : name));
                            confirm.setEnabled(true);
                        }
                    });
                    if (multiple) {
                        panel.add(radio, BorderLayout.WEST);
                        var click = new java.awt.event.MouseAdapter() {
                            @Override public void mouseClicked(java.awt.event.MouseEvent e) { radio.setSelected(true); }
                        };
                        panel.addMouseListener(click);
                        title.addMouseListener(click);
                        panel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    } else radio.setSelected(true);
                }
                row(panel, first ? 8 : 0);
            }
        }
        paragraph(decision.note(), kind == Kind.SELECT || kind == Kind.FAILED ? MUTED : WARNING, 15);
        row(new JSeparator(), 14);
        var portal = new JButton("前往 HarmonyOS 开发者中心管理证书 ↗");
        portal.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
        portal.setContentAreaFilled(false);
        portal.setHorizontalAlignment(JButton.LEFT);
        portal.setForeground(ACCENT);
        portal.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        portal.setToolTipText(Config.CERTIFICATE_PORTAL);
        portal.addActionListener(e -> {
            try { Desktop.getDesktop().browse(URI.create(Config.CERTIFICATE_PORTAL)); }
            catch (IOException | UnsupportedOperationException | SecurityException ex) {
                var url = new JTextField(Config.CERTIFICATE_PORTAL);
                url.setEditable(false);
                JOptionPane.showMessageDialog(this, new Object[]{"请在浏览器中打开以下网址", url, Certificates.ROUTE});
            }
        });
        row(portal, 9);
        row(label(Certificates.ROUTE, 12, false, MUTED), 1);
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        buttons.setOpaque(false);
        cancel.addActionListener(e -> dispose());
        buttons.add(cancel);
        if (kind != Kind.FULL) {
            confirm.setBackground(ACCENT);
            confirm.setForeground(Color.WHITE);
            confirm.addActionListener(e -> {
                answer = switch (kind) {
                    case CREATE -> decision.team().id();
                    case SELECT, CHANGE -> choices.getSelection().getActionCommand();
                    default -> "";
                };
                dispose();
            });
            buttons.add(confirm);
        }
        row(buttons, 16);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setSize(512, getHeight());
        setLocationRelativeTo(parent);
        cancel.requestFocusInWindow();
    }
}
