package br.arara.app;

import javax.swing.JButton;
import javax.swing.JPanel;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Fileira de termos clicáveis ("+ GitHub ×"): o clique no termo manda para o dicionário; o "×" tira o termo das
 * sugestões, para quem não quer documentar algo que o Arara já escreve certo.
 */
final class TermChips extends JPanel {
    private final Consumer<String> onPick;
    private final Consumer<String> onIgnore;
    private final Map<String, JButton> chips = new LinkedHashMap<>();
    private final Map<String, JButton> ignoreButtons = new LinkedHashMap<>();

    TermChips(Consumer<String> onPick, Consumer<String> onIgnore) {
        super(new FlowLayout(FlowLayout.LEFT, 8, 6));
        this.onPick = onPick;
        this.onIgnore = onIgnore;
        setOpaque(false);
        setBorder(new javax.swing.border.EmptyBorder(0, -8, 0, 0)); // o primeiro termo alinha com o título, como no Ui.row
    }

    /** Troca os termos; label é o texto do botão (ex.: "PRD · 3x"). Sem termos, a fileira some. */
    void set(Map<String, String> termToLabel) {
        removeAll();
        chips.clear();
        ignoreButtons.clear();
        termToLabel.forEach((term, label) -> {
            JButton b = Ui.link(label, Theme.semibold(13), Theme.ACTIVE);
            b.setIcon(Ui.icon("plus", 14, Theme.ACTIVE));
            b.setToolTipText("Adicionar \"" + term + "\" ao dicionário");
            b.getAccessibleContext().setAccessibleName("Adicionar " + term + " ao dicionário");
            b.addActionListener(e -> onPick.accept(term));

            JButton x = Ui.iconButton("x", "Ignorar " + term);
            x.setIcon(Ui.icon("x", 14, Theme.TEXT_SOFT));
            x.setToolTipText("Não sugerir mais \"" + term + "\"");
            x.setMargin(new Insets(2, 2, 2, 2));
            x.addActionListener(e -> onIgnore.accept(term));

            JPanel chip = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
            chip.setOpaque(false);
            chip.add(b);
            chip.add(x);
            chips.put(term, b);
            ignoreButtons.put(term, x);
            add(chip);
        });
        setVisible(!chips.isEmpty());
        revalidate();
        repaint();
    }

    List<String> terms() {
        return new ArrayList<>(chips.keySet());
    }

    String label(String term) {
        return chips.get(term).getText();
    }

    void click(String term) {
        chips.get(term).doClick();
    }

    void ignore(String term) {
        ignoreButtons.get(term).doClick();
    }
}
