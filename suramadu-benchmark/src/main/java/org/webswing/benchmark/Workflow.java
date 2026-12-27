package org.webswing.benchmark;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

/**
 * An office application that operates itself: tree, tabs, a form, a table, a chart, menus and
 * dialogs. Every run executes the same steps with the same content, so that the traffic of two runs
 * can be compared. One step usually results in one frame, provided that a step takes longer than a
 * frame.
 */
final class Workflow {

  private static final String TEXT = "credit loss allowance 1,250,000.00 ";

  private final JFrame frame;
  private final Icon[] icons;
  private final List<Runnable> steps = new ArrayList<>();
  private final Random random = new Random(42);

  private final JTabbedPane tabs = new JTabbedPane();
  private final JTree tree = new JTree(nodes());
  private final JTable table;
  private final List<JTextField> fields = new ArrayList<>();
  private final JLabel status = new JLabel("Ready");
  private final JProgressBar progress = new JProgressBar(0, 100);
  private final JMenuBar menuBar = new JMenuBar();
  private final Chart chart = new Chart();
  private JDialog dialog;
  private JTextField dialogField;
  private int next;

  Workflow(JFrame frame, JTable table, Icon[] icons) {
    this.frame = frame;
    this.table = table;
    this.icons = icons;
    layout();
    plan();
  }

  int stepCount() {
    return steps.size();
  }

  /** Executes the next step and returns false after the last one. */
  boolean step() {
    if (next >= steps.size()) {
      return false;
    }
    steps.get(next++).run();
    if (next % 10 == 0) { // like a status bar with a clock
      status.setText("Step " + next + " of " + steps.size());
      progress.setValue(100 * next / steps.size());
    }
    return next < steps.size();
  }

  void dispose() {
    MenuSelectionManager.defaultManager().clearSelectedPath();
    if (dialog != null) {
      dialog.dispose();
      dialog = null;
    }
    frame.setJMenuBar(null);
  }

  // ─── Screen ─────────────────────────────────────────────────────────

  private void layout() {
    for (String name : new String[] {"File", "Edit", "Portfolio", "Reports", "Help"}) {
      JMenu menu = new JMenu(name);
      for (int i = 0; i < 9; i++) {
        Icon icon = icons[(menuBar.getMenuCount() * 9 + i) % icons.length];
        menu.add(new JMenuItem(name + " command " + i, icon));
      }
      menuBar.add(menu);
    }
    frame.setJMenuBar(menuBar);

    JToolBar toolBar = new JToolBar();
    toolBar.setFloatable(false);
    for (int i = 0; i < 16; i++) {
      toolBar.add(new JButton(icons[i]));
    }

    tabs.addTab("Instrument", icons[1], form());
    tabs.addTab("Cash flows", icons[2], new JScrollPane(table));
    tabs.addTab("Chart", icons[3], chart);

    JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(tree), tabs);
    split.setDividerLocation(280);

    JPanel statusBar = new JPanel(new BorderLayout(8, 0));
    statusBar.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
    statusBar.add(status, BorderLayout.CENTER);
    statusBar.add(progress, BorderLayout.EAST);

    frame.getContentPane().add(toolBar, BorderLayout.NORTH);
    frame.getContentPane().add(split, BorderLayout.CENTER);
    frame.getContentPane().add(statusBar, BorderLayout.SOUTH);
  }

  private JComponent form() {
    JPanel form = new JPanel(new GridBagLayout());
    GridBagConstraints c = new GridBagConstraints();
    c.insets = new Insets(4, 6, 4, 6);
    c.fill = GridBagConstraints.HORIZONTAL;
    for (int row = 0; row < 14; row++) {
      for (int column = 0; column < 2; column++) {
        c.gridy = row;
        c.gridx = column * 2;
        c.weightx = 0;
        form.add(new JLabel("Attribute " + (row * 2 + column) + ":"), c);
        c.gridx++;
        c.weightx = 1;
        form.add(input(row, column), c);
      }
    }
    return new JScrollPane(form);
  }

  private JComponent input(int row, int column) {
    if (row % 5 == 3) {
      return new JComboBox<>(new String[] {"Amortised cost", "FVOCI", "FVTPL"});
    }
    if (row % 5 == 4) {
      return new JCheckBox("Option " + row, column == 0);
    }
    JTextField field = noBlink(new JTextField("Value " + random.nextInt(100_000), 20));
    fields.add(field);
    return field;
  }

  /** A blinking caret adds frames that depend on the time. */
  private static JTextField noBlink(JTextField field) {
    field.getCaret().setBlinkRate(0);
    return field;
  }

  private static DefaultMutableTreeNode nodes() {
    DefaultMutableTreeNode root = new DefaultMutableTreeNode("Portfolio");
    for (int i = 0; i < 12; i++) {
      DefaultMutableTreeNode branch = new DefaultMutableTreeNode("Branch " + (100 + i));
      for (int j = 0; j < 8; j++) {
        branch.add(new DefaultMutableTreeNode("Loan " + (i * 1000 + j)));
      }
      root.add(branch);
    }
    return root;
  }

  // ─── Steps ──────────────────────────────────────────────────────────

  private void plan() {
    for (int cycle = 0; cycle < 6; cycle++) {
      navigate(cycle);
      fillForm(cycle);
      browseTable(cycle);
      browseMenus(cycle);
      useDialog(cycle);
      showChart(cycle);
    }
  }

  private void navigate(int cycle) {
    steps.add(() -> tree.expandRow(1 + cycle));
    for (int i = 0; i < 8; i++) {
      int row = 1 + cycle + i;
      steps.add(() -> {
        tree.setSelectionRow(row);
        tree.scrollRowToVisible(row);
      });
    }
    steps.add(() -> tree.collapseRow(1 + cycle));
  }

  private void fillForm(int cycle) {
    steps.add(() -> tabs.setSelectedIndex(0));
    for (int i = 0; i < 2; i++) {
      JTextField field = fields.get((cycle * 2 + i) % fields.size());
      steps.add(() -> {
        field.requestFocusInWindow();
        field.setText("");
      });
      type(() -> field, 10, cycle);
    }
  }

  private void type(Supplier<JTextField> field, int count, int offset) {
    for (int i = 0; i < count; i++) {
      String character = String.valueOf(TEXT.charAt((offset + i) % TEXT.length()));
      steps.add(() -> field.get().replaceSelection(character));
    }
  }

  private void browseTable(int cycle) {
    steps.add(() -> tabs.setSelectedIndex(1));
    for (int i = 0; i < 12; i++) {
      int row = cycle * 500 + i * 3;
      steps.add(() -> table.scrollRectToVisible(table.getCellRect(row + 40, 0, true)));
    }
    for (int i = 0; i < 4; i++) {
      int row = cycle * 500 + 40 + i;
      steps.add(() -> table.setRowSelectionInterval(row, row));
    }
  }

  private void browseMenus(int cycle) {
    JMenu menu = menuBar.getMenu(cycle % menuBar.getMenuCount());
    for (int i = 0; i < 6; i++) {
      MenuElement[] path =
          {menuBar, menu, menu.getPopupMenu(), (MenuElement) menu.getMenuComponent(i)};
      steps.add(() -> MenuSelectionManager.defaultManager().setSelectedPath(path));
    }
    steps.add(() -> MenuSelectionManager.defaultManager().clearSelectedPath());
  }

  private void useDialog(int cycle) {
    steps.add(() -> openDialog(cycle));
    type(() -> dialogField, 8, cycle * 3);
    steps.add(() -> {
      dialog.dispose();
      dialog = null;
    });
  }

  private void openDialog(int cycle) {
    dialogField = noBlink(new JTextField(24));
    JPanel content = new JPanel(new BorderLayout(8, 8));
    content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
    JLabel title = new JLabel("Comment for branch " + (100 + cycle), icons[cycle], JLabel.LEFT);
    content.add(title, BorderLayout.NORTH);
    content.add(dialogField, BorderLayout.CENTER);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
    buttons.add(new JButton("OK"));
    buttons.add(new JButton("Cancel"));
    content.add(buttons, BorderLayout.SOUTH);
    dialog = new JDialog(frame, "Comment", false);
    dialog.setContentPane(content);
    dialog.pack();
    dialog.setLocation(frame.getX() + 360 + cycle * 10, frame.getY() + 220);
    dialog.setVisible(true);
  }

  private void showChart(int cycle) {
    steps.add(() -> tabs.setSelectedIndex(2));
    for (int i = 0; i < 4; i++) {
      int data = cycle * 4 + i;
      steps.add(() -> chart.show(data));
    }
  }

  private static final class Chart extends JPanel {

    private int data;

    void show(int newData) {
      data = newData;
      repaint();
    }

    @Override
    protected void paintComponent(Graphics g1) {
      super.paintComponent(g1);
      Graphics2D g = (Graphics2D) g1;
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      Random values = new Random(data);
      int height = getHeight() - 40;
      int width = Math.max(4, (getWidth() - 80) / 24);
      for (int i = 0; i < 24; i++) {
        int bar = values.nextInt(Math.max(1, height));
        g.setColor(new Color(0x030146));
        g.fillRect(50 + i * width, 10 + height - bar, width - 4, bar);
        g.setColor(Color.DARK_GRAY);
        g.drawString(String.valueOf(2000 + i), 50 + i * width, height + 26);
      }
      Polygon line = new Polygon();
      for (int i = 0; i < 24; i++) {
        line.addPoint(50 + i * width, 10 + values.nextInt(Math.max(1, height)));
      }
      g.setColor(new Color(0xff420e));
      g.setStroke(new BasicStroke(2));
      g.drawPolyline(line.xpoints, line.ypoints, line.npoints);
    }
  }
}
