package br.arara.core;

import java.util.regex.Pattern;

/**
 * Tira vícios de fala do texto ditado, de forma conservadora e por regras (sem IA, sem nuvem). O objetivo é limpar
 * gaguejos e hesitações sem apagar palavra de verdade. O que faz:
 * <ul>
 *   <li>junta repetições imediatas da mesma palavra ("eu eu quero" → "eu quero");</li>
 *   <li>tira sons de hesitação isolados que não são palavra ("ãã", "hmm", "ééé", "uhm"...);</li>
 *   <li>arruma os espaços e a pontuação que sobram e deixa maiúscula no começo.</li>
 * </ul>
 * O que de propósito NÃO faz, porque precisaria entender o contexto (fica para uma limpeza por IA): tirar "tipo",
 * "então", "né", "sabe" como muleta (também são palavras de verdade), reescrever uma correção dita no meio da fala
 * ("quer dizer, na quinta") ou mudar a ordem das palavras. Uma hesitação de uma letra só ("é", "ã") é mantida, porque
 * "é" é o verbo: só o gaguejo repetido ("é é é") colapsa.
 */
public final class SpeechCleaner {
    private SpeechCleaner() {}

    // Sons de hesitação que não são palavra do PT-BR. Pedem letra antes/depois para não comer o miolo de uma palavra.
    // Exige um "m" final no caso do "a" (ahm, não "ah") e dois caracteres no "ã"/"é" (ãã/ééé, nunca o "é" verbo).
    private static final Pattern FILLER = Pattern.compile(
            "(?<![\\p{L}])(?:h+m+|m{2,}|u+h+m*|a+h+m+|e+h+m*|ã{2,}|é{2,})(?![\\p{L}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Mesma palavra repetida em seguida (o gaguejo). Mantém a primeira, com a caixa dela.
    private static final Pattern STUTTER = Pattern.compile(
            "(?U)\\b(\\p{L}+)(\\s+\\1\\b)+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern SPACE_BEFORE_PUNCT = Pattern.compile("\\s+([,.!?;:…])");
    private static final Pattern REPEAT_PUNCT = Pattern.compile("([,;:])(\\s*[,;:])+");
    private static final Pattern SPACES = Pattern.compile("\\s{2,}");
    private static final Pattern LEADING_JUNK = Pattern.compile("^[\\s,;:.!?…]+");

    /**
     * Devolve o texto limpo pelo nível escolhido. {@link Settings.Cleanup#NENHUMA} devolve igual. Se a limpeza esvaziar
     * o texto (só tinha hesitação), devolve o original, para nunca sumir com o ditado.
     */
    public static String clean(String text, Settings.Cleanup level) {
        if (level != Settings.Cleanup.BASICA || text == null || text.isBlank()) return text;
        String out = FILLER.matcher(text).replaceAll("");
        out = STUTTER.matcher(out).replaceAll("$1");
        out = REPEAT_PUNCT.matcher(out).replaceAll("$1");
        out = SPACE_BEFORE_PUNCT.matcher(out).replaceAll("$1");
        out = SPACES.matcher(out).replaceAll(" ");
        out = LEADING_JUNK.matcher(out).replaceAll("");
        out = out.strip();
        if (out.isBlank()) return text.strip();
        return capitalize(out);
    }

    /** Primeira letra do texto em maiúscula (o resto o Whisper já capitaliza por frase). */
    private static String capitalize(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) {
                if (Character.isUpperCase(s.charAt(i))) return s;
                return s.substring(0, i) + Character.toUpperCase(s.charAt(i)) + s.substring(i + 1);
            }
        }
        return s;
    }
}
