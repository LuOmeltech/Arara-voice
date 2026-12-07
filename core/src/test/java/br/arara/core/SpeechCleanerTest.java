package br.arara.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SpeechCleanerTest {
    private static String clean(String s) {
        return SpeechCleaner.clean(s, Settings.Cleanup.BASICA);
    }

    @Test
    void nenhumaDeixaIgual() {
        assertEquals("eu eu quero", SpeechCleaner.clean("eu eu quero", Settings.Cleanup.NENHUMA));
    }

    @Test
    void juntaGaguejo() {
        assertEquals("Eu quero isso.", clean("eu eu eu quero isso."));
        assertEquals("O problema é o build.", clean("o o problema é o build."));
        assertEquals("Não sei.", clean("Não não sei.")); // ignora a caixa, mantém a primeira
    }

    @Test
    void tiraHesitacaoQueNaoEhPalavra() {
        assertEquals("Bom dia, pessoal.", clean("ãã, bom dia, pessoal."));
        assertEquals("Então a gente fecha.", clean("hmm então a gente fecha."));
        assertEquals("Vamos ver.", clean("uhm vamos ver."));
    }

    @Test
    void mantemPalavrasDeVerdade() {
        // "é" é o verbo, não hesitação; "ah"/"então"/"né" são palavras e ficam.
        assertEquals("Isso é importante, né.", clean("Isso é importante, né."));
        assertEquals("Ah, entendi.", clean("Ah, entendi."));
        assertEquals("Assim fica melhor.", clean("Assim fica melhor."));
    }

    @Test
    void colapsaEleGaguejadoMasMantemUmSo() {
        // "é é é" vira um "é"; um "é" sozinho continua (não dá para saber que é hesitação).
        assertEquals("É isso.", clean("é é é isso."));
    }

    @Test
    void arrumaEspacoEPontuacao() {
        assertEquals("Oi, tudo bem?", clean("oi ,  tudo   bem?"));
    }

    @Test
    void naoSomeComOTextoSeSoHaviaHesitacao() {
        assertEquals("hmm", clean("hmm")); // esvaziaria: devolve o original
    }
}
