package br.arara.core;

import java.util.List;
import java.util.Set;

/** Dicionário do usuário em %APPDATA%\Arara\dicionario.json. */
public interface DictionaryStore {
    List<Term> all();

    void add(Term term);

    void remove(Term term);

    /** Termos que a pessoa tirou das sugestões ("Ignorar"), em minúsculas. */
    Set<String> ignored();

    /** Tira o termo das sugestões do Histórico e do Dicionário (sem diferenciar maiúsculas). */
    void ignore(String term);

    /** Devolve às sugestões todos os termos ignorados. */
    void unignoreAll();

    /** Aplica os termos ao texto transcrito. */
    String apply(String text);
}
