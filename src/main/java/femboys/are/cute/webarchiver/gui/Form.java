package femboys.are.cute.webarchiver.gui;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;

final class Form extends JPanel {

    private int row;

    Form() {
        super(new GridBagLayout());
        setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));
    }

    Form row(String label, JComponent c) {
        GridBagConstraints l = new GridBagConstraints();
        l.gridx = 0;
        l.gridy = row;
        l.anchor = GridBagConstraints.LINE_START;
        l.insets = new Insets(5, 0, 5, 14);
        add(new JLabel(label), l);
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 1;
        g.gridy = row++;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(5, 0, 5, 0);
        add(c, g);
        return this;
    }

    Form full(JComponent c) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = row++;
        g.gridwidth = 2;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.insets = new Insets(5, 0, 5, 0);
        add(c, g);
        return this;
    }

    Form grow(String label, JComponent c) {
        GridBagConstraints l = new GridBagConstraints();
        l.gridx = 0;
        l.gridy = row;
        l.anchor = GridBagConstraints.FIRST_LINE_START;
        l.insets = new Insets(5, 0, 5, 14);
        add(new JLabel(label), l);
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 1;
        g.gridy = row++;
        g.weightx = 1;
        g.weighty = 1;
        g.fill = GridBagConstraints.BOTH;
        g.insets = new Insets(5, 0, 5, 0);
        add(c, g);
        return this;
    }

    Form filler() {
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = row++;
        g.weighty = 1;
        add(new JPanel(), g);
        return this;
    }
}
