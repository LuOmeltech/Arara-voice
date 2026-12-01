"""Gera o PIX "copia e cola" (BR Code estático, sem valor) e o QR code da página Apoie.

Saídas: site/assets/pix-qr.svg e o bloco entre <!-- pix:inicio --> e <!-- pix:fim --> em site/apoie.html.

Precisa do segno (Python puro). Rode com um venv:
  python3 -m venv /private/tmp/claude-501/venv-pix && /private/tmp/claude-501/venv-pix/bin/pip install segno
  /private/tmp/claude-501/venv-pix/bin/python site/tools/gerar_pix.py --chave <chave aleatória> --nome "<NOME>" --cidade "<CIDADE>"
"""
import argparse
import re
import unicodedata
from pathlib import Path

import segno

RAIZ = Path(__file__).resolve().parents[2]
SVG = RAIZ / "site" / "assets" / "pix-qr.svg"
HTML = RAIZ / "site" / "apoie.html"
CAMPO = '<textarea id="pix-codigo" class="pix-codigo" readonly rows="4">{codigo}</textarea>'


def ascii_maiusculo(texto, limite):
    s = unicodedata.normalize("NFD", texto)
    s = "".join(c for c in s if not unicodedata.combining(c)).upper()
    s = re.sub(r"[^A-Z0-9 ]", "", s).strip()
    return s[:limite].strip()


def campo(id_, valor):
    return f"{id_}{len(valor):02d}{valor}"


def crc16(texto):
    # CRC16-CCITT-FALSE: polinômio 0x1021, valor inicial 0xFFFF
    crc = 0xFFFF
    for b in texto.encode("ascii"):
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) if crc & 0x8000 else (crc << 1)
            crc &= 0xFFFF
    return f"{crc:04X}"


def payload(chave, nome, cidade):
    conta = campo("00", "br.gov.bcb.pix") + campo("01", chave)
    corpo = (
        campo("00", "01")
        + campo("26", conta)
        + campo("52", "0000")
        + campo("53", "986")
        + campo("58", "BR")
        + campo("59", ascii_maiusculo(nome, 25))
        + campo("60", ascii_maiusculo(cidade, 15))
        + campo("62", campo("05", "***"))
        + "6304"
    )
    return corpo + crc16(corpo)


def main():
    assert crc16("123456789") == "29B1", "CRC16-CCITT-FALSE incorreto"
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--chave", required=True)
    p.add_argument("--nome", required=True)
    p.add_argument("--cidade", required=True)
    a = p.parse_args()
    codigo = payload(a.chave.strip(), a.nome, a.cidade)
    segno.make(codigo, error="m").save(SVG, scale=8, border=2, dark="#0b140d", light="#ffffff", xmldecl=False, svgns=True)
    html = HTML.read_text(encoding="utf-8")
    novo = re.sub(r"(<!-- pix:inicio -->).*?(<!-- pix:fim -->)", lambda m: m.group(1) + CAMPO.format(codigo=codigo) + m.group(2), html, flags=re.S)
    HTML.write_text(novo, encoding="utf-8")
    print(codigo)


if __name__ == "__main__":
    main()
