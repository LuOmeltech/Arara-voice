#!/bin/sh
# Valida a parte nativa das reuniões no macOS: compila o arara-mac e testa o calendário e o áudio do sistema.
# Rode no seu Mac, na raiz do repositório:  sh instalador/macos/validar-mac.sh
# Precisa do Xcode (xcrun swiftc) e do macOS 13 ou mais novo.
set -eu
cd "$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)"

echo "== 1/3  Compilando o arara-mac =="
./gradlew :app:macHelper -q
helper="app/build/mac-helper/arara-mac"
[ -x "$helper" ] || { echo "FALHOU: $helper não foi gerado"; exit 1; }
echo "OK: $helper"
echo

echo "== 2/3  Calendário (na 1ª vez o macOS pede permissão de Calendários) =="
if out=$("$helper" agenda 2>/tmp/arara-agenda.err); then
    echo "Eventos em volta de agora (JSON):"
    echo "$out"
else
    echo "arara-mac agenda saiu com erro (código $?):"
    cat /tmp/arara-agenda.err
    echo "Se foi permissão: Ajustes > Privacidade e Segurança > Calendários, ligue o Arara/Terminal e rode de novo."
fi
echo

echo "== 3/3  Áudio do sistema por 5 s — TOQUE UM VÍDEO OU MÚSICA AGORA =="
echo "   (na 1ª vez pede 'Gravação de Tela e Áudio do Sistema'; permita, reabra e rode de novo)"
"$helper" audio >/tmp/arara-audio.pcm 2>/tmp/arara-audio.err & pid=$!
sleep 5
kill "$pid" 2>/dev/null || true
wait "$pid" 2>/dev/null || true
bytes=$(wc -c </tmp/arara-audio.pcm | tr -d ' ')
if [ "$bytes" -gt 0 ]; then
    secs=$((bytes / 2 / 16000))
    echo "OK: capturou $bytes bytes (~${secs}s de áudio 16 kHz). A captura funciona."
else
    echo "Nenhum áudio capturado. Mensagem do arara-mac:"
    cat /tmp/arara-audio.err
fi
echo
echo "Pronto. Agora abra o app e grave uma reunião de verdade:"
echo "  ./gradlew :app:dmg   e instale o Arara.app, ou ./gradlew :app:macApp para rodar app/build/jpackage-mac/Arara.app"
echo "  Tela Reuniões > Gravar reunião > fale e toque a voz de outra pessoa > Encerrar."
